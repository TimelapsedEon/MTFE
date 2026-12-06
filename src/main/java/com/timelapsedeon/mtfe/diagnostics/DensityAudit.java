package com.timelapsedeon.mtfe.diagnostics;

import com.google.gson.JsonParser;
import com.timelapsedeon.mtfe.MTFE;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import java.io.Reader;
import java.util.Comparator;
import java.util.Map;
import java.util.TreeMap;

/** Reads effective resource files, not the compiled or seeded runtime graph. */
public final class DensityAudit {
    private DensityAudit() {}
    public static boolean log(ResourceManager manager) {
        try {
            DefinitionCensus census = new DefinitionCensus();
            Map<String, Integer> sources = new TreeMap<>();
            int failed = 0;
            Map<ResourceLocation, Resource> files = manager.listResources("worldgen/density_function",
                id -> id.getPath().endsWith(".json") && (id.getNamespace().equals("tectonic")
                    || (id.getNamespace().equals("minecraft") && id.getPath().startsWith("worldgen/density_function/overworld/"))));
            for (var entry : files.entrySet()) {
                try (Reader reader = entry.getValue().openAsReader()) {
                    census.accept(JsonParser.parseReader(reader));
                    sources.merge(entry.getValue().sourcePackId(), 1, Integer::sum);
                } catch (Exception e) {
                    failed++;
                    MTFE.LOGGER.warn("MTFE audit could not read {}", entry.getKey(), e);
                }
            }
            MTFE.LOGGER.info("MTFE density resource census: definitions={}, JSON objects={}, failed={}, packs={}, cache markers={}",
                census.definitions(), census.objects(), failed, sources, census.markers());
            census.references().entrySet().stream().filter(entry -> entry.getValue() > 1)
                .sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()).thenComparing(Map.Entry.comparingByKey()))
                .limit(30).forEach(entry -> MTFE.LOGGER.info("MTFE repeated textual reference: {} x{}", entry.getKey(), entry.getValue()));
            MTFE.LOGGER.info("MTFE census complete. Counts are syntactic, not runtime evaluations or cache misses.");
            return failed == 0 && census.definitions() > 0;
        } catch (RuntimeException e) {
            MTFE.LOGGER.warn("MTFE resource audit failed; generation unchanged", e);
            return false;
        }
    }
}
