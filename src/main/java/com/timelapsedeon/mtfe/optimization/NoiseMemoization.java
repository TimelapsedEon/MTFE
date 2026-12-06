package com.timelapsedeon.mtfe.optimization;

import java.util.concurrent.atomic.LongAdder;

/** Experimental, default-off, scoped to the synchronous chunk noise-fill method. */
public final class NoiseMemoization {
    public static final boolean ENABLED = Boolean.getBoolean("mtfe.noiseCache");
    public static final boolean VERIFY = ENABLED && Boolean.getBoolean("mtfe.verifyCache");
    private static final int CAPACITY = 4096;
    private static final ThreadLocal<Scope> LOCAL = new ThreadLocal<>();
    private static final LongAdder HITS = new LongAdder();
    private static final LongAdder MISSES = new LongAdder();
    private static final LongAdder VERIFIED = new LongAdder();
    private static final LongAdder MISMATCHES = new LongAdder();

    private NoiseMemoization() {}

    private static final class Scope {
        final ExactNoiseCache cache = new ExactNoiseCache(CAPACITY);
        boolean active;
    }

    public static void begin() {
        Scope scope = LOCAL.get();
        if (scope == null) {
            scope = new Scope();
            LOCAL.set(scope);
        }
        scope.cache.clear();
        scope.active = true;
    }

    public static ExactNoiseCache current() {
        Scope scope = LOCAL.get();
        return scope != null && scope.active ? scope.cache : null;
    }

    public static void end() {
        Scope scope = LOCAL.get();
        if (scope == null || !scope.active) return;
        HITS.add(scope.cache.hits());
        MISSES.add(scope.cache.misses());
        VERIFIED.add(scope.cache.verified());
        MISMATCHES.add(scope.cache.mismatches());
        scope.cache.clear();
        scope.active = false;
    }

    // Called only between completed test batches.
    public static void reset() { HITS.reset(); MISSES.reset(); VERIFIED.reset(); MISMATCHES.reset(); }
    public static String verificationReport() { return "verified=" + VERIFIED.sum() + " mismatches=" + MISMATCHES.sum(); }
    public static String report() { return "hits=" + HITS.sum() + " misses=" + MISSES.sum(); }
}
