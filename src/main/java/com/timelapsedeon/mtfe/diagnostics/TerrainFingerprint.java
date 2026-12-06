package com.timelapsedeon.mtfe.diagnostics;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.Map;
import java.nio.charset.StandardCharsets;

/** Stable block registry names and sorted property names/values, plus quart-biome keys.
 * Does not rely on process-local numeric block-state IDs. Structures/entities/NBT excluded.
 */
public final class TerrainFingerprint {
    private TerrainFingerprint() {}
    public static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static void integer(MessageDigest d, int n) {
        d.update((byte)(n >>> 24)); d.update((byte)(n >>> 16));
        d.update((byte)(n >>> 8)); d.update((byte)n);
    }
    private static void field(MessageDigest d, byte[] bytes) {
        integer(d, bytes.length); d.update(bytes);
    }
    private static byte[] stateKey(BlockState state) {
        StringBuilder key = new StringBuilder(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
        state.getValues().entrySet().stream()
            .sorted(Comparator.comparing(e -> e.getKey().getName()))
            .forEach(e -> key.append('|').append(e.getKey().getName()).append('=').append(e.getValue()));
        return key.toString().getBytes(StandardCharsets.UTF_8);
    }
    public static String chunkHash(ChunkAccess chunk) {
        MessageDigest d = digest();
        Map<BlockState, byte[]> keys = new IdentityHashMap<>();
        integer(d, chunk.getPos().x); integer(d, chunk.getPos().z);
        integer(d, chunk.getMinBuildHeight()); integer(d, chunk.getHeight());
        for (LevelChunkSection section : chunk.getSections()) {
            for (int ly = 0; ly < 16; ly++)
                for (int lz = 0; lz < 16; lz++)
                    for (int lx = 0; lx < 16; lx++)
                        field(d, keys.computeIfAbsent(section.getBlockState(lx, ly, lz), TerrainFingerprint::stateKey));
            for (int by = 0; by < 4; by++)
                for (int bz = 0; bz < 4; bz++)
                    for (int bx = 0; bx < 4; bx++)
                        field(d, section.getNoiseBiome(bx, by, bz).unwrapKey().orElseThrow().location().toString().getBytes(StandardCharsets.UTF_8));
        }
        return HexFormat.of().formatHex(d.digest());
    }
    public static String hash(ServerLevel level, int start, int end) {
        MessageDigest d = digest();
        for (int z = start; z < end; z++)
            for (int x = start; x < end; x++)
                field(d, chunkHash(level.getChunk(x, z)).getBytes(StandardCharsets.US_ASCII));
        return HexFormat.of().formatHex(d.digest());
    }
}
