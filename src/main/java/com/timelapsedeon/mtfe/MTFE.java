package com.timelapsedeon.mtfe;

import com.mojang.logging.LogUtils;
import com.timelapsedeon.mtfe.diagnostics.DensityAudit;
import com.timelapsedeon.mtfe.diagnostics.HeadlessProbe;
import com.timelapsedeon.mtfe.diagnostics.NoiseTiming;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import org.slf4j.Logger;

@Mod(MTFE.MOD_ID)
public final class MTFE {
    public static final String MOD_ID = "mtfe";
    public static final Logger LOGGER = LogUtils.getLogger();

    public MTFE() {
        NeoForge.EVENT_BUS.addListener(this::starting);
        NeoForge.EVENT_BUS.addListener(this::started);
        NeoForge.EVENT_BUS.addListener(this::stopped);
        NeoForge.EVENT_BUS.addListener(this::commands);
        LOGGER.info("MTFE diagnostics loaded; no terrain transformations. Noise timing enabled: {}", NoiseTiming.ENABLED);
    }

    private void starting(ServerAboutToStartEvent event) { NoiseTiming.reset(); com.timelapsedeon.mtfe.engine.SeededLive.newEpoch(); }

    private void started(ServerStartedEvent event) {
        if (Boolean.getBoolean("mtfe.audit")) DensityAudit.log(event.getServer().getResourceManager());
        if (Boolean.getBoolean("mtfe.headlessProbe")) HeadlessProbe.run(event.getServer());
    }

    private void stopped(ServerStoppedEvent event) {
        if (NoiseTiming.ENABLED) LOGGER.info("MTFE final noise timing: {}", NoiseTiming.report());
        NoiseTiming.reset();
        com.timelapsedeon.mtfe.engine.SeededLive.newEpoch();
    }

    private void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("mtfe")
            .requires(source -> source.hasPermission(2))
            .then(Commands.literal("report").executes(context -> {
                String result = NoiseTiming.ENABLED ? NoiseTiming.report() : "Noise timing disabled. Launch with -Dmtfe.timing=true.";
                context.getSource().sendSuccess(() -> Component.literal(result), false);
                return 1;
            }))
            .then(Commands.literal("reset").executes(context -> {
                NoiseTiming.reset();
                context.getSource().sendSuccess(() -> Component.literal("MTFE timing counters reset."), false);
                return 1;
            }))
            .then(Commands.literal("audit").executes(context -> {
                boolean ok = DensityAudit.log(context.getSource().getServer().getResourceManager());
                context.getSource().sendSuccess(() -> Component.literal(ok ? "MTFE density resource census written to server log." : "MTFE audit incomplete; check server log."), false);
                return ok ? 1 : 0;
            })));
    }
}
