package com.timelapsedeon.mtfe.diagnostics;

import com.timelapsedeon.mtfe.MTFE;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Diagnostic-only stage-local snapshots. Feature writes into neighbors may occur after a snapshot. */
public final class StageTrace {
    private static volatile boolean active;
    private record Key(String stage, int x, int z) {}
    private static final ConcurrentHashMap<Key, String> HASHES = new ConcurrentHashMap<>();
    private static final AtomicInteger DUPLICATES = new AtomicInteger();
    private StageTrace() {}
    public static void start() {
        HASHES.clear(); DUPLICATES.set(0); active = NoiseStageFingerprint.ENABLED;
    }
    public static void capture(String stage, ChunkAccess chunk) {
        if (!active) return;
        var p = chunk.getPos();
        if (p.x < 65 || p.x >= 73 || p.z < 65 || p.z >= 73) return;
        if (HASHES.putIfAbsent(new Key(stage, p.x, p.z), TerrainFingerprint.chunkHash(chunk)) != null)
            DUPLICATES.incrementAndGet();
    }
    public static void report(ServerLevel level) {
        if (!active) return;
        for (int z = 65; z < 73; z++) for (int x = 65; x < 73; x++) capture("final", level.getChunk(x,z));
        active = false;
        HASHES.entrySet().stream().sorted(Comparator.comparing((Map.Entry<Key,String> e) -> e.getKey().stage())
                .thenComparingInt(e -> e.getKey().z()).thenComparingInt(e -> e.getKey().x()))
                .forEach(e -> MTFE.LOGGER.info("MTFE_TRACE stage={} x={} z={} sha256={}", e.getKey().stage(), e.getKey().x(), e.getKey().z(), e.getValue()));
        MTFE.LOGGER.info("MTFE_TRACE_RESULT snapshots={} duplicates={}", HASHES.size(), DUPLICATES.get());
        HASHES.clear();
    }
}
