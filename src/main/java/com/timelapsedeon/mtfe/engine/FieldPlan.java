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
    public sealed interface Node permits Constant, Leaf, Unary, Binary, Choice {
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
    public enum UnaryOp { ABS, SQUARE }
    public record Unary(UnaryOp op, Node input) implements Node {
        public Unary { Objects.requireNonNull(op); Objects.requireNonNull(input); }
        public int axes() { return input.axes(); }
    }
    public enum BinaryOp { ADD, MULTIPLY_ZERO_SHORT_CIRCUIT, MULTIPLY }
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
        private long hits, evaluations, leafCalls;
        double eval(Node node, Point point) {
            if (node instanceof Constant c) return c.value();
            Map<Point, Double> cache = memo.computeIfAbsent(node, ignored -> new HashMap<>());
            Point key = point.project(node.axes());
            Double known = cache.get(key);
            if (known != null) { hits++; return known; }
            evaluations++;
            double value = switch (node) {
                case Constant c -> c.value();
                case Leaf l -> { leafCalls++; yield l.sampler().sample(point); }
                case Unary u -> {
                    double v = eval(u.input(), point);
                    yield switch (u.op()) { case ABS -> Math.abs(v); case SQUARE -> v * v; };
                }
                case Binary b -> {
                    double left = eval(b.left(), point);
                    yield switch (b.op()) {
                        case ADD -> left + eval(b.right(), point);
                        case MULTIPLY -> left * eval(b.right(), point);
                        case MULTIPLY_ZERO_SHORT_CIRCUIT -> left == 0.0 ? 0.0 : left * eval(b.right(), point);
                    };
                }
                case Choice c -> {
                    double v = eval(c.input(), point);
                    yield eval(v >= c.minInclusive() && v < c.maxExclusive() ? c.inside() : c.outside(), point);
                }
            };
            cache.put(key, value);
            return value;
        }
    }
}
