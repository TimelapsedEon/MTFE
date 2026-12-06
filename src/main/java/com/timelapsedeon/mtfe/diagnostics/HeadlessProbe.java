package com.timelapsedeon.mtfe.diagnostics;

import com.timelapsedeon.mtfe.MTFE;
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
            // Generate fixed, distant coordinates, separated from spawn generation.
            // Sequential requests are a compatibility smoke test, not a throughput benchmark.
            level.getChunk(64, 64);
            try (Recording recording = new Recording()) {
                recording.enable("jdk.ExecutionSample").withPeriod(Duration.ofMillis(2)).withStackTrace();
                recording.setName("MTFE generation sample");
                recording.start();
                NoiseTiming.reset();
                long start = System.nanoTime();
                int chunks = 0;
                for (int z = 65; z < 73; z++) {
                    for (int x = 65; x < 73; x++) {
                        level.getChunk(x, z);
                        chunks++;
                    }
                }
                long elapsed = System.nanoTime() - start;
                recording.stop();
                recording.dump(Path.of("mtfe-probe.jfr"));
                MTFE.LOGGER.info("MTFE_HEADLESS_RESULT requestedChunks={} elapsedMs={} {}", chunks, elapsed / 1_000_000.0, NoiseTiming.report());
                MTFE.LOGGER.info("MTFE_HEADLESS_COORDS {}", NoiseTiming.coordinateReport());
            }
        } catch (Exception e) {
            MTFE.LOGGER.error("MTFE_HEADLESS_ERROR", e);
        } finally {
            server.halt(false);
        }
    }
}
