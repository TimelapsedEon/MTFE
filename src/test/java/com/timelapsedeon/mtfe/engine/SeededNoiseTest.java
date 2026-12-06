package com.timelapsedeon.mtfe.engine;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SeededNoiseTest {
    @Test void cacheAndUncachedAreBitIdentical() {
        byte[] permutation = new byte[256];
        for (int i=0; i<256; i++) permutation[i]=(byte)i;
        var octave = new SeededNoise.Octave(permutation, 127.25, 32.5, 99.75, 0.125, 1, 0.5);
        var state = new SeededNoise.State(List.of(octave),List.of(octave),1.0181268882175227,0.8);
        Arrays.fill(permutation,(byte)0);
        var plain = new SeededNoise.Session(state,0);
        var cached = new SeededNoise.Session(state,64);
        for (int x=-16; x<16; x+=4) for (int z=-16; z<16; z+=4) for (int y=-64; y<=320; y+=8)
            assertEquals(Double.doubleToRawLongBits(plain.sample(x,y,z)),Double.doubleToRawLongBits(cached.sample(x,y,z)));
        assertTrue(cached.counters().hits()>0);
        assertTrue(cached.counters().preparations()<plain.counters().preparations());
        assertEquals(0,plain.counters().hits());
        assertEquals(1,octave.permutation()[1]);
    }
    @Test void boundedAndFinite() {
        var state=new SeededNoise.State(List.of(),List.of(),1.0,1.0);
        assertThrows(IllegalArgumentException.class,()->new SeededNoise.Session(state,3));
        assertThrows(IllegalArgumentException.class,()->new SeededNoise.Session(state,8192));
        assertThrows(IllegalArgumentException.class,()->new SeededNoise.Session(state,64).sample(Double.NaN,0,0));
    }
}
