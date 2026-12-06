package com.timelapsedeon.mtfe.optimization;

import java.util.Arrays;

/** Direct-mapped exact memoization. Owner identity and all three IEEE-754 bit patterns are checked.
 * A collision is a miss, never a substituted value. One instance belongs to one thread.
 */
public final class ExactNoiseCache {
    private final Object[] owners;
    private final long[] xs, ys, zs;
    private final double[] values;
    private final int mask;
    private long hits, misses, verified, mismatches;

    public ExactNoiseCache(int capacity) {
        if (capacity < 1 || Integer.bitCount(capacity) != 1)
            throw new IllegalArgumentException("capacity must be a positive power of two");
        owners = new Object[capacity];
        xs = new long[capacity]; ys = new long[capacity]; zs = new long[capacity];
        values = new double[capacity];
        mask = capacity - 1;
    }

    private static long mix(long v) {
        v ^= v >>> 33;
        v *= 0xff51afd7ed558ccdL;
        return v ^ (v >>> 33);
    }

    public int slot(Object owner, double x, double y, double z) {
        long h = mix(Double.doubleToRawLongBits(x))
                ^ Long.rotateLeft(mix(Double.doubleToRawLongBits(y)), 21)
                ^ Long.rotateLeft(mix(Double.doubleToRawLongBits(z)), 42)
                ^ mix(System.identityHashCode(owner));
        return (int)(h ^ (h >>> 32)) & mask;
    }

    public boolean find(int slot, Object owner, double x, double y, double z) {
        boolean hit = matches(slot, owner, x, y, z);
        if (hit) hits++; else misses++;
        return hit;
    }

    public boolean contains(int slot,Object owner,double x,double y,double z){return matches(slot,owner,x,y,z);}
    private boolean matches(int slot, Object owner, double x, double y, double z) {
        return owners[slot] == owner
            && xs[slot] == Double.doubleToRawLongBits(x)
            && ys[slot] == Double.doubleToRawLongBits(y)
            && zs[slot] == Double.doubleToRawLongBits(z);
    }
    public void verify(int slot, Object owner, double x, double y, double z, double actual) {
        if (!matches(slot, owner, x, y, z)) return;
        verified++;
        if (Double.doubleToRawLongBits(values[slot]) != Double.doubleToRawLongBits(actual)) mismatches++;
    }
    public long verified() { return verified; }
    public long mismatches() { return mismatches; }

    public double value(int slot) { return values[slot]; }

    public void put(int slot, Object owner, double x, double y, double z, double value) {
        owners[slot] = owner;
        xs[slot] = Double.doubleToRawLongBits(x);
        ys[slot] = Double.doubleToRawLongBits(y);
        zs[slot] = Double.doubleToRawLongBits(z);
        values[slot] = value;
    }

    public long hits() { return hits; }
    public long misses() { return misses; }

    public void resetCounters() { hits = misses = verified = mismatches = 0; }
    public void clear() {
        Arrays.fill(owners, null);
        resetCounters();
    }
}
