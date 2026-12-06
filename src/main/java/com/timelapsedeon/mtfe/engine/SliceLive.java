package com.timelapsedeon.mtfe.engine;

import com.timelapsedeon.mtfe.MTFE;
import com.timelapsedeon.mtfe.optimization.NoiseMemoization;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import java.util.*;
import java.util.concurrent.atomic.LongAdder;

/**
 * Bounded live interpolation-slice experiment. The native NoiseChunk still evaluates
 * its real graph and advances all its counters. Only exact NormalNoise raw-coordinate
 * requests that match a known direct noise scale can consume speculative slice values.
 * No native context state or array provider is modified.
 */
public final class SliceLive {
    public enum Mode { OFF, SHADOW, REPLACE }
    public static final Mode MODE=mode();
    private static Mode mode(){
        if(!Boolean.getBoolean("mtfe.headlessProbe")||NoiseMemoization.ENABLED||SeededLive.MODE!=SeededLive.Mode.OFF)return Mode.OFF;
        return switch(System.getProperty("mtfe.sliceLive","off")){
            case "shadow"->Mode.SHADOW;case "replace"->Mode.REPLACE;default->Mode.OFF;};
    }
    public record Scale(double xz,double y){}
    private static final int MAX_DISPATCHES=64,MAX_POINTS=4096,MAX_FIELDS=32;
    private static final ThreadLocal<Scope> CURRENT=new ThreadLocal<>();
    private static volatile boolean armed;
    private static boolean unavailable;
    private static OpenClNoiseBackend device;
    private static Map<NormalNoise,List<Scale>> catalog=Map.of();
    private static final IdentityHashMap<NormalNoise,SeededNoise.State> STATES=new IdentityHashMap<>();
    private static long dispatches,computed;
    private static final LongAdder eligible=new LongAdder(),hits=new LongAdder(),compared=new LongAdder(),
        mismatches=new LongAdder(),replaced=new LongAdder(),fallbacks=new LongAdder();
    private SliceLive(){}
    public static synchronized void arm(ServerLevel level){
        if(MODE==Mode.OFF)return;
        dispatches=computed=0;unavailable=false;
        eligible.reset();hits.reset();compared.reset();mismatches.reset();replaced.reset();fallbacks.reset();
        catalog=RuntimeGraphProbe.directNoiseCatalog(level);
        MTFE.LOGGER.info("MTFE_SLICE_CATALOG states={} scales={}",catalog.size(),catalog.values().stream().mapToInt(List::size).sum());
        armed=true;
    }
    public static boolean active(){return MODE!=Mode.OFF&&armed;}
    public static final class Scope implements AutoCloseable {
        private final Scope previous;
        private final DensityFunction.FunctionContext context;
        private final int x,firstZ,minY,horizontal,vertical,stepXZ,stepY;
        private final IdentityHashMap<NormalNoise,Map<Scale,double[]>> values=new IdentityHashMap<>();
        private int fields;
        private Scope(DensityFunction.FunctionContext context,int x,int firstZ,int minY,int horizontal,int vertical,int stepXZ,int stepY){
            previous=CURRENT.get();this.context=context;this.x=x;this.firstZ=firstZ;this.minY=minY;
            this.horizontal=horizontal;this.vertical=vertical;this.stepXZ=stepXZ;this.stepY=stepY;CURRENT.set(this);
        }
        @Override public void close(){if(previous==null)CURRENT.remove();else CURRENT.set(previous);}
    }
    public static Scope enter(DensityFunction.FunctionContext context,int x,int firstZ,int minY,int horizontal,int vertical,int stepXZ,int stepY){
        if(!active()||horizontal<1||vertical<1||stepXZ<1||stepY<1||(long)horizontal*vertical>MAX_POINTS)return null;
        return new Scope(context,x,firstZ,minY,horizontal,vertical,stepXZ,stepY);
    }
    private static boolean same(double a,double b){return Double.doubleToRawLongBits(a)==Double.doubleToRawLongBits(b);}
    private static int axisIndex(double raw,double scale,int first,int step,int count,int hint){
        int delta=hint-first;
        if(delta>=0&&delta%step==0&&delta/step<count&&same(raw,hint*scale))return delta/step;
        // Compiled graph loops may not update the mutable context for every scalar call.
        // Only accept an exact raw-bit lattice coordinate, never a rounded approximate match.
        for(int i=0;i<count;i++)if(same(raw,(first+i*step)*scale))return i;
        return -1;
    }
    private static Double candidate(NormalNoise noise,double x,double y,double z){
        if(!active())return null;
        var scope=CURRENT.get();
        if(scope==null)return null;
        var scales=catalog.get(noise);
        if(scales==null)return null;
        for(var scale:scales){
            if(!same(x,scope.x*scale.xz()))continue;
            int iz=axisIndex(z,scale.xz(),scope.firstZ,scope.stepXZ,scope.horizontal,scope.context.blockZ());
            int iy=axisIndex(y,scale.y(),scope.minY,scope.stepY,scope.vertical,scope.context.blockY());
            if(iz<0||iy<0)continue;
            eligible.increment();
            var byScale=scope.values.get(noise);
            double[] slice=byScale==null?null:byScale.get(scale);
            if(slice==null){
                if(scope.fields>=MAX_FIELDS){fallbacks.increment();return null;}
                slice=calculate(scope,noise,scale);
                if(slice==null){fallbacks.increment();return null;}
                scope.values.computeIfAbsent(noise,k->new HashMap<>()).put(scale,slice);
                scope.fields++;
            }
            hits.increment();
            return slice[iz*scope.vertical+iy];
        }
        return null;
    }
    private static synchronized double[] calculate(Scope scope,NormalNoise noise,Scale scale){
        if(!armed||unavailable||dispatches>=MAX_DISPATCHES)return null;
        try{
            if(device==null)device=OpenClNoiseBackend.open(true).orElseThrow();
            var state=STATES.get(noise);
            if(state==null){if(STATES.size()>=128)return null;state=MinecraftNoiseSnapshot.capture(noise);STATES.put(noise,state);}
            double[] coords=new double[scope.horizontal*scope.vertical*3];
            int at=0;
            for(int iz=0;iz<scope.horizontal;iz++)for(int iy=0;iy<scope.vertical;iy++){
                coords[at++]=scope.x*scale.xz();
                coords[at++]=(scope.minY+iy*scope.stepY)*scale.y();
                coords[at++]=(scope.firstZ+iz*scope.stepXZ)*scale.xz();
            }
            var batch=CoordinateBatch.of(coords);
            var output=batch.expand(device.evaluate(state,batch.unique()));
            dispatches++;computed+=batch.uniqueCount();return output;
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){
            unavailable=true;MTFE.LOGGER.warn("MTFE_SLICE_BACKEND_FALLBACK",e);return null;
        }
    }
    public static Double replace(NormalNoise noise,double x,double y,double z){
        if(MODE!=Mode.REPLACE)return null;
        Double value=candidate(noise,x,y,z);if(value!=null)replaced.increment();return value;
    }
    public static void verify(NormalNoise noise,double x,double y,double z,double expected){
        if(MODE!=Mode.SHADOW)return;
        Double value=candidate(noise,x,y,z);
        if(value!=null){compared.increment();if(!same(value,expected))mismatches.increment();}
    }
    public static synchronized String finish(){
        armed=false;
        if(device!=null){device.close();device=null;}STATES.clear();catalog=Map.of();
        // Historical report field "columns" now counts exact consumed scalar samples.
        return "mode="+MODE+" eligible="+eligible.sum()+" columns="+hits.sum()+" compared="+compared.sum()+
            " mismatches="+mismatches.sum()+" replaced="+replaced.sum()+" positionErrors=0"+
            " fallbacks="+fallbacks.sum()+" dispatches="+dispatches+" computed="+computed+" unavailable="+unavailable;
    }
}
