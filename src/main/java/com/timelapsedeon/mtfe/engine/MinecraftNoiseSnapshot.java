package com.timelapsedeon.mtfe.engine;

import it.unimi.dsi.fastutil.doubles.DoubleList;
import net.minecraft.world.level.levelgen.synth.ImprovedNoise;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;
import java.util.*;

/** Version-specific read-only bridge. No mutation or dependency on other noise mods. */
public final class MinecraftNoiseSnapshot {
    private MinecraftNoiseSnapshot() {}
    private static Object read(Class<?> type, Object owner, String name) throws ReflectiveOperationException {
        var field = type.getDeclaredField(name);
        if (!field.trySetAccessible()) throw new IllegalAccessException(type.getName() + "." + name);
        return field.get(owner);
    }
    private static double number(Class<?> type, Object owner, String name) throws ReflectiveOperationException {
        return ((Number)read(type, owner, name)).doubleValue();
    }
    public static SeededNoise.State capture(NormalNoise noise) throws ReflectiveOperationException {
        if (noise.getClass() != NormalNoise.class) throw new IllegalArgumentException("Unknown noise subclass");
        var first = (PerlinNoise)read(NormalNoise.class, noise, "first");
        var second = (PerlinNoise)read(NormalNoise.class, noise, "second");
        return new SeededNoise.State(stack(first), stack(second),
                number(NormalNoise.class, null, "INPUT_FACTOR"), number(NormalNoise.class, noise, "valueFactor"));
    }
    private static List<SeededNoise.Octave> stack(PerlinNoise noise) throws ReflectiveOperationException {
        if (noise.getClass() != PerlinNoise.class) throw new IllegalArgumentException("Unknown octave stack");
        var levels = (ImprovedNoise[])read(PerlinNoise.class, noise, "noiseLevels");
        var amplitudes = (DoubleList)read(PerlinNoise.class, noise, "amplitudes");
        double frequency = number(PerlinNoise.class, noise, "lowestFreqInputFactor");
        double weight = number(PerlinNoise.class, noise, "lowestFreqValueFactor");
        if (levels.length != amplitudes.size()) throw new IllegalStateException("Noise stack shape");
        List<SeededNoise.Octave> out = new ArrayList<>();
        for (int i = 0; i < levels.length; i++) {
            ImprovedNoise level = levels[i];
            if (level != null) {
                byte[] permutation = (byte[])read(ImprovedNoise.class, level, "p");
                out.add(new SeededNoise.Octave(permutation, level.xo, level.yo, level.zo, frequency, amplitudes.getDouble(i), weight));
            }
            frequency *= 2.0;
            weight /= 2.0;
        }
        return out;
    }
}
