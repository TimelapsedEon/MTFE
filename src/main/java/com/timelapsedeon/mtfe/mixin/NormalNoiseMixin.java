package com.timelapsedeon.mtfe.mixin;

import com.timelapsedeon.mtfe.optimization.ExactNoiseCache;
import com.timelapsedeon.mtfe.engine.SeededLive;
import com.timelapsedeon.mtfe.engine.TerrainFieldBroker;
import com.timelapsedeon.mtfe.engine.SliceLive;
import com.timelapsedeon.mtfe.engine.SeededNoise;
import com.timelapsedeon.mtfe.engine.MinecraftNoiseSnapshot;
import org.spongepowered.asm.mixin.Unique;
import com.timelapsedeon.mtfe.optimization.NoiseMemoization;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Cache only complete NormalNoise results; no approximate coordinates or arithmetic changes. */
@Mixin(NormalNoise.class)
abstract class NormalNoiseMixin {
    @Unique private volatile SeededNoise.State mtfe$seededState;
    @Unique private volatile boolean mtfe$seededUnavailable;
    @Unique private SeededNoise.State mtfe$state() {
        var state=mtfe$seededState;
        if(state!=null || mtfe$seededUnavailable) return state;
        synchronized(this) {
            if(mtfe$seededState==null && !mtfe$seededUnavailable) {
                try { mtfe$seededState=MinecraftNoiseSnapshot.capture((NormalNoise)(Object)this); }
                catch(ReflectiveOperationException | RuntimeException unsupported) { mtfe$seededUnavailable=true; }
            }
            return mtfe$seededState;
        }
    }
    @Inject(method = "getValue(DDD)D", at = @At("HEAD"), cancellable = true)
    private void mtfe$lookup(double x, double y, double z, CallbackInfoReturnable<Double> cir) {
        if(TerrainFieldBroker.active() && ((Object)this).getClass()==NormalNoise.class){
            Double value=TerrainFieldBroker.lookup(this,x,y,z);
            if(value!=null){cir.setReturnValue(value);return;}
        }
        if(SliceLive.MODE==SliceLive.Mode.REPLACE && SliceLive.active()) {
            Double candidate=SliceLive.replace((NormalNoise)(Object)this,x,y,z);
            if(candidate!=null){cir.setReturnValue(candidate);return;}
        }
        if(SeededLive.MODE==SeededLive.Mode.REPLACE && SeededLive.active()) {
            Double candidate=SeededLive.replace(mtfe$state(),x,y,z);
            if(candidate!=null) { cir.setReturnValue(candidate); return; }
        }
        if (!NoiseMemoization.ENABLED) return;
        ExactNoiseCache cache = NoiseMemoization.current();
        if (cache == null) return;
        int slot = cache.slot(this, x, y, z);
        if (cache.find(slot, this, x, y, z) && !NoiseMemoization.VERIFY) cir.setReturnValue(cache.value(slot));
    }

    @Inject(method = "getValue(DDD)D", at = @At("RETURN"))
    private void mtfe$store(double x, double y, double z, CallbackInfoReturnable<Double> cir) {
        if(TerrainFieldBroker.active() && ((Object)this).getClass()==NormalNoise.class)
            TerrainFieldBroker.observe(this,x,y,z,cir.getReturnValueD());
        if(SliceLive.MODE==SliceLive.Mode.SHADOW && SliceLive.active()) SliceLive.verify((NormalNoise)(Object)this,x,y,z,cir.getReturnValueD());
        if(SeededLive.MODE==SeededLive.Mode.SHADOW && SeededLive.active()) SeededLive.verify(mtfe$state(),x,y,z,cir.getReturnValueD());
        if (!NoiseMemoization.ENABLED) return;
        ExactNoiseCache cache = NoiseMemoization.current();
        if (cache != null) {
            int slot = cache.slot(this, x, y, z);
            if (NoiseMemoization.VERIFY) cache.verify(slot, this, x, y, z, cir.getReturnValueD());
            cache.put(slot, this, x, y, z, cir.getReturnValueD());
        }
    }
}
