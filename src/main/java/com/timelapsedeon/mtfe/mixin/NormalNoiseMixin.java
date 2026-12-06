package com.timelapsedeon.mtfe.mixin;

import com.timelapsedeon.mtfe.optimization.ExactNoiseCache;
import com.timelapsedeon.mtfe.optimization.NoiseMemoization;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Cache only complete NormalNoise results; no approximate coordinates or arithmetic changes. */
@Mixin(NormalNoise.class)
abstract class NormalNoiseMixin {
    @Inject(method = "getValue(DDD)D", at = @At("HEAD"), cancellable = true)
    private void mtfe$lookup(double x, double y, double z, CallbackInfoReturnable<Double> cir) {
        if (!NoiseMemoization.ENABLED) return;
        ExactNoiseCache cache = NoiseMemoization.current();
        if (cache == null) return;
        int slot = cache.slot(this, x, y, z);
        if (cache.find(slot, this, x, y, z) && !NoiseMemoization.VERIFY) cir.setReturnValue(cache.value(slot));
    }

    @Inject(method = "getValue(DDD)D", at = @At("RETURN"))
    private void mtfe$store(double x, double y, double z, CallbackInfoReturnable<Double> cir) {
        if (!NoiseMemoization.ENABLED) return;
        ExactNoiseCache cache = NoiseMemoization.current();
        if (cache != null) {
            int slot = cache.slot(this, x, y, z);
            if (NoiseMemoization.VERIFY) cache.verify(slot, this, x, y, z, cir.getReturnValueD());
            cache.put(slot, this, x, y, z, cir.getReturnValueD());
        }
    }
}
