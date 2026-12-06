package com.timelapsedeon.mtfe.engine;

import java.util.*;

/**
 * Independent double-Perlin evaluator. Immutable seed-derived state is separated from
 * thread-confined, bounded coordinate preparation tables. Only the normal 3-coordinate
 * noise path is modeled, not the legacy vertical-snapping or derivative variants.
 */
public final class SeededNoise {
    private static final double WRAP = 33554432.0;
    private static final int[][] GRADIENTS = {
        {1,1,0},{-1,1,0},{1,-1,0},{-1,-1,0},
        {1,0,1},{-1,0,1},{1,0,-1},{-1,0,-1},
        {0,1,1},{0,-1,1},{0,1,-1},{0,-1,-1},
        {1,1,0},{0,-1,1},{-1,1,0},{0,-1,-1}
    };
    public record Octave(byte[] permutation, double ox, double oy, double oz,
                         double frequency, double amplitude, double persistence) {
        public Octave {
            if (permutation.length != 256) throw new IllegalArgumentException("Permutation length");
            permutation = permutation.clone();
        }
        @Override public byte[] permutation() { return permutation.clone(); }
        private int perm(int i) { return permutation[i & 255] & 255; }
    }
    public record State(List<Octave> first, List<Octave> second, double secondScale, double factor) {
        public State { first = List.copyOf(first); second = List.copyOf(second); }
        public int octaves() { return first.size() + second.size(); }
    }
    public record Counters(long hits, long preparations) {
        Counters plus(Counters o) { return new Counters(hits + o.hits, preparations + o.preparations); }
    }
    private static final class AxisData { int cell; double fraction,fade; }
    private static double wrap(double value) {
        return value - (long)Math.floor(value / WRAP + 0.5) * WRAP;
    }
    private static void prepare(double input, double frequency, double origin,AxisData out) {
        double shifted = wrap(input * frequency) + origin;
        int cell = (int)Math.floor(shifted);
        double u = shifted - cell;
        out.cell=cell;out.fraction=u;out.fade=u*u*u*(u*(u*6.0-15.0)+10.0);
    }
    private static final class AxisTable {
        private final long[] keys;
        private final int[] cells;
        private final double[] fractions,fades;
        private final boolean[] valid;
        private final AxisData scratch=new AxisData();
        private final double frequency, origin;
        private long hits, preparations;
        AxisTable(int slots, double frequency, double origin) {
            this.keys=new long[slots];cells=new int[slots];fractions=new double[slots];fades=new double[slots];valid=new boolean[slots];
            this.frequency = frequency; this.origin = origin;
        }
        AxisData get(double v) {
            long bits = Double.doubleToRawLongBits(v);
            if(keys.length==0){preparations++;prepare(v,frequency,origin,scratch);return scratch;}
            long mixed = bits ^ (bits >>> 31);
            mixed *= 0x9e3779b97f4a7c15L;
            int index=(int)(mixed^(mixed>>>32))&(keys.length-1);
            if(valid[index]&&keys[index]==bits){
                hits++;scratch.cell=cells[index];scratch.fraction=fractions[index];scratch.fade=fades[index];return scratch;
            }
            prepare(v,frequency,origin,scratch);
            keys[index]=bits;cells[index]=scratch.cell;fractions[index]=scratch.fraction;fades[index]=scratch.fade;valid[index]=true;preparations++;
            return scratch;
        }
        Counters counters() { return new Counters(hits, preparations); }
        Counters drain() { var c=counters(); hits=preparations=0; return c; }
    }
    private static double lerp(double t, double a, double b) { return a + t * (b - a); }
    private static double corner(Octave octave, AxisData x, AxisData y, AxisData z, int dx, int dy, int dz) {
        int h = octave.perm(octave.perm(octave.perm(x.cell + dx) + y.cell + dy) + z.cell + dz);
        int[] g = GRADIENTS[h & 15];
        // Subtract zero only on the low corner; retain the same signed-zero arithmetic.
        double px = dx == 0 ? x.fraction : x.fraction - 1.0;
        double py = dy == 0 ? y.fraction : y.fraction - 1.0;
        double pz = dz == 0 ? z.fraction : z.fraction - 1.0;
        return g[0] * px + g[1] * py + g[2] * pz;
    }
    private static double edge(Octave o, AxisData x, AxisData y, AxisData z, int dy, int dz) {
        return lerp(x.fade, corner(o,x,y,z,0,dy,dz), corner(o,x,y,z,1,dy,dz));
    }
    private static double plane(Octave o, AxisData x, AxisData y, AxisData z, int dz) {
        return lerp(y.fade, edge(o,x,y,z,0,dz), edge(o,x,y,z,1,dz));
    }
    private static final class OctaveEvaluator {
        final Octave octave;
        final AxisTable x, y, z;
        OctaveEvaluator(Octave octave, int slots) {
            this.octave = octave;
            x = new AxisTable(slots, octave.frequency, octave.ox);
            y = new AxisTable(slots, octave.frequency, octave.oy);
            z = new AxisTable(slots, octave.frequency, octave.oz);
        }
        double weighted(double px, double py, double pz) {
            AxisData a = x.get(px), b = y.get(py), c = z.get(pz);
            double value = lerp(c.fade, plane(octave,a,b,c,0), plane(octave,a,b,c,1));
            // Do not precombine amplitude and persistence: that changes rounding.
            return octave.amplitude * value * octave.persistence;
        }
        Counters counters() { return x.counters().plus(y.counters()).plus(z.counters()); }
        Counters drain() { return x.drain().plus(y.drain()).plus(z.drain()); }
    }
    public static final class Session implements FieldPlan.NoiseSampler {
        private final State state;
        private final OctaveEvaluator[] first, second;
        public Session(State state, int axisSlots) {
            if (axisSlots < 0 || axisSlots > 4096 || (axisSlots != 0 && Integer.bitCount(axisSlots) != 1))
                throw new IllegalArgumentException("Axis capacity must be zero or a bounded power of two");
            this.state = Objects.requireNonNull(state);
            first = state.first.stream().map(o -> new OctaveEvaluator(o, axisSlots)).toArray(OctaveEvaluator[]::new);
            second = state.second.stream().map(o -> new OctaveEvaluator(o, axisSlots)).toArray(OctaveEvaluator[]::new);
        }
        private static double stack(OctaveEvaluator[] octaves, double x, double y, double z) {
            double result = 0.0;
            for (OctaveEvaluator octave : octaves) result += octave.weighted(x,y,z);
            return result;
        }
        @Override public double sample(double x, double y, double z) {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z))
                throw new IllegalArgumentException("Non-finite coordinate outside reference contract");
            double a = stack(first,x,y,z);
            double b = stack(second,x*state.secondScale,y*state.secondScale,z*state.secondScale);
            return (a+b)*state.factor;
        }
        public State state() { return state; }
        public Counters drainCounters() {
            Counters c=new Counters(0,0);
            for(var o:first) c=c.plus(o.drain());
            for(var o:second) c=c.plus(o.drain());
            return c;
        }
        public Counters counters() {
            Counters c = new Counters(0,0);
            for (OctaveEvaluator o : first) c = c.plus(o.counters());
            for (OctaveEvaluator o : second) c = c.plus(o.counters());
            return c;
        }
    }
    private SeededNoise() {}
}
