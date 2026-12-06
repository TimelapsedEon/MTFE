package com.timelapsedeon.mtfe.engine;

import com.timelapsedeon.mtfe.MTFE;
import com.timelapsedeon.mtfe.optimization.NoiseMemoization;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import java.util.*;
import java.util.concurrent.atomic.LongAdder;

/**
 * Bounded live native interpolation-slice experiment. Only the direct, pure vanilla
 * Noise leaf is eligible. Native NoiseChunk owns cache counters, interpolation,
 * structure/blending context and all block writes. No replacement in a normal game.
 */
public final class SliceLive {
    public enum Mode { OFF, SHADOW, REPLACE }
    public static final Mode MODE=mode();
    private static Mode mode(){
        if(!Boolean.getBoolean("mtfe.headlessProbe")||NoiseMemoization.ENABLED||SeededLive.MODE!=SeededLive.Mode.OFF)return Mode.OFF;
        return switch(System.getProperty("mtfe.sliceLive","off")){
            case "shadow"->Mode.SHADOW;case "replace"->Mode.REPLACE;default->Mode.OFF;};
    }
    private static final int MAX_DISPATCHES=64,MAX_POINTS=4096,MAX_FIELDS=32;
    private static final ThreadLocal<Scope> CURRENT=new ThreadLocal<>();
    private static volatile boolean armed;
    private static boolean unavailable;
    private static OpenClNoiseBackend device;
    private static final IdentityHashMap<NormalNoise,SeededNoise.State> STATES=new IdentityHashMap<>();
    private static long dispatches,computed;
    private static final LongAdder eligible=new LongAdder(),columns=new LongAdder(),compared=new LongAdder(),
        mismatches=new LongAdder(),replaced=new LongAdder(),fallbacks=new LongAdder(),positionErrors=new LongAdder();
    private SliceLive(){}
    public static synchronized void arm(){
        if(MODE==Mode.OFF)return;
        dispatches=computed=0;unavailable=false;
        eligible.reset();columns.reset();compared.reset();mismatches.reset();replaced.reset();fallbacks.reset();positionErrors.reset();
        armed=true;
    }
    public static boolean active(){return MODE!=Mode.OFF&&armed;}
    public static final class Scope implements AutoCloseable {
        private final Scope previous;
        private final DensityFunction.FunctionContext context;
        private final DensityFunction.ContextProvider provider;
        private final int x,firstZ,minY,horizontal,vertical,stepXZ,stepY;
        private final IdentityHashMap<Object,double[]> values=new IdentityHashMap<>();
        private Scope(DensityFunction.FunctionContext context,DensityFunction.ContextProvider provider,int x,int firstZ,int minY,int horizontal,int vertical,int stepXZ,int stepY){
            previous=CURRENT.get();this.context=context;this.provider=provider;this.x=x;this.firstZ=firstZ;this.minY=minY;
            this.horizontal=horizontal;this.vertical=vertical;this.stepXZ=stepXZ;this.stepY=stepY;CURRENT.set(this);
        }
        @Override public void close(){if(previous==null)CURRENT.remove();else CURRENT.set(previous);}
    }
    public static Scope enter(DensityFunction.FunctionContext context,DensityFunction.ContextProvider provider,int x,int firstZ,int minY,int horizontal,int vertical,int stepXZ,int stepY){
        if(!active()||horizontal<1||vertical<1||stepXZ<1||stepY<1||(long)horizontal*vertical>MAX_POINTS)return null;
        return new Scope(context,provider,x,firstZ,minY,horizontal,vertical,stepXZ,stepY);
    }
    public record Column(double[] values,int offset,int x,int z,int minY,int stepY){
        public double get(int index){return values[offset+index];}
        public boolean matches(DensityFunction.FunctionContext p,int index){
            return p.blockX()==x&&p.blockZ()==z&&p.blockY()==minY+index*stepY;
        }
    }
    public static Column predict(Object leaf,DensityFunction.NoiseHolder noise,double xzScale,double yScale,double[] output,DensityFunction.ContextProvider provider){
        if(!active())return null;
        var scope=CURRENT.get();
        if(scope==null||provider!=scope.provider||output.length!=scope.vertical||scope.context.blockX()!=scope.x)return null;
        int z=scope.context.blockZ(),delta=z-scope.firstZ;
        if(delta<0||delta%scope.stepXZ!=0||delta/scope.stepXZ>=scope.horizontal)return null;
        if(noise.noise()==null||!Double.isFinite(xzScale)||!Double.isFinite(yScale))return null;
        eligible.increment();
        double[] slice=scope.values.get(leaf);
        if(slice==null){
            if(scope.values.size()>=MAX_FIELDS){fallbacks.increment();return null;}
            slice=calculate(scope,noise.noise(),xzScale,yScale);
            if(slice==null){fallbacks.increment();return null;}
            scope.values.put(leaf,slice);
        }
        columns.increment();
        return new Column(slice,delta/scope.stepXZ*scope.vertical,scope.x,z,scope.minY,scope.stepY);
    }
    private static synchronized double[] calculate(Scope scope,NormalNoise noise,double xzScale,double yScale){
        if(!armed||unavailable||dispatches>=MAX_DISPATCHES)return null;
        try{
            if(device==null)device=OpenClNoiseBackend.open(true).orElseThrow();
            var state=STATES.get(noise);
            if(state==null){if(STATES.size()>=128)return null;state=MinecraftNoiseSnapshot.capture(noise);STATES.put(noise,state);}
            double[] coords=new double[scope.horizontal*scope.vertical*3];
            int at=0;
            for(int iz=0;iz<scope.horizontal;iz++)for(int iy=0;iy<scope.vertical;iy++){
                coords[at++]=scope.x*xzScale;
                coords[at++]=(scope.minY+iy*scope.stepY)*yScale;
                coords[at++]=(scope.firstZ+iz*scope.stepXZ)*xzScale;
            }
            var batch=CoordinateBatch.of(coords);
            var output=batch.expand(device.evaluate(state,batch.unique()));
            dispatches++;computed+=batch.uniqueCount();return output;
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){
            unavailable=true;MTFE.LOGGER.warn("MTFE_SLICE_BACKEND_FALLBACK",e);return null;
        }
    }
    public static void verify(Column candidate,double[] nativeValues){
        for(int i=0;i<nativeValues.length;i++){
            compared.increment();
            if(Double.doubleToRawLongBits(nativeValues[i])!=Double.doubleToRawLongBits(candidate.get(i)))mismatches.increment();
        }
    }
    public static void replacement(boolean positionOk){if(positionOk)replaced.increment();else positionErrors.increment();}
    public static synchronized String finish(){
        armed=false;
        if(device!=null){device.close();device=null;}STATES.clear();
        return "mode="+MODE+" eligible="+eligible.sum()+" columns="+columns.sum()+" compared="+compared.sum()+
            " mismatches="+mismatches.sum()+" replaced="+replaced.sum()+" positionErrors="+positionErrors.sum()+
            " fallbacks="+fallbacks.sum()+" dispatches="+dispatches+" computed="+computed+" unavailable="+unavailable;
    }
}
