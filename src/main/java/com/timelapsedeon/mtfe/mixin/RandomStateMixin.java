package com.timelapsedeon.mtfe.mixin;

import com.timelapsedeon.mtfe.engine.SeededRouterAccess;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Snapshot the seeded router before lower-priority density compiler hooks; never replace it. */
@Mixin(value = RandomState.class, priority = 1200)
abstract class RandomStateMixin implements SeededRouterAccess {
    @Unique private NoiseRouter mtfe$originalRouter;
    @Inject(method = "<init>", at = @At("RETURN"))
    private void mtfe$capture(CallbackInfo ci) {
        if (Boolean.getBoolean("mtfe.engineShadow")) mtfe$originalRouter = ((RandomState)(Object)this).router();
    }
    @Override public NoiseRouter mtfe$seededRouter() { return mtfe$originalRouter; }
}
