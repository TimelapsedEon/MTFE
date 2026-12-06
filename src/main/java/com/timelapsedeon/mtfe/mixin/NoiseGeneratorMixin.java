package com.timelapsedeon.mtfe.mixin;

import com.timelapsedeon.mtfe.diagnostics.NoiseTiming;
import com.timelapsedeon.mtfe.engine.SeededLive;
import com.timelapsedeon.mtfe.engine.TerrainFieldBroker;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.levelgen.Heightmap;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.levelgen.blending.Blender;
import com.timelapsedeon.mtfe.diagnostics.StageTrace;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.GenerationStep;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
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
    @WrapMethod(method="doFill")
    private ChunkAccess mtfe$seededScope(Blender blender,StructureManager structures,RandomState random,ChunkAccess chunk,int minCellY,int cellCountY,Operation<ChunkAccess> original) {
        if(TerrainFieldBroker.active()){
            try(var scope=TerrainFieldBroker.enter(TerrainFieldBroker.Consumer.CHUNK)){
                return original.call(blender,structures,random,chunk,minCellY,cellCountY);
            }
        }
        if(SeededLive.MODE==SeededLive.Mode.OFF) return original.call(blender,structures,random,chunk,minCellY,cellCountY);
        try(var scope=SeededLive.enter()) { return original.call(blender,structures,random,chunk,minCellY,cellCountY); }
    }
    @WrapMethod(method="getBaseHeight")
    private int mtfe$heightScope(int x,int z,Heightmap.Types type,LevelHeightAccessor height,RandomState random,Operation<Integer> original){
        if(!TerrainFieldBroker.active())return original.call(x,z,type,height,random);
        try(var scope=TerrainFieldBroker.enter(TerrainFieldBroker.Consumer.BASE_HEIGHT)){return original.call(x,z,type,height,random);}
    }
    @WrapMethod(method="getBaseColumn")
    private NoiseColumn mtfe$columnScope(int x,int z,LevelHeightAccessor height,RandomState random,Operation<NoiseColumn> original){
        if(!TerrainFieldBroker.active())return original.call(x,z,height,random);
        try(var scope=TerrainFieldBroker.enter(TerrainFieldBroker.Consumer.BASE_HEIGHT)){return original.call(x,z,height,random);}
    }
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
        if (NoiseStageFingerprint.ENABLED) {
            NoiseStageFingerprint.capture(cir.getReturnValue());
            StageTrace.capture("noise", cir.getReturnValue());
        }
    }
    // Diagnostic stage boundary independent of doFill. Other accelerators may replace it entirely.
    @Inject(method = "buildSurface(Lnet/minecraft/server/level/WorldGenRegion;Lnet/minecraft/world/level/StructureManager;Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/chunk/ChunkAccess;)V", at = @At("HEAD"), require = 0)
    private void mtfe$preSurface(WorldGenRegion region, StructureManager structures, RandomState random, ChunkAccess chunk, CallbackInfo ci) {
        StageTrace.capture("pre_surface", chunk);
    }
    @Inject(method = "buildSurface(Lnet/minecraft/server/level/WorldGenRegion;Lnet/minecraft/world/level/StructureManager;Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/chunk/ChunkAccess;)V", at = @At("RETURN"), require = 0)
    private void mtfe$surface(WorldGenRegion region, StructureManager structures, RandomState random, ChunkAccess chunk, CallbackInfo ci) {
        StageTrace.capture("surface", chunk);
    }
    @Inject(method = "applyCarvers", at = @At("RETURN"), require = 0)
    private void mtfe$carvers(WorldGenRegion region, long seed, RandomState random, BiomeManager biomes, StructureManager structures, ChunkAccess chunk, GenerationStep.Carving step, CallbackInfo ci) {
        if (NoiseStageFingerprint.ENABLED) StageTrace.capture("carvers_" + step.name(), chunk);
    }
}
