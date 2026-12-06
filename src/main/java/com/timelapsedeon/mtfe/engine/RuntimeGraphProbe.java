package com.timelapsedeon.mtfe.engine;

import com.timelapsedeon.mtfe.MTFE;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseRouter;
import java.lang.reflect.RecordComponent;
import java.util.*;

/**
 * Read-only 1.21.1 adapter. Operates on the actual seeded router, not JSON definitions.
 * Only allowlisted vanilla records are lowered. Unknown/custom/context-sensitive records
 * are opaque; recognized descendants are inspected without stripping interpolation markers.
 * This is a scalar shadow diagnostic, not a replacement for NoiseChunk or fillArray.
 */
public final class RuntimeGraphProbe {
    private static final String VANILLA = "net.minecraft.world.level.levelgen.DensityFunctions$";
    private static final int MAX_NODES = 8192;
    private final IdentityHashMap<DensityFunction, Optional<FieldPlan.Node>> nodes = new IdentityHashMap<>();
    private final Set<DensityFunction> visiting = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<String, Integer> types = new TreeMap<>();
    private final Map<String, Integer> opaque = new TreeMap<>();
    private int errors;
    private RuntimeGraphProbe() {}

    public static void run(ServerLevel level) {
        var probe = new RuntimeGraphProbe();
        NoiseRouter router = level.getChunkSource().randomState().router();
        Map<String, DensityFunction> roots = new LinkedHashMap<>();
        roots.put("barrier", router.barrierNoise());
        roots.put("floodedness", router.fluidLevelFloodednessNoise());
        roots.put("spread", router.fluidLevelSpreadNoise());
        roots.put("lava", router.lavaNoise());
        roots.put("temperature", router.temperature());
        roots.put("vegetation", router.vegetation());
        roots.put("continents", router.continents());
        roots.put("erosion", router.erosion());
        roots.put("depth", router.depth());
        roots.put("ridges", router.ridges());
        roots.put("initialDensity", router.initialDensityWithoutJaggedness());
        roots.put("finalDensity", router.finalDensity());
        roots.put("veinToggle", router.veinToggle());
        roots.put("veinRidged", router.veinRidged());
        roots.put("veinGap", router.veinGap());
        int translatedRoots = 0;
        for (var entry : roots.entrySet()) {
            boolean translated = probe.lower(entry.getValue()).isPresent();
            if (translated) translatedRoots++;
            MTFE.LOGGER.info("MTFE_ENGINE_ROOT name={} translated={}", entry.getKey(), translated);
        }
        // Verify all discovered translatable nodes, in bounded groups, using repeated
        // regional coordinates and multiple heights. Unknown nodes are never evaluated.
        List<FieldPlan.Point> points = new ArrayList<>();
        for (int x : new int[]{-4096, -17, -1, 0, 1, 16, 1024, 1040})
            for (int z : new int[]{-17, 0, 16, 1024})
                for (int y : new int[]{-64, -1, 0, 63, 319}) points.add(new FieldPlan.Point(x, y, z));
        points.addAll(List.copyOf(points));
        var eligible = probe.nodes.entrySet().stream().filter(e -> e.getValue().isPresent()).toList();
        long verified = 0, mismatches = 0, hits = 0, evaluations = 0, leafCalls = 0;
        for (int offset = 0; offset < eligible.size(); offset += 8) {
            var group = eligible.subList(offset, Math.min(offset + 8, eligible.size()));
            var result = FieldPlan.evaluate(group.stream().map(e -> e.getValue().orElseThrow()).toList(), points);
            hits += result.stats().hits();
            evaluations += result.stats().evaluations();
            leafCalls += result.stats().nativeLeafCalls();
            for (int i = 0; i < group.size(); i++) {
                var function = group.get(i).getKey();
                for (int j = 0; j < points.size(); j++) {
                    var p = points.get(j);
                    double expected = function.compute(new DensityFunction.SinglePointContext(p.x(), p.y(), p.z()));
                    double actual = result.values()[i][j];
                    verified++;
                    if (Double.doubleToRawLongBits(expected) != Double.doubleToRawLongBits(actual)) {
                        if (mismatches++ < 10) MTFE.LOGGER.error("MTFE_ENGINE_MISMATCH type={} point={} expected={} actual={}",
                                function.getClass().getName(), p, expected, actual);
                    }
                }
            }
        }
        MTFE.LOGGER.info("MTFE_ENGINE_TYPES {}", probe.types);
        MTFE.LOGGER.info("MTFE_ENGINE_OPAQUE {}", probe.opaque);
        MTFE.LOGGER.info("MTFE_ENGINE_RESULT roots={} translatedRoots={} nodes={} translatedNodes={} errors={} verified={} mismatches={} hits={} evaluations={} leafCalls={}",
                roots.size(), translatedRoots, probe.nodes.size(), eligible.size(), probe.errors, verified, mismatches, hits, evaluations, leafCalls);
        if (eligible.isEmpty() || verified == 0 || mismatches != 0 || probe.errors != 0)
            throw new IllegalStateException("Engine scalar shadow gate failed");
    }

    private Optional<FieldPlan.Node> lower(DensityFunction function) {
        var previous = nodes.get(function);
        if (previous != null) return previous;
        if (nodes.size() + visiting.size() >= MAX_NODES || !visiting.add(function)) {
            errors++;
            return Optional.empty();
        }
        Class<?> cls = function.getClass();
        String name = cls.getName();
        types.merge(name, 1, Integer::sum);
        Optional<FieldPlan.Node> plan = Optional.empty();
        try {
            if (name.startsWith(VANILLA) && cls.isRecord()) {
                Map<String, Object> args = new HashMap<>();
                for (RecordComponent part : cls.getRecordComponents()) {
                    var accessor = part.getAccessor();
                    if (!accessor.trySetAccessible()) throw new IllegalAccessException(part.getName());
                    Object value = accessor.invoke(function);
                    args.put(part.getName(), value);
                    if (value instanceof DensityFunction child) lower(child);
                    else if (value instanceof Holder<?> h && h.value() instanceof DensityFunction child) lower(child);
                }
                plan = switch (name.substring(VANILLA.length())) {
                    case "Constant" -> Optional.of(new FieldPlan.Constant(number(args, "value")));
                    case "YClampedGradient" -> Optional.of(nativeLeaf(function, FieldPlan.Y));
                    // The seeded NormalNoise itself remains a native Java leaf in this milestone.
                    case "Noise", "Shift", "ShiftA", "ShiftB" -> Optional.of(nativeLeaf(function, FieldPlan.XYZ));
                    case "HolderHolder" -> {
                        Object h = args.get("function");
                        yield h instanceof Holder<?> holder && holder.value() instanceof DensityFunction child
                                ? lower(child) : Optional.empty();
                    }
                    case "Mapped" -> unary(args);
                    case "Ap2" -> binary(args);
                    case "RangeChoice" -> choice(args);
                    // Marker, spline, blend, beardifier, unknown and modded nodes are not lowered.
                    default -> Optional.empty();
                };
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            errors++;
            MTFE.LOGGER.warn("MTFE_ENGINE_TRANSLATION_ERROR type={}", name, e);
        } finally {
            visiting.remove(function);
        }
        if (plan.isEmpty()) opaque.merge(name, 1, Integer::sum);
        nodes.put(function, plan);
        return plan;
    }
    private static FieldPlan.Leaf nativeLeaf(DensityFunction f, int axes) {
        return new FieldPlan.Leaf(f.getClass().getName(), axes,
                p -> f.compute(new DensityFunction.SinglePointContext(p.x(), p.y(), p.z())));
    }
    private static double number(Map<String, Object> args, String key) {
        return ((Number) Objects.requireNonNull(args.get(key), key)).doubleValue();
    }
    private Optional<FieldPlan.Node> child(Map<String, Object> args, String key) {
        return args.get(key) instanceof DensityFunction f ? lower(f) : Optional.empty();
    }
    private Optional<FieldPlan.Node> unary(Map<String, Object> args) {
        var input = child(args, "input");
        if (!(args.get("type") instanceof Enum<?> e) || input.isEmpty()) return Optional.empty();
        FieldPlan.UnaryOp op = switch (e.name()) {
            case "ABS" -> FieldPlan.UnaryOp.ABS;
            case "SQUARE" -> FieldPlan.UnaryOp.SQUARE;
            default -> null;
        };
        return op == null ? Optional.empty() : Optional.of(new FieldPlan.Unary(op, input.orElseThrow()));
    }
    private Optional<FieldPlan.Node> binary(Map<String, Object> args) {
        var a = child(args, "argument1"); var b = child(args, "argument2");
        if (!(args.get("type") instanceof Enum<?> e) || a.isEmpty() || b.isEmpty()) return Optional.empty();
        FieldPlan.BinaryOp op = switch (e.name()) {
            case "ADD" -> FieldPlan.BinaryOp.ADD;
            case "MUL" -> FieldPlan.BinaryOp.MULTIPLY_ZERO_SHORT_CIRCUIT;
            default -> null;
        };
        return op == null ? Optional.empty() : Optional.of(new FieldPlan.Binary(op, a.orElseThrow(), b.orElseThrow()));
    }
    private Optional<FieldPlan.Node> choice(Map<String, Object> args) {
        var input = child(args, "input"); var yes = child(args, "whenInRange"); var no = child(args, "whenOutOfRange");
        if (input.isEmpty() || yes.isEmpty() || no.isEmpty()) return Optional.empty();
        return Optional.of(new FieldPlan.Choice(input.orElseThrow(), number(args, "minInclusive"),
                number(args, "maxExclusive"), yes.orElseThrow(), no.orElseThrow()));
    }
}
