package com.timelapsedeon.mtfe.diagnostics;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunkSection;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Compare full requested chunk block states and quart-biomes, in deterministic order.
 * No generation-time hashing. Structures/entities and NBT are not included.
 */
public final class TerrainFingerprint {
    private TerrainFingerprint() {}
    private static void integer(MessageDigest d, int n) {
        d.update((byte)(n >>> 24)); d.update((byte)(n >>> 16));
        d.update((byte)(n >>> 8)); d.update((byte)n);
    }
    public static String hash(ServerLevel level, int start, int end) throws NoSuchAlgorithmException {
        MessageDigest d = MessageDigest.getInstance("SHA-256");
        for (int z = start; z < end; z++) {
            for (int x = start; x < end; x++) {
                integer(d, x); integer(d, z);
                var chunk = level.getChunk(x, z);
                integer(d, chunk.getMinBuildHeight());
                integer(d, chunk.getHeight());
                for (LevelChunkSection section : chunk.getSections()) {
                    for (int ly = 0; ly < 16; ly++)
                        for (int lz = 0; lz < 16; lz++)
                            for (int lx = 0; lx < 16; lx++)
                                integer(d, Block.getId(section.getBlockState(lx, ly, lz)));
                    for (int by = 0; by < 4; by++)
                        for (int bz = 0; bz < 4; bz++)
                            for (int bx = 0; bx < 4; bx++) {
                                String key = section.getNoiseBiome(bx, by, bz).unwrapKey().orElseThrow().location().toString();
                                byte[] bytes = key.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                                integer(d, bytes.length); d.update(bytes);
                            }
                }
            }
        }
        return HexFormat.of().formatHex(d.digest());
    }
}
