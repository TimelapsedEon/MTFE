package com.timelapsedeon.mtfe.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.timelapsedeon.mtfe.engine.SliceLive;
import net.minecraft.world.level.levelgen.DensityFunction;
import org.spongepowered.asm.mixin.*;

@Mixin(targets="net.minecraft.world.level.levelgen.DensityFunctions$Noise")
abstract class PureNoiseSliceMixin {
    @Shadow @Final private DensityFunction.NoiseHolder noise;
    @Shadow @Final private double xzScale;
    @Shadow @Final private double yScale;
    @WrapMethod(method="fillArray")
    private void mtfe$fill(double[] output,DensityFunction.ContextProvider provider,Operation<Void> original){
        if(!SliceLive.active()){original.call(output,provider);return;}
        var candidate=SliceLive.predict(this,noise,xzScale,yScale,output,provider);
        if(candidate==null){original.call(output,provider);return;}
        if(SliceLive.MODE==SliceLive.Mode.SHADOW){
            original.call(output,provider);SliceLive.verify(candidate,output);return;
        }
        // The verified native slice provider increments its interpolation counter in
        // forIndex, just as fillAllDirectly does. Preserve one update per sample.
        for(int i=0;i<output.length;i++){
            var context=provider.forIndex(i);
            boolean matches=candidate.matches(context,i);
            output[i]=matches?candidate.get(i):((DensityFunction)(Object)this).compute(context);
            SliceLive.replacement(matches);
        }
    }
}
