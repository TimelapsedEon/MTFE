package com.timelapsedeon.mtfe;

import com.mojang.logging.LogUtils;
import com.timelapsedeon.mtfe.diagnostics.DensityAudit;
import com.timelapsedeon.mtfe.diagnostics.HeadlessProbe;
import com.timelapsedeon.mtfe.diagnostics.NoiseTiming;
import com.timelapsedeon.mtfe.engine.TerrainFieldBroker;
import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.world.level.Level;
import net.neoforged.fml.ModList;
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
        LOGGER.info("MTFE engine preview; seeded mode={}, noise timing enabled={}",com.timelapsedeon.mtfe.engine.SeededLive.MODE,NoiseTiming.ENABLED);
    }

    private void starting(ServerAboutToStartEvent event) {
        NoiseTiming.reset();com.timelapsedeon.mtfe.engine.SeededLive.newEpoch();
        TerrainFieldBroker.configure(ModList.get().isLoaded("streamsreflowing"),ModList.get().isLoaded("voxyseedgen")
            ||MTFE.class.getClassLoader().getResource("mobius/voxyseedgen/terrain/SeedTerrain.class")!=null,ModList.get().isLoaded("c2me"));
        TerrainFieldBroker.start();
        LOGGER.info("MTFE live broker mode={}",TerrainFieldBroker.mode());
    }

    private void started(ServerStartedEvent event) {
        if (Boolean.getBoolean("mtfe.audit")) DensityAudit.log(event.getServer().getResourceManager());
        if (Boolean.getBoolean("mtfe.headlessProbe")) HeadlessProbe.run(event.getServer());
    }

    private void stopped(ServerStoppedEvent event) {
        if (NoiseTiming.ENABLED) LOGGER.info("MTFE final noise timing: {}", NoiseTiming.report());
        brokerReport();TerrainFieldBroker.stop();
        NoiseTiming.reset();
        com.timelapsedeon.mtfe.engine.SeededLive.newEpoch();
    }

    /** Explicit operator diagnostic. Never loads Roxy or Voxy classes, writes chunks or enables replacement. */
    private int engineCheck(CommandSourceStack source,boolean gpu) {
        if(!source.getLevel().dimension().equals(Level.OVERWORLD)) {
            source.sendFailure(Component.literal("Run this diagnostic in a disposable Overworld test world."));
            return 0;
        }
        source.sendSuccess(()->Component.literal("MTFE engine conformance started. This synchronous diagnostic may temporarily stall the test world; see latest.log."),false);
        for(String id:new String[]{"tectonic","lithostitched","c2me","roxy","voxy","voxyseedgen","streamsreflowing","zfastnoise"}) {
            String version=ModList.get().getModContainerById(id).map(c->c.getModInfo().getVersion().toString()).orElse("not listed by NeoForge");
            LOGGER.info("MTFE_COMPAT_MOD {}={}",id,version);
        }
        // Roxy may load Voxy as a translated Fabric mod rather than a NeoForge container.
        boolean resource=MTFE.class.getClassLoader().getResource("me/cortex/voxy/common/world/WorldEngine.class")!=null;
        LOGGER.info("MTFE_COMPAT_VOXY_RESOURCE visible={} (presence hint only)",resource);
        try {
            com.timelapsedeon.mtfe.engine.RuntimeGraphProbe.run(source.getLevel(),gpu,false);
            source.sendSuccess(()->Component.literal("MTFE engine conformance passed. Results in latest.log; no terrain replacement enabled."),false);
            return 1;
        } catch(RuntimeException | LinkageError e) {
            LOGGER.error("MTFE_CLIENT_DIAGNOSTIC_FAILED",e);
            source.sendFailure(Component.literal("MTFE conformance failed; see latest.log. Native world generation remains active."));
            return 0;
        }
    }

    public static void brokerReport(){for(String line:TerrainFieldBroker.report())LOGGER.info("MTFE_BROKER {}",line);}
    private int brokerMode(CommandSourceStack source,TerrainFieldBroker.Mode mode){
        try{
            brokerReport();TerrainFieldBroker.setMode(mode);
            source.sendSuccess(()->Component.literal("MTFE native field broker: "+mode+" (experimental; GPU generation disabled)"),false);
            return 1;
        }catch(IllegalStateException conflict){source.sendFailure(Component.literal(conflict.getMessage()));return 0;}
    }
    private void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("mtfe")
            .requires(source -> source.hasPermission(2))
            .then(Commands.literal("enginecheck")
                .then(Commands.literal("cpu").executes(c->engineCheck(c.getSource(),false)))
                .then(Commands.literal("gpu").executes(c->engineCheck(c.getSource(),true))))
            .then(Commands.literal("accelerate")
                .then(Commands.literal("on").executes(c->brokerMode(c.getSource(),TerrainFieldBroker.Mode.ON)))
                .then(Commands.literal("off").executes(c->brokerMode(c.getSource(),TerrainFieldBroker.Mode.OFF)))
                .then(Commands.literal("shadow").executes(c->brokerMode(c.getSource(),TerrainFieldBroker.Mode.SHADOW)))
                .then(Commands.literal("report").executes(c->{
                    brokerReport();
                    c.getSource().sendSuccess(()->Component.literal(String.join(" | ",TerrainFieldBroker.report())),false);return 1;})))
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
