package com.timelapsedeon.mtfe.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.timelapsedeon.mtfe.engine.SliceLive;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.*;

@Mixin(NoiseChunk.class)
abstract class NoiseChunkSliceMixin {
    @Shadow @Final private int firstCellZ;
    @Shadow @Final int cellCountXZ;
    @Shadow @Final int cellCountY;
    @Shadow @Final int cellNoiseMinY;
    @Shadow @Final int cellWidth;
    @Shadow @Final int cellHeight;
    @Shadow @Final private DensityFunction.ContextProvider sliceFillingContextProvider;

    @WrapMethod(method="fillSlice")
    private void mtfe$slice(boolean start,int cellX,Operation<Void> original){
        if(!SliceLive.active()){original.call(start,cellX);return;}
        try(var scope=SliceLive.enter((NoiseChunk)(Object)this,sliceFillingContextProvider,
                cellX*cellWidth,firstCellZ*cellWidth,cellNoiseMinY*cellHeight,
                cellCountXZ+1,cellCountY+1,cellWidth,cellHeight)){
            original.call(start,cellX);
        }
    }
}
