package com.timelapsedeon.mtfe.mixin;

import com.timelapsedeon.mtfe.diagnostics.NoiseTiming;
import com.timelapsedeon.mtfe.diagnostics.NoiseStageFingerprint;
import com.timelapsedeon.mtfe.optimization.NoiseMemoization;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(NoiseBasedChunkGenerator.class)
abstract class NoiseGeneratorMixin {
    @Unique private static final ThreadLocal<NoiseTiming.Sample> mtfe$sample = new ThreadLocal<>();
    @Inject(method = "doFill", at = @At("HEAD"))
    private void mtfe$begin(CallbackInfoReturnable<ChunkAccess> cir) {
        if (NoiseMemoization.ENABLED) NoiseMemoization.begin();
        if (NoiseTiming.ENABLED) mtfe$sample.set(NoiseTiming.begin());
    }
    @Inject(method = "doFill", at = @At("RETURN"))
    private void mtfe$finish(CallbackInfoReturnable<ChunkAccess> cir) {
        if (NoiseMemoization.ENABLED) NoiseMemoization.end();
        if (NoiseTiming.ENABLED) {
            NoiseTiming.Sample sample = mtfe$sample.get();
            mtfe$sample.remove();
            if (NoiseTiming.TRACK_COORDINATES) {
                NoiseTiming.finish(sample, this, cir.getReturnValue().getPos().toLong());
            } else {
                NoiseTiming.finish(sample);
            }
        }
        if (NoiseStageFingerprint.ENABLED) NoiseStageFingerprint.capture(cir.getReturnValue());
    }
}
