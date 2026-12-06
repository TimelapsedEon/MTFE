package com.timelapsedeon.mtfe.engine;

import com.timelapsedeon.mtfe.optimization.ExactNoiseCache;
import com.timelapsedeon.mtfe.optimization.NoiseMemoization;
import java.lang.ref.WeakReference;
import java.util.*;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Live, exact native noise field broker. No replacement math, world access, generated
 * height or LOD writes. Cache scope is the actual immutable seeded noise identity,
 * never a seed alone. Bounded session owns caches; threads hold weak references.
 * Shared tier is opportunistic and never waits for another consumer.
 */
public final class TerrainFieldBroker {
    public enum Mode { OFF, SHADOW, ON }
    public enum Consumer { CHUNK, BASE_HEIGHT, STREAMS, SEEDGEN, GENERATION_WORKER }
    private static final int LOCAL_SLOTS=8192, MAX_WORKERS=32, STRIPES=16, SHARED_SLOTS=2048;
    private static final ThreadLocal<Admission> LOCAL=new ThreadLocal<>();
    private static final ThreadLocal<Consumer> SCOPE=new ThreadLocal<>();
    private static volatile Session current;
    private static volatile boolean streamsPresent,seedgenPresent,c2mePresent;
    private TerrainFieldBroker(){}
    public static boolean allowed(){
        return !NoiseMemoization.ENABLED&&SeededLive.MODE==SeededLive.Mode.OFF&&SliceLive.MODE==SliceLive.Mode.OFF;
    }
    public static boolean active(){return current!=null;}
    public static Mode mode(){var s=current;return s==null?Mode.OFF:s.mode;}
    public static void configure(boolean streams,boolean seedgen){configure(streams,seedgen,false);}
    public static void configure(boolean streams,boolean seedgen,boolean c2me){streamsPresent=streams;seedgenPresent=seedgen;c2mePresent=c2me;}
    public static synchronized void setMode(Mode mode){
        if(mode!=Mode.OFF&&!allowed())throw new IllegalStateException("Conflicting MTFE experimental backend enabled");
        current=mode==Mode.OFF?null:new Session(mode);
    }
    public static synchronized void stop(){current=null;}
    public static void start(){
        stop();
        String mode=System.getProperty("mtfe.broker","off").toLowerCase(Locale.ROOT);
        if(mode.equals("shadow"))setMode(Mode.SHADOW);
        else if(mode.equals("on"))setMode(Mode.ON);
    }
    /** Single writer per worker; opaque snapshot reads need no atomic RMW. */
    private static final class Counter {
        private static final VarHandle VALUE;
        static {try{VALUE=MethodHandles.lookup().findVarHandle(Counter.class,"value",long.class);}
            catch(ReflectiveOperationException e){throw new ExceptionInInitializerError(e);}}
        private long value;
        void increment(){VALUE.setOpaque(this,(long)VALUE.getOpaque(this)+1L);}
        long sum(){return (long)VALUE.getOpaque(this);}
        void add(long n){VALUE.setOpaque(this,(long)VALUE.getOpaque(this)+n);}
    }
    private static final class Stats {
        final Counter requests=new Counter(),localHits=new Counter(),sharedHits=new Counter(),
            crossHits=new Counter(),nativeCalls=new Counter(),avoided=new Counter(),verified=new Counter(),mismatches=new Counter(),
            bypassed=new Counter(),contended=new Counter();
        void add(Stats o){
            requests.add(o.requests.sum());localHits.add(o.localHits.sum());sharedHits.add(o.sharedHits.sum());
            crossHits.add(o.crossHits.sum());nativeCalls.add(o.nativeCalls.sum());avoided.add(o.avoided.sum());
            verified.add(o.verified.sum());mismatches.add(o.mismatches.sum());bypassed.add(o.bypassed.sum());contended.add(o.contended.sum());
        }
        String report(Consumer c){
            return "consumer="+c+" requests="+requests.sum()+" localHits="+localHits.sum()+" sharedHits="+sharedHits.sum()+
                " crossHits="+crossHits.sum()+" nativeCalls="+nativeCalls.sum()+" avoided="+avoided.sum()+" verified="+verified.sum()+" mismatches="+mismatches.sum()+
                " bypassed="+bypassed.sum()+" contended="+contended.sum();
        }
    }
    private static final class Stripe {
        final ReentrantLock lock=new ReentrantLock();
        final ExactNoiseCache cache=new ExactNoiseCache(SHARED_SLOTS);
        final byte[] ownerConsumer=new byte[SHARED_SLOTS];
    }
    private static final class Session {
        final Mode mode;
        final Stripe[] stripes=(streamsPresent||seedgenPresent)?new Stripe[STRIPES]:new Stripe[0];
        final List<Worker> workers=new ArrayList<>();
        volatile boolean failed;
        Session(Mode mode){this.mode=mode;for(int i=0;i<stripes.length;i++)stripes[i]=new Stripe();}
        synchronized Worker admit(Consumer hint){
            if(workers.size()>=MAX_WORKERS)return null;
            var w=new Worker(this,hint);workers.add(w);return w;
        }
        synchronized List<Worker> snapshot(){return List.copyOf(workers);}
    }
    private static final class Worker {
        final Session session;
        final Consumer hint;
        final Stats[] stats=Arrays.stream(Consumer.values()).map(x->new Stats()).toArray(Stats[]::new);
        final ExactNoiseCache local=new ExactNoiseCache(LOCAL_SLOTS);
        final byte[] ownerConsumer=new byte[LOCAL_SLOTS];
        long hitSequence;
        // Disable a low-reuse local path for a bounded interval; re-evaluate later.
        final int[] requests=new int[Consumer.values().length],hits=new int[Consumer.values().length],cooldown=new int[Consumer.values().length];
        Worker(Session session,Consumer hint){this.session=session;this.hint=hint;}
        boolean admit(Consumer c){
            int i=c.ordinal();
            if(cooldown[i]>0){cooldown[i]--;return false;}
            if(requests[i]>=4096){
                if(hits[i]<128){cooldown[i]=4096;requests[i]=hits[i]=0;return false;}
                requests[i]=hits[i]=0;
            }
            requests[i]++;return true;
        }
    }
    /** Observed worker names are attribution only, not a purity assumption. */
    static Consumer workerHint(String name){
        String n=name.toLowerCase(Locale.ROOT);
        if(streamsPresent&&(n.startsWith("streamsreflowing-")||n.startsWith("sr-chunkfill-")))return Consumer.STREAMS;
        if(seedgenPresent&&(n.startsWith("voxyseedgen worker")||n.startsWith("voxyseedgen fill")))return Consumer.SEEDGEN;
        if(c2mePresent&&n.startsWith("c2me-worker-"))return Consumer.GENERATION_WORKER;
        return null;
    }
    public static final class Scope implements AutoCloseable {
        final Consumer prior;
        Scope(Consumer c){prior=SCOPE.get();if(prior==null)SCOPE.set(c);}
        @Override public void close(){if(prior==null)SCOPE.remove();else SCOPE.set(prior);}
    }
    public static Scope enter(Consumer c){return new Scope(c);}
    private static final class Admission {
        final WeakReference<Session> session;
        final Consumer hint;
        WeakReference<Worker> worker;
        boolean denied;
        Admission(Session s){session=new WeakReference<>(s);hint=workerHint(Thread.currentThread().getName());}
    }
    private static Worker worker(Session s){
        var a=LOCAL.get();
        if(a==null||a.session.get()!=s){a=new Admission(s);LOCAL.set(a);}
        if(a.denied||(a.hint==null&&SCOPE.get()==null))return null;
        var w=a.worker==null?null:a.worker.get();
        if(w!=null)return w;
        w=s.admit(a.hint);
        if(w==null)a.denied=true;else a.worker=new WeakReference<>(w);
        return w;
    }
    private static Consumer consumer(Worker w){
        if(w.hint==Consumer.STREAMS||w.hint==Consumer.SEEDGEN)return w.hint;
        var scope=SCOPE.get();return scope!=null?scope:w.hint;
    }
    private static boolean valid(double x,double y,double z){
        return Double.isFinite(x)&&Double.isFinite(y)&&Double.isFinite(z)&&Math.abs(x)<=1e9&&Math.abs(y)<=1e9&&Math.abs(z)<=1e9;
    }
    private static boolean share(int slot){return (slot&3)==0;}
    private static Stripe stripe(Session s,int slot){return s.stripes[(slot>>>2)&(STRIPES-1)];}
    /** Cached result, or null to execute installed native/modded noise implementation. */
    public static Double lookup(Object owner,double x,double y,double z){
        var s=current;if(s==null||s.failed||!valid(x,y,z))return null;
        var w=worker(s);if(w==null)return null;
        var c=consumer(w);if(c==null)return null;
        var stats=w.stats[c.ordinal()];stats.requests.increment();
        if(!w.admit(c)){stats.bypassed.increment();return null;}
        int slot=w.local.slot(owner,x,y,z);
        boolean found=w.local.find(slot,owner,x,y,z);
        double value=0;
        if(found){
            value=w.local.value(slot);stats.localHits.increment();
            if(w.ownerConsumer[slot]!=c.ordinal())stats.crossHits.increment();
        }else if(s.stripes.length>0&&share(slot)){
            var sh=stripe(s,slot);
            if(sh.lock.tryLock())try{
                int at=sh.cache.slot(owner,x,y,z);
                if(sh.cache.find(at,owner,x,y,z)){
                    found=true;value=sh.cache.value(at);
                    byte origin=sh.ownerConsumer[at];w.local.put(slot,owner,x,y,z,value);w.ownerConsumer[slot]=origin;
                    stats.sharedHits.increment();if(origin!=c.ordinal())stats.crossHits.increment();
                }
            }finally{sh.lock.unlock();}
            else stats.contended.increment();
        }
        if(!found)return null;
        w.hits[c.ordinal()]++;
        // Every shadow hit, initial 256 hits per worker and periodic live hits execute native.
        long seq=++w.hitSequence;
        if(s.mode==Mode.SHADOW||seq<=256||(seq&1023)==0||s.failed||current!=s)return null;
        stats.avoided.increment();return value;
    }
    /** Called only after installed native evaluation. In shadow, compare every cache hit. */
    public static void observe(Object owner,double x,double y,double z,double actual){
        var s=current;if(s==null||s.failed||!valid(x,y,z)||!Double.isFinite(actual))return;
        var w=worker(s);if(w==null)return;
        var c=consumer(w);if(c==null)return;
        var stats=w.stats[c.ordinal()];stats.nativeCalls.increment();
        if(w.cooldown[c.ordinal()]>0)return;
        int slot=w.local.slot(owner,x,y,z);
        if(w.local.contains(slot,owner,x,y,z)){
            stats.verified.increment();
            if(Double.doubleToRawLongBits(w.local.value(slot))!=Double.doubleToRawLongBits(actual)){
                stats.mismatches.increment();s.failed=true;return;
            }
        }
        w.local.put(slot,owner,x,y,z,actual);w.ownerConsumer[slot]=(byte)c.ordinal();
        if(s.stripes.length>0&&share(slot)){
            var sh=stripe(s,slot);
            if(sh.lock.tryLock())try{
                int at=sh.cache.slot(owner,x,y,z);
                if(sh.cache.contains(at,owner,x,y,z)&&Double.doubleToRawLongBits(sh.cache.value(at))!=Double.doubleToRawLongBits(actual)){
                    stats.mismatches.increment();s.failed=true;return;
                }
                sh.cache.put(at,owner,x,y,z,actual);sh.ownerConsumer[at]=(byte)c.ordinal();
            }finally{sh.lock.unlock();}
            else stats.contended.increment();
        }
    }
    public static List<String> report(){
        var s=current;
        if(s==null)return List.of("mode=OFF");
        List<String> lines=new ArrayList<>();
        var workers=s.snapshot();
        lines.add("mode="+s.mode+" failed="+s.failed+" workers="+workers.size()+" maxWorkers="+MAX_WORKERS+
            " localSlots="+LOCAL_SLOTS+" sharedSlots="+(s.stripes.length*SHARED_SLOTS));
        for(var c:Consumer.values()){
            var stats=new Stats();for(var w:workers)stats.add(w.stats[c.ordinal()]);
            lines.add(stats.report(c));
        }
        return lines;
    }
}
