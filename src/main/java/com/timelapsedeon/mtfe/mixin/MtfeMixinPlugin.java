package com.timelapsedeon.mtfe.mixin;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import java.util.*;
/** Do not even apply the experimental native slice hook to ordinary installations. */
public final class MtfeMixinPlugin implements IMixinConfigPlugin {
    @Override public void onLoad(String name){}
    @Override public String getRefMapperConfig(){return null;}
    @Override public boolean shouldApplyMixin(String target,String mixin){
        if(!mixin.endsWith(".NoiseChunkSliceMixin"))return true;
        return Boolean.getBoolean("mtfe.headlessProbe")&&!System.getProperty("mtfe.sliceLive","off").equals("off");
    }
    @Override public void acceptTargets(Set<String> mine,Set<String> others){}
    @Override public List<String> getMixins(){return null;}
    @Override public void preApply(String target,ClassNode node,String mixin,IMixinInfo info){}
    @Override public void postApply(String target,ClassNode node,String mixin,IMixinInfo info){}
}
