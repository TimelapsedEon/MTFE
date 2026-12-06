package com.timelapsedeon.mtfe.mixin;
import com.timelapsedeon.mtfe.diagnostics.StageTrace;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(ChunkGenerator.class)
abstract class ChunkGeneratorTraceMixin {
    @Inject(method = "applyBiomeDecoration", at = @At("RETURN"), require = 0)
    private void mtfe$features(WorldGenLevel level, ChunkAccess chunk, StructureManager structures, CallbackInfo ci) {
        StageTrace.capture("features", chunk);
    }
}
