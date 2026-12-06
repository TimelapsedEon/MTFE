package com.timelapsedeon.mtfe.diagnostics;

import net.minecraft.world.level.chunk.ChunkAccess;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Verification-only hash of the fixed region immediately after the noise fill. */
public final class NoiseStageFingerprint {
    public static final boolean ENABLED = Boolean.getBoolean("mtfe.validateStage") && Boolean.getBoolean("mtfe.headlessProbe");
    private static final ConcurrentHashMap<Long, String> HASHES = new ConcurrentHashMap<>();
    private static final AtomicInteger DUPLICATES = new AtomicInteger();
    private static volatile boolean active;
    private NoiseStageFingerprint() {}
    public static void start() { HASHES.clear(); DUPLICATES.set(0); active = ENABLED; }
    public static void capture(ChunkAccess chunk) {
        if (!active) return;
        var pos = chunk.getPos();
        if (pos.x < 65 || pos.x >= 73 || pos.z < 65 || pos.z >= 73) return;
        String hash = TerrainFingerprint.chunkHash(chunk);
        if (HASHES.putIfAbsent(pos.toLong(), hash) != null) DUPLICATES.incrementAndGet();
    }
    public static String report() {
        active = false;
        var digest = TerrainFingerprint.digest();
        HASHES.entrySet().stream().sorted(java.util.Map.Entry.comparingByKey()).forEach(e -> {
            digest.update(e.getValue().getBytes(StandardCharsets.US_ASCII));
        });
        return "chunks=" + HASHES.size() + " duplicates=" + DUPLICATES.get() + " sha256=" + HexFormat.of().formatHex(digest.digest());
    }
}
