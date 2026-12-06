package com.timelapsedeon.mtfe.diagnostics;

import java.util.Locale;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.atomic.AtomicReference;

/** Opt-in timing of completed synchronous noise fills; bounded memory. */
public final class NoiseTiming {
    public static final boolean ENABLED = Boolean.getBoolean("mtfe.timing");
    private static final AtomicReference<Counters> CURRENT = new AtomicReference<>(new Counters());
    private NoiseTiming() {}
    public static Sample begin() { return new Sample(CURRENT.get(), System.nanoTime()); }
    public static void finish(Sample sample) {
        if (sample != null) sample.counters.record(System.nanoTime() - sample.started);
    }
    // Coordinate tracking is confined to the opt-in, finite headless probe.
    public static final boolean TRACK_COORDINATES = Boolean.getBoolean("mtfe.headlessProbe");
    public static void finish(Sample sample, Object generator, long pos) {
        if (sample == null) return;
        sample.counters.record(System.nanoTime() - sample.started);
        if (TRACK_COORDINATES) sample.counters.recordChunk(generator, pos);
    }
    public static String coordinateReport() { return CURRENT.get().coordinateSummary(); }

    public static void reset() { CURRENT.set(new Counters()); }
    public static String report() { return CURRENT.get().summary(); }
    public record Sample(Counters counters, long started) {}

    private record ChunkKey(Object generator, long pos) {
        @Override public boolean equals(Object other) {
            return other instanceof ChunkKey key && generator == key.generator && pos == key.pos;
        }
        @Override public int hashCode() {
            return 31 * System.identityHashCode(generator) + Long.hashCode(pos);
        }
    }
    public static final class Counters {
        private final Map<ChunkKey, Integer> coordinates = new HashMap<>();
        private long overflow;
        public synchronized void recordChunk(Object generator, long pos) {
            ChunkKey key = new ChunkKey(generator, pos);
            if (coordinates.size() >= 8192 && !coordinates.containsKey(key)) {
                overflow++;
                return;
            }
            coordinates.merge(key, 1, Integer::sum);
        }
        public synchronized String coordinateSummary() {
            long repeats = 0;
            int max = 0;
            for (int n : coordinates.values()) {
                repeats += n - 1L;
                max = Math.max(max, n);
            }
            return "unique=" + coordinates.size() + " repeat=" + repeats + " maxPerCoordinate=" + max + " overflow=" + overflow;
        }
        private final LongAdder count = new LongAdder();
        private final LongAdder nanos = new LongAdder();
        private final AtomicLong max = new AtomicLong();
        public void record(long elapsed) {
            if (elapsed < 0) return;
            nanos.add(elapsed);
            max.accumulateAndGet(elapsed, Math::max);
            count.increment();
        }
        public long count() { return count.sum(); }
        public long totalNanos() { return nanos.sum(); }
        public long maxNanos() { return max.get(); }
        public String summary() {
            long n = count(), total = totalNanos();
            return String.format(Locale.ROOT,
                "Completed noise fills=%d, summed elapsed=%.3f ms, mean=%.3f ms, max=%.3f ms (all noise-based dimensions; not CPU time or chunks/sec)",
                n, total / 1e6, n == 0 ? 0.0 : total / (double)n / 1e6, maxNanos() / 1e6);
        }
    }
}
