package com.timelapsedeon.modtemplate;

import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

/**
 * Minimal common entry point for the mod.
 *
 * <p>Keep client-only Minecraft classes out of this class so the mod can load
 * on a dedicated server.</p>
 */
@Mod(ModTemplate.MOD_ID)
public final class ModTemplate {
    public static final String MOD_ID = "mod_template";
    public static final Logger LOGGER = LogUtils.getLogger();

    public ModTemplate(IEventBus modEventBus, ModContainer modContainer) {
        LOGGER.info("Loading {}", MOD_ID);

        // Register deferred registers, lifecycle listeners, and configs here.
    }
}
