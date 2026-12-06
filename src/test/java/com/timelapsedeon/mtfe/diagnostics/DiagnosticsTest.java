package com.timelapsedeon.mtfe.diagnostics;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import java.util.stream.IntStream;
import static org.junit.jupiter.api.Assertions.*;

class DiagnosticsTest {
    @Test void countsRepeatedReferencesAndCacheMarkers() {
        DefinitionCensus census = new DefinitionCensus();
        census.accept(JsonParser.parseString("""
            {"type":"minecraft:cache_once","argument":{"type":"minecraft:add","argument1":"tectonic:foo","argument2":"tectonic:foo"}}
            """));
        census.accept(JsonParser.parseString("""
            {"type":"minecraft:noise","noise":"tectonic:foo","key":"tectonic:foo"}
            """));
        assertEquals(2, census.definitions());
        assertEquals(3, census.objects());
        assertEquals(2, census.references().get("tectonic:foo").intValue());
        assertEquals(1, census.markers().get("minecraft:cache_once").intValue());
    }
    @Test void concurrentCountersKeepAllCompletedSamples() {
        NoiseTiming.Counters counters = new NoiseTiming.Counters();
        IntStream.rangeClosed(1, 1000).parallel().forEach(counters::record);
        assertEquals(1000, counters.count());
        assertEquals(500500, counters.totalNanos());
        assertEquals(1000, counters.maxNanos());
    }
    @Test void coordinateCountsSeparateGeneratorIdentityAndDetectRepeats() {
        NoiseTiming.Counters counters = new NoiseTiming.Counters();
        Object first = new String("same");
        Object second = new String("same");
        counters.recordChunk(first, 100L);
        counters.recordChunk(first, 100L);
        counters.recordChunk(second, 100L);
        counters.recordChunk(first, 101L);
        assertEquals("unique=3 repeat=1 maxPerCoordinate=2 overflow=0", counters.coordinateSummary());
    }
    @Test void resetDoesNotCountOldInFlightSamples() {
        NoiseTiming.reset();
        NoiseTiming.Sample old = NoiseTiming.begin();
        NoiseTiming.reset();
        NoiseTiming.finish(old);
        assertTrue(NoiseTiming.report().startsWith("Completed noise fills=0,"));
    }
}
