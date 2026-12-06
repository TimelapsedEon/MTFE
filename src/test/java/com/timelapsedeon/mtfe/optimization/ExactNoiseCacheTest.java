package com.timelapsedeon.mtfe.optimization;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ExactNoiseCacheTest {
    @Test void collisionAndOwnerIdentityNeverReturnWrongValue() {
        var cache = new ExactNoiseCache(1);
        var a = new String("same"); var b = new String("same");
        cache.put(cache.slot(a, 1, 2, 3), a, 1, 2, 3, 0.75);
        assertTrue(cache.find(0, a, 1, 2, 3));
        assertEquals(0.75, cache.value(0));
        assertFalse(cache.find(0, b, 1, 2, 3));
        assertFalse(cache.find(0, a, 1, 2, 4));
        cache.put(0, b, 1, 2, 3, -1);
        assertFalse(cache.find(0, a, 1, 2, 3));
        assertTrue(cache.find(0, b, 1, 2, 3));
        assertEquals(2, cache.hits());
        assertEquals(3, cache.misses());
        cache.clear();
        assertFalse(cache.find(0, b, 1, 2, 3));
        assertEquals(0, cache.hits());
        assertEquals(1, cache.misses());
    }
    @Test void exactCoordinatesPreserveSignedZeroAndNaNPayload() {
        var cache = new ExactNoiseCache(1);
        var owner = new Object();
        cache.put(0, owner, -0.0, 0, 0, 42);
        assertFalse(cache.find(0, owner, 0.0, 0, 0));
        double a = Double.longBitsToDouble(0x7ff8000000000001L);
        double b = Double.longBitsToDouble(0x7ff8000000000002L);
        cache.put(0, owner, a, 0, 0, 12);
        assertFalse(cache.find(0, owner, b, 0, 0));
        assertTrue(cache.find(0, owner, a, 0, 0));
    }
}
