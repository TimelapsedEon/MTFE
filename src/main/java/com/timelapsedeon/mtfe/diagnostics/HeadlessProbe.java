package com.timelapsedeon.mtfe.diagnostics;

import com.timelapsedeon.mtfe.MTFE;
import com.timelapsedeon.mtfe.optimization.NoiseMemoization;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.registries.Registries;
import jdk.jfr.Recording;
import java.nio.file.Path;
import java.time.Duration;

/** Opt-in CI smoke probe. Run only in disposable dedicated-server worlds. */
public final class HeadlessProbe {
    private HeadlessProbe() {}

    public static void run(MinecraftServer server) {
        if (!server.isDedicatedServer()) {
            MTFE.LOGGER.error("MTFE_HEADLESS_REFUSED not a dedicated server");
            return;
        }
        try {
            ServerLevel level = server.overworld();
            int registered = server.registryAccess().registryOrThrow(Registries.DENSITY_FUNCTION).size();
            MTFE.LOGGER.info("MTFE_HEADLESS_REGISTRY densityFunctions={}", registered);
            if (Boolean.getBoolean("mtfe.engineShadow")) com.timelapsedeon.mtfe.engine.RuntimeGraphProbe.run(level);
            // Generate fixed, distant coordinates, separated from spawn generation.
            // Sequential requests are a compatibility smoke test, not a throughput benchmark.
            NoiseStageFingerprint.start();
            StageTrace.start();
            level.getChunk(64, 64);
            try (Recording recording = new Recording()) {
                recording.enable("jdk.ExecutionSample").withPeriod(Duration.ofMillis(2)).withStackTrace();
                recording.setName("MTFE generation sample");
                boolean profile = !Boolean.getBoolean("mtfe.abTrial");
                if (profile) recording.start();
                NoiseTiming.reset();
                NoiseMemoization.reset();
                com.timelapsedeon.mtfe.engine.SeededLive.reset();
                com.timelapsedeon.mtfe.engine.SliceLive.arm(level);
                for(String line:com.timelapsedeon.mtfe.engine.TerrainFieldBroker.report())
                    MTFE.LOGGER.info("MTFE_BROKER_STARTUP {}",line);
                if(com.timelapsedeon.mtfe.engine.TerrainFieldBroker.active())com.timelapsedeon.mtfe.engine.TerrainFieldBroker.start();
                long cpuStart=ProcessHandle.current().info().totalCpuDuration().orElse(Duration.ZERO).toNanos();
                long start = System.nanoTime();
                int chunks = 0;
                for (int z = 65; z < 73; z++) {
                    for (int x = 65; x < 73; x++) {
                        level.getChunk(x, z);
                        chunks++;
                    }
                }
                long elapsed = System.nanoTime() - start;
                long cpuEnd=ProcessHandle.current().info().totalCpuDuration().orElse(Duration.ZERO).toNanos();
                MTFE.LOGGER.info("MTFE_PROCESS_CPU elapsedMs={}",cpuStart>0&&cpuEnd>=cpuStart?(cpuEnd-cpuStart)/1e6:-1.0);
                if (profile) {
                    recording.stop();
                    recording.dump(Path.of("mtfe-probe.jfr"));
                }
                MTFE.LOGGER.info("MTFE_HEADLESS_RESULT requestedChunks={} elapsedMs={} {}", chunks, elapsed / 1_000_000.0, NoiseTiming.report());
                MTFE.LOGGER.info("MTFE_HEADLESS_COORDS {}", NoiseTiming.coordinateReport());
                MTFE.LOGGER.info("MTFE_NOISE_CACHE enabled={} {}", NoiseMemoization.ENABLED, NoiseMemoization.report());
                if (NoiseStageFingerprint.ENABLED) MTFE.LOGGER.info("MTFE_NOISE_STAGE {}", NoiseStageFingerprint.report());
                MTFE.LOGGER.info("MTFE_CACHE_VERIFY enabled={} {}", NoiseMemoization.VERIFY, NoiseMemoization.verificationReport());
                MTFE.LOGGER.info("MTFE_SEEDED_LIVE {}",com.timelapsedeon.mtfe.engine.SeededLive.report());
                MTFE.LOGGER.info("MTFE_SLICE_LIVE {}",com.timelapsedeon.mtfe.engine.SliceLive.finish());
                MTFE.brokerReport();
                StageTrace.report(level);
                MTFE.LOGGER.info("MTFE_TERRAIN_HASH {}", TerrainFingerprint.hash(level, 65, 73));
            }
        } catch (Exception e) {
            MTFE.LOGGER.error("MTFE_HEADLESS_ERROR", e);
        } finally {
            com.timelapsedeon.mtfe.engine.SliceLive.finish();
            server.halt(false);
        }
    }
}
