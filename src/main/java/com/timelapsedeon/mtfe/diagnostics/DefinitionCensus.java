package com.timelapsedeon.mtfe.diagnostics;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Syntactic census only; textual references are not runtime evaluation counts. */
public final class DefinitionCensus {
    private static final Set<String> CACHE_TYPES = Set.of("minecraft:cache_once", "minecraft:cache_2d", "minecraft:flat_cache", "minecraft:cache_all_in_cell", "minecraft:interpolated");
    private static final Set<String> NON_REFERENCES = Set.of("type", "noise", "key");
    private final Map<String, Integer> references = new HashMap<>();
    private final Map<String, Integer> markers = new TreeMap<>();
    private int definitions, objects;
    public void accept(JsonElement root) { definitions++; visit(root, ""); }
    private void visit(JsonElement element, String key) {
        if (element.isJsonObject()) {
            objects++;
            JsonObject object = element.getAsJsonObject();
            JsonElement type = object.get("type");
            if (type != null && type.isJsonPrimitive() && type.getAsJsonPrimitive().isString()) {
                String id = type.getAsString();
                if (CACHE_TYPES.contains(id)) markers.merge(id, 1, Integer::sum);
            }
            object.entrySet().forEach(entry -> visit(entry.getValue(), entry.getKey()));
        } else if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) visit(child, key);
        } else if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString() && !NON_REFERENCES.contains(key)) {
            String value = element.getAsString();
            if (value.startsWith("tectonic:")) references.merge(value, 1, Integer::sum);
        }
    }
    public int definitions() { return definitions; }
    public int objects() { return objects; }
    public Map<String, Integer> references() { return Map.copyOf(references); }
    public Map<String, Integer> markers() { return Map.copyOf(markers); }
}
