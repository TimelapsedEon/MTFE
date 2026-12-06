package com.timelapsedeon.mtfe.engine;

import java.util.*;

/**
 * Reference execution contract for pure coordinate-dependent fields.
 * Plans are immutable and scoped to the seeded router that supplied their leaves.
 * Each batch owns all memoization; no chunk, world or thread state is retained.
 * No reassociation, approximate arithmetic, or eager execution of conditional branches.
 */
public final class FieldPlan {
    public static final int X = 1, Y = 2, Z = 4, XYZ = X | Y | Z;
    public static final int MAX_BATCH = 4096;
    public record Point(int x, int y, int z) {
        Point project(int axes) {
            return new Point((axes & X) == 0 ? 0 : x, (axes & Y) == 0 ? 0 : y,
                    (axes & Z) == 0 ? 0 : z);
        }
    }
    @FunctionalInterface public interface Sampler { double sample(Point p); }
    public sealed interface Node permits Constant, Leaf, Unary, Binary, Choice, Axis, NoiseSample, ScalarMarker, Clamp, BoundedExtremum, Spline, WeirdNoise, Gradient, CoordinateShift {
        int axes();
    }
    public record Constant(double value) implements Node {
        public int axes() { return 0; }
    }
    /** The caller must prove that the sampler is pure and uses only the declared axes. */
    public record Leaf(String kind, int axes, Sampler sampler) implements Node {
        public Leaf {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(sampler);
            if ((axes & ~XYZ) != 0) throw new IllegalArgumentException("Invalid axes");
        }
    }
    public record Axis(int axes) implements Node {
        public Axis { if (axes != X && axes != Y && axes != Z) throw new IllegalArgumentException("Expected one axis"); }
    }
    @FunctionalInterface public interface NoiseSampler { double sample(double x, double y, double z); }
    public record NoiseSample(Node x, Node y, Node z, NoiseSampler sampler) implements Node {
        public NoiseSample { Objects.requireNonNull(x); Objects.requireNonNull(y); Objects.requireNonNull(z); Objects.requireNonNull(sampler); }
        public int axes() { return x.axes() | y.axes() | z.axes(); }
    }
    /** Raw single-point semantics only. A live backend must implement the named marker's chunk context. */
    public record ScalarMarker(String kind, Node wrapped) implements Node {
        public ScalarMarker { Objects.requireNonNull(kind); Objects.requireNonNull(wrapped); }
        public int axes() { return wrapped.axes(); }
    }
    public record Clamp(Node input, Node min, Node max, boolean mathMinMax) implements Node {
        public Clamp { Objects.requireNonNull(input); Objects.requireNonNull(min); Objects.requireNonNull(max); }
        public int axes() { return input.axes() | min.axes() | max.axes(); }
    }
    /** Native MIN/MAX's strict bound check is preserved, including lazy evaluation. */
    public record BoundedExtremum(boolean maximum,Node left,Node right,double rightBound) implements Node {
        public BoundedExtremum { Objects.requireNonNull(left); Objects.requireNonNull(right); }
        public int axes() { return left.axes()|right.axes(); }
    }
    /** Float-valued Hermite interpolation. Do not widen intermediate operations to double. */
    public record Spline(Node coordinate,float[] locations,List<Node> values,float[] derivatives) implements Node {
        public Spline {
            Objects.requireNonNull(coordinate); values=List.copyOf(values);
            locations=locations.clone(); derivatives=derivatives.clone();
            if(locations.length==0 || locations.length!=values.size() || locations.length!=derivatives.length)
                throw new IllegalArgumentException("Invalid spline knots");
            for(int i=0;i<locations.length;i++)
                if(!Float.isFinite(locations[i]) || (i>0 && locations[i]<locations[i-1]))
                    throw new IllegalArgumentException("Invalid spline interval");
        }
        @Override public float[] locations() { return locations.clone(); }
        @Override public float[] derivatives() { return derivatives.clone(); }
        public int axes() { int mask=coordinate.axes(); for(Node n:values) mask|=n.axes(); return mask; }
    }
    public record WeirdNoise(boolean type2,Node rarity,NoiseSampler sampler) implements Node {
        public WeirdNoise { Objects.requireNonNull(rarity); Objects.requireNonNull(sampler); }
        public int axes() { return XYZ; }
    }
    /** All offsets are evaluated in the original coordinate space. Java narrowing
     * reproduces Lithostitched's SimpleContext.of(double,double,double). */
    public record CoordinateShift(Node input,Node dx,Node dy,Node dz) implements Node {
        public CoordinateShift { Objects.requireNonNull(input); Objects.requireNonNull(dx); Objects.requireNonNull(dy); Objects.requireNonNull(dz); }
        public int axes() { return XYZ; } // conservative: do not project transformed inputs
        public Point shifted(Point p,double x,double y,double z) {
            return new Point((int)(p.x()+x),(int)(p.y()+y),(int)(p.z()+z));
        }
    }
    public record Gradient(int fromY,int toY,double fromValue,double toValue) implements Node {
        public int axes() { return Y; }
    }
    public enum UnaryOp { ABS, SQUARE, CUBE, HALF_NEGATIVE, QUARTER_NEGATIVE, SQUEEZE, RECIPROCAL }
    public record Unary(UnaryOp op, Node input) implements Node {
        public Unary { Objects.requireNonNull(op); Objects.requireNonNull(input); }
        public int axes() { return input.axes(); }
    }
    public enum BinaryOp { ADD, MULTIPLY_ZERO_SHORT_CIRCUIT, MULTIPLY, MIN, MAX }
    public record Binary(BinaryOp op, Node left, Node right) implements Node {
        public Binary { Objects.requireNonNull(op); Objects.requireNonNull(left); Objects.requireNonNull(right); }
        public int axes() { return left.axes() | right.axes(); }
    }
    public record Choice(Node input, double minInclusive, double maxExclusive,
                         Node inside, Node outside) implements Node {
        public Choice { Objects.requireNonNull(input); Objects.requireNonNull(inside); Objects.requireNonNull(outside); }
        public int axes() { return input.axes() | inside.axes() | outside.axes(); }
    }
    public record Stats(long hits, long evaluations, long nativeLeafCalls) {}
    public record Result(double[][] values, Stats stats) {}
    private FieldPlan() {}

    /** Multiple roots share one batch-local identity cache. Duplicate points preserve input order. */
    public static Result evaluate(List<Node> roots, List<Point> points) {
        Objects.requireNonNull(roots); Objects.requireNonNull(points);
        if (points.size() > MAX_BATCH || roots.size() > 256)
            throw new IllegalArgumentException("Batch exceeds reference backend limits");
        var session = new Session();
        double[][] output = new double[roots.size()][points.size()];
        for (int i = 0; i < roots.size(); i++)
            for (int j = 0; j < points.size(); j++)
                output[i][j] = session.eval(roots.get(i), points.get(j));
        return new Result(output, new Stats(session.hits, session.evaluations, session.leafCalls));
    }
    private static final class Session {
        private final IdentityHashMap<Node, Map<Point, Double>> memo = new IdentityHashMap<>();
        private static final int MAX_MEMO_ENTRIES = 262144;
        private final IdentityHashMap<Node, Integer> axisMasks = new IdentityHashMap<>();
        private int entries;
        private long hits, evaluations, leafCalls;
        private static float lerp(float t,float a,float b) { return a+t*(b-a); }
        private float spline(Spline s,Point point) {
            float x=(float)eval(s.coordinate(),point);
            int low=0,high=s.locations.length;
            // Upper-bound search matches the native knot selection at exact boundaries.
            while(low<high) {
                int mid=(low+high)>>>1;
                if(x<s.locations[mid]) high=mid; else low=mid+1;
            }
            int i=low-1,last=s.locations.length-1;
            if(i<0 || i==last) {
                int end=i<0?0:last;
                float v=(float)eval(s.values.get(end),point);
                return s.derivatives[end]==0.0f?v:v+s.derivatives[end]*(x-s.locations[end]);
            }
            float a=s.locations[i],b=s.locations[i+1],width=b-a,t=(x-a)/width;
            float va=(float)eval(s.values.get(i),point),vb=(float)eval(s.values.get(i+1),point);
            float delta=vb-va;
            float left=s.derivatives[i]*width-delta;
            float right=-s.derivatives[i+1]*width+delta;
            return lerp(t,va,vb)+t*(1.0f-t)*lerp(t,left,right);
        }
        double eval(Node node, Point point) {
            if (node instanceof Constant c) return c.value();
            if (node instanceof Axis axis) return switch (axis.axes()) { case X -> point.x(); case Y -> point.y(); default -> point.z(); };
            Map<Point, Double> cache = memo.computeIfAbsent(node, ignored -> new HashMap<>());
            Point key = point.project(axisMasks.computeIfAbsent(node, Node::axes));
            Double known = cache.get(key);
            if (known != null) { hits++; return known; }
            evaluations++;
            double value = switch (node) {
                case Constant c -> c.value();
                case Axis axis -> throw new AssertionError("Axis handled above");
                case NoiseSample n -> { leafCalls++; yield n.sampler().sample(eval(n.x(), point), eval(n.y(), point), eval(n.z(), point)); }
                case ScalarMarker m -> eval(m.wrapped(), point);
                case BoundedExtremum b -> {
                    double left=eval(b.left(),point);
                    if(b.maximum()?left>b.rightBound():left<b.rightBound()) yield left;
                    double right=eval(b.right(),point);
                    yield b.maximum()?Math.max(left,right):Math.min(left,right);
                }
                case Spline s -> spline(s,point);
                case WeirdNoise w -> {
                    double v=eval(w.rarity(),point);
                    double d=w.type2()?(v < -0.75?0.5:v < -0.5?0.75:v < 0.5?1.0:v < 0.75?2.0:3.0)
                            :(v < -0.5?0.75:v < 0.0?1.0:v < 0.5?1.5:2.0);
                    leafCalls++;
                    yield d*Math.abs(w.sampler().sample(point.x()/d,point.y()/d,point.z()/d));
                }
                case CoordinateShift s -> eval(s.input(),s.shifted(point,eval(s.dx(),point),eval(s.dy(),point),eval(s.dz(),point)));
                case Gradient g -> {
                    double t=((double)point.y()-g.fromY())/((double)g.toY()-g.fromY());
                    yield t<0.0?g.fromValue():t>1.0?g.toValue():g.fromValue()+t*(g.toValue()-g.fromValue());
                }
                case Clamp c -> {
                    double v = eval(c.input(), point), lo = eval(c.min(), point), hi = eval(c.max(), point);
                    yield c.mathMinMax() ? Math.min(Math.max(v, lo), hi) : (v < lo ? lo : Math.min(v, hi));
                }
                case Leaf l -> { leafCalls++; yield l.sampler().sample(point); }
                case Unary u -> {
                    double v = eval(u.input(), point);
                    yield switch (u.op()) {
                        case ABS -> Math.abs(v);
                        case SQUARE -> v * v;
                        case CUBE -> v * v * v;
                        case HALF_NEGATIVE -> v > 0.0 ? v : v * 0.5;
                        case QUARTER_NEGATIVE -> v > 0.0 ? v : v * 0.25;
                        case RECIPROCAL -> 1.0 / v;
                        case SQUEEZE -> {
                            double d = v < -1.0 ? -1.0 : Math.min(v, 1.0);
                            yield d / 2.0 - d * d * d / 24.0;
                        }
                    };
                }
                case Binary b -> {
                    double left = eval(b.left(), point);
                    yield switch (b.op()) {
                        case ADD -> left + eval(b.right(), point);
                        case MULTIPLY -> left * eval(b.right(), point);
                        case MULTIPLY_ZERO_SHORT_CIRCUIT -> left == 0.0 ? 0.0 : left * eval(b.right(), point);
                        case MIN -> Math.min(left, eval(b.right(), point));
                        case MAX -> Math.max(left, eval(b.right(), point));
                    };
                }
                case Choice c -> {
                    double v = eval(c.input(), point);
                    yield eval(v >= c.minInclusive() && v < c.maxExclusive() ? c.inside() : c.outside(), point);
                }
            };
            if (entries < MAX_MEMO_ENTRIES) { cache.put(key, value); entries++; }
            return value;
        }
    }
}
