package com.timelapsedeon.mtfe.engine;

import com.timelapsedeon.mtfe.optimization.NoiseMemoization;
import com.timelapsedeon.mtfe.optimization.ExactNoiseCache;
import java.util.*;
import java.util.concurrent.atomic.*;

/** Experimental live noise executor. Shadow mode is read-only; replacement requires the headless probe. */
public final class SeededLive {
    public enum Mode { OFF, SHADOW, REPLACE }
    public static final Mode MODE=mode();
    private static Mode mode() {
        if(NoiseMemoization.ENABLED) return Mode.OFF;
        return switch(System.getProperty("mtfe.seededLive","off")) {
            case "shadow" -> Mode.SHADOW;
            case "replace" -> Boolean.getBoolean("mtfe.headlessProbe")?Mode.REPLACE:Mode.OFF;
            default -> Mode.OFF;
        };
    }
    private static final int AXIS_SLOTS=32, MAX_AXIS_ENTRIES=16384, MAX_SESSIONS=32;
    private static final AtomicLong EPOCH=new AtomicLong();
    private static final ThreadLocal<Worker> WORKER=new ThreadLocal<>();
    private static final LongAdder VERIFIED=new LongAdder(), MISMATCHES=new LongAdder(),
            REPLACED=new LongAdder(), FALLBACKS=new LongAdder(), HITS=new LongAdder(), PREPARATIONS=new LongAdder(), MEMO_HITS=new LongAdder(), MEMO_MISSES=new LongAdder();
    private SeededLive() {}
    public static boolean active() { Worker w=WORKER.get(); return w!=null && w.active; }
    private static final class Worker {
        final long epoch=EPOCH.get();
        // Keys contain copied octave state, not Minecraft world references.
        final IdentityHashMap<SeededNoise.State,SeededNoise.Session> sessions=new IdentityHashMap<>();
        final ExactNoiseCache memo=new ExactNoiseCache(8192);
        int allocated;
        boolean active;
        long verified,mismatches,replaced,fallbacks,axisHits,axisPreparations,memoHits,memoMisses;
        void drain() {
            memoHits+=memo.hits(); memoMisses+=memo.misses(); memo.resetCounters();
            for(var s:sessions.values()) {
                var c=s.drainCounters();
                axisHits+=c.hits(); axisPreparations+=c.preparations();
            }
        }
        SeededNoise.Session session(SeededNoise.State state) {
            var s=sessions.get(state);
            if(s!=null) return s;
            long cost=(long)state.octaves()*3*AXIS_SLOTS;
            if(cost>MAX_AXIS_ENTRIES) return null;
            if(sessions.size()>=MAX_SESSIONS || allocated+cost>MAX_AXIS_ENTRIES) {
                drain(); sessions.clear(); memo.clear(); allocated=0;
            }
            s=new SeededNoise.Session(state,AXIS_SLOTS);
            sessions.put(state,s); allocated+=(int)cost;
            return s;
        }
        void finish() {
            drain();
            VERIFIED.add(verified); MISMATCHES.add(mismatches); REPLACED.add(replaced); FALLBACKS.add(fallbacks);
            HITS.add(axisHits); PREPARATIONS.add(axisPreparations); MEMO_HITS.add(memoHits); MEMO_MISSES.add(memoMisses);
            verified=mismatches=replaced=fallbacks=axisHits=axisPreparations=memoHits=memoMisses=0;
            active=false;
        }
    }
    public static final class Scope implements AutoCloseable {
        private final Worker owner;
        private boolean closed;
        private Scope(Worker owner) { this.owner=owner; }
        @Override public void close() { if(!closed && owner!=null) owner.finish(); closed=true; }
    }
    public static Scope enter() {
        if(MODE==Mode.OFF) return new Scope(null);
        Worker w=WORKER.get();
        if(w==null || (!w.active && w.epoch!=EPOCH.get())) { w=new Worker(); WORKER.set(w); }
        if(w.active) return new Scope(null);
        w.active=true;
        return new Scope(w);
    }
    private static Double candidate(Worker w,SeededNoise.State state,double x,double y,double z) {
        if(state==null || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || Math.abs(x)>1e9 || Math.abs(y)>1e9 || Math.abs(z)>1e9) return null;
        try {
            var s=w.session(state);
            if(s==null) return null;
            int slot=w.memo.slot(state,x,y,z);
            if(w.memo.find(slot,state,x,y,z)) return w.memo.value(slot);
            double result=s.sample(x,y,z);
            w.memo.put(slot,state,x,y,z,result);
            return result;
        } catch(RuntimeException unavailable) { return null; }
    }
    public static Double replace(SeededNoise.State state,double x,double y,double z) {
        Worker w=WORKER.get();
        if(MODE!=Mode.REPLACE || w==null || !w.active) return null;
        Double value=candidate(w,state,x,y,z);
        if(value==null) w.fallbacks++; else w.replaced++;
        return value;
    }
    public static void verify(SeededNoise.State state,double x,double y,double z,double expected) {
        Worker w=WORKER.get();
        if(MODE!=Mode.SHADOW || w==null || !w.active) return;
        Double actual=candidate(w,state,x,y,z);
        if(actual==null) { w.fallbacks++; return; }
        w.verified++;
        if(Double.doubleToRawLongBits(actual)!=Double.doubleToRawLongBits(expected)) w.mismatches++;
    }
    public static void newEpoch() { EPOCH.incrementAndGet(); }
    public static void reset() {
        VERIFIED.reset(); MISMATCHES.reset(); REPLACED.reset(); FALLBACKS.reset(); HITS.reset(); PREPARATIONS.reset(); MEMO_HITS.reset(); MEMO_MISSES.reset();
    }
    public static String report() {
        return "mode="+MODE+" verified="+VERIFIED.sum()+" mismatches="+MISMATCHES.sum()+" replaced="+REPLACED.sum()
                +" fallbacks="+FALLBACKS.sum()+" axisHits="+HITS.sum()+" axisPreparations="+PREPARATIONS.sum()
                +" memoHits="+MEMO_HITS.sum()+" memoMisses="+MEMO_MISSES.sum();
    }
}
