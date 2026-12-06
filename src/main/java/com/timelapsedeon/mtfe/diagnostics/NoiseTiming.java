package com.timelapsedeon.mtfe.diagnostics;

import java.util.Locale;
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
    public static void reset() { CURRENT.set(new Counters()); }
    public static String report() { return CURRENT.get().summary(); }
    public record Sample(Counters counters, long started) {}

    public static final class Counters {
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
