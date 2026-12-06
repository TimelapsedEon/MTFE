package com.timelapsedeon.mtfe.engine;

import com.timelapsedeon.mtfe.MTFE;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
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
    private static final String TECTONIC = "dev.worldgen.tectonic.worldgen.densityfunction.";
    private static final String LITHO_SHIFT="dev.worldgen.lithostitched.impl.worldgen.densityfunction.ShiftDensityFunction";
    private final Deque<DensityFunction> loweringStack=new ArrayDeque<>();
    private final IdentityHashMap<DensityFunction,Set<DensityFunction>> dependencies=new IdentityHashMap<>();
    private static final int MAX_NODES = 8192;
    private final IdentityHashMap<DensityFunction, Optional<FieldPlan.Node>> nodes = new IdentityHashMap<>();
    private final Set<DensityFunction> visiting = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<String, Integer> types = new TreeMap<>();
    private final Map<String, Integer> opaque = new TreeMap<>();
    private int errors;
    private final IdentityHashMap<NormalNoise, SeededNoise.Session> seeded = new IdentityHashMap<>();
    private final IdentityHashMap<NormalNoise, Set<SliceLive.Scale>> directScales=new IdentityHashMap<>();
    private RuntimeGraphProbe() {}

    public static void run(ServerLevel level) {
        run(level,Boolean.getBoolean("mtfe.openclShadow"),Boolean.getBoolean("mtfe.openclAllowCpu"));
    }
    public static void run(ServerLevel level,boolean opencl,boolean allowCpu) {
        var probe = new RuntimeGraphProbe();
        NoiseRouter router = RouterSource.original(level.getChunkSource().randomState().router());
        Map<String,DensityFunction> roots=roots(router);
        int translatedRoots = 0;
        for (var entry : roots.entrySet()) {
            boolean translated = probe.lower(entry.getValue()).isPresent();
            if (translated) translatedRoots++;
            MTFE.LOGGER.info("MTFE_ENGINE_ROOT name={} translated={}", entry.getKey(), translated);
            if(!translated) MTFE.LOGGER.info("MTFE_ENGINE_BLOCKERS root={} types={}",entry.getKey(),probe.blockers(entry.getValue()));
        }
        // Verify all discovered translatable nodes, in bounded groups, using repeated
        // regional coordinates and multiple heights. Unknown nodes are never evaluated.
        List<FieldPlan.Point> points = new ArrayList<>();
        for (int x : new int[]{-4096, -17, -1, 0, 1, 16, 1024, 1040})
            for (int z : new int[]{-17, 0, 16, 1024})
                for (int y : new int[]{-64, -1, 0, 63, 319}) points.add(new FieldPlan.Point(x, y, z));
        points.addAll(List.copyOf(points));
        probe.verifyLithostitchedFixture();
        probe.verifySeededNoise();
        if(opencl) probe.verifyOpenCl(allowCpu);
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
        probe.verifyRegional(roots,opencl,allowCpu);
    }

    private static Map<String,DensityFunction> roots(NoiseRouter router){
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
        return roots;
    }
    /** Read-only catalog of exact direct-noise affine scales. Identity is seeded state, not name/seed. */
    static Map<NormalNoise,List<SliceLive.Scale>> directNoiseCatalog(ServerLevel level){
        var probe=new RuntimeGraphProbe();
        for(var f:roots(RouterSource.original(level.getChunkSource().randomState().router())).values())probe.lower(f);
        var out=new IdentityHashMap<NormalNoise,List<SliceLive.Scale>>();
        probe.directScales.forEach((n,s)->out.put(n,List.copyOf(s)));
        return Collections.unmodifiableMap(out);
    }
    private void verifyRegional(Map<String,DensityFunction> roots,boolean opencl,boolean allowCpu) {
        var chunks=new ArrayList<RegionalLattice.Chunk>();
        for(int x=-2;x<2;x++) for(int z=-2;z<2;z++) chunks.add(new RegionalLattice.Chunk(x,z));
        // Standard Overworld shape used as a diagnostic fixture, not assumed for other worlds.
        var region=new RegionalLattice(chunks,4,-64,384,8);
        var supported=roots.values().stream().filter(f->nodes.get(f).isPresent()).toList();
        long start=System.nanoTime();
        var result=region.evaluate(supported.stream().map(f->nodes.get(f).orElseThrow()).toList());
        long scalarNanos=System.nanoTime()-start;
        long verified=0,mismatches=0;
        for(int i=0;i<supported.size();i++) for(int j=0;j<region.pointCount();j++) {
            var p=region.point(j);
            double expected=supported.get(i).compute(new DensityFunction.SinglePointContext(p.x(),p.y(),p.z()));
            if(Double.doubleToRawLongBits(expected)!=Double.doubleToRawLongBits(result.fields()[i][j])) mismatches++;
            verified++;
        }
        MTFE.LOGGER.info("MTFE_REGION_RESULT chunks={} independent={} unique={} roots={} verified={} mismatches={} leafCalls={}",
            chunks.size(),region.independentPoints(),region.pointCount(),supported.size(),verified,mismatches,result.stats().nativeLeafCalls());
        if(verified==0 || mismatches!=0 || region.pointCount()>=region.independentPoints())
            throw new IllegalStateException("Regional lattice shadow gate failed");
        verifyBatched(region,supported.stream().map(f->nodes.get(f).orElseThrow()).toList(),result,opencl,allowCpu,scalarNanos);
    }

    private static void verifyBatched(RegionalLattice region,List<FieldPlan.Node> roots,RegionalLattice.Result reference,boolean opencl,boolean allowCpu,long scalarNanos) {
        var cpu=new FieldBatchExecutor(null,512);
        long cpuStart=System.nanoTime();
        var cpuResult=region.evaluate(roots,cpu::evaluate);
        long cpuNanos=System.nanoTime()-cpuStart;
        long cpuMismatch=compare(reference,cpuResult);
        long gpuMismatch=0,gpuVerified=0,dispatches=0,gpuSamples=0,failures=0;
        long hybridNanos=0,openclInitNanos=0;
        if(opencl) {
            long initStart=System.nanoTime();
            try(var device=OpenClNoiseBackend.open(allowCpu).orElseThrow()) {
                openclInitNanos=System.nanoTime()-initStart;
                var hybrid=new FieldBatchExecutor(device,512);
                long hybridStart=System.nanoTime();
                var result=region.evaluate(roots,hybrid::evaluate);
                hybridNanos=System.nanoTime()-hybridStart;
                gpuMismatch=compare(reference,result);
                gpuVerified=(long)roots.size()*region.pointCount();
                var stats=hybrid.counters();
                MTFE.LOGGER.info("MTFE_OPENCL_RESIDENCY {}",device.counters());
                MTFE.LOGGER.info("MTFE_COORDINATE_COMPRESSION hybridRequests={} hybridDuplicates={}",stats.coordinateRequests(),stats.coordinateDuplicates());
                dispatches=stats.gpuDispatches();gpuSamples=stats.gpuSamples();failures=stats.gpuFailures();
            }
            if(dispatches==0 || gpuSamples==0 || failures!=0 || gpuMismatch!=0)
                throw new IllegalStateException("Hybrid regional parity gate failed");
        }
        long cpuVerified=(long)roots.size()*region.pointCount();
        MTFE.LOGGER.info("MTFE_BATCH_RESULT cpuVerified={} cpuMismatches={} gpuVerified={} gpuMismatches={} gpuDispatches={} gpuSamples={} gpuFailures={} splits={}",
                cpuVerified,cpuMismatch,gpuVerified,gpuMismatch,dispatches,gpuSamples,failures,cpu.counters().splits());
        MTFE.LOGGER.info("MTFE_COORDINATE_COMPRESSION cpuRequests={} cpuDuplicates={}",cpu.counters().coordinateRequests(),cpu.counters().coordinateDuplicates());
        MTFE.LOGGER.info("MTFE_ENGINE_TIMING scalarMs={} batchedCpuMs={} hybridMs={} openclInitMs={} (single diagnostic pass; not a worldgen benchmark)",scalarNanos/1e6,cpuNanos/1e6,hybridNanos/1e6,openclInitNanos/1e6);
        if(cpuMismatch!=0) throw new IllegalStateException("Batched JVM regional parity gate failed");
    }
    private static long compare(RegionalLattice.Result a,RegionalLattice.Result b) {
        long mismatch=0;
        for(int i=0;i<a.fields().length;i++) for(int j=0;j<a.fields()[i].length;j++)
            if(Double.doubleToRawLongBits(a.fields()[i][j])!=Double.doubleToRawLongBits(b.fields()[i][j])) mismatch++;
        return mismatch;
    }

    private Optional<FieldPlan.Node> lower(DensityFunction function) {
        if(!loweringStack.isEmpty()) dependencies.computeIfAbsent(loweringStack.peek(),k->Collections.newSetFromMap(new IdentityHashMap<>())).add(function);
        var previous = nodes.get(function);
        if (previous != null) return previous;
        if (nodes.size() + visiting.size() >= MAX_NODES || !visiting.add(function)) {
            errors++;
            return Optional.empty();
        }
        loweringStack.push(function);
        Class<?> cls = function.getClass();
        String name = cls.getName();
        types.merge(name, 1, Integer::sum);
        Optional<FieldPlan.Node> plan = Optional.empty();
        try {
            if ((name.startsWith(VANILLA) || name.startsWith(TECTONIC) || name.equals(LITHO_SHIFT)) && cls.isRecord()) {
                Map<String, Object> args = new HashMap<>();
                for (RecordComponent part : cls.getRecordComponents()) {
                    var accessor = part.getAccessor();
                    if (!accessor.trySetAccessible()) throw new IllegalAccessException(part.getName());
                    Object value = accessor.invoke(function);
                    args.put(part.getName(), value);
                    if (value instanceof DensityFunction.NoiseHolder noiseHolder && noiseHolder.noise() != null) snapshot(noiseHolder);
                    if (value instanceof DensityFunction child) lower(child);
                    else if (value instanceof Holder<?> h && h.value() instanceof DensityFunction child) lower(child);
                }
                plan = name.equals(LITHO_SHIFT) ? coordinateShift(args) : name.startsWith(TECTONIC) ? tectonic(name.substring(TECTONIC.length()), args) : switch (name.substring(VANILLA.length())) {
                    case "Constant" -> Optional.of(new FieldPlan.Constant(number(args, "value")));
                    case "YClampedGradient" -> Optional.of(new FieldPlan.Gradient((int)number(args,"fromY"),(int)number(args,"toY"),number(args,"fromValue"),number(args,"toValue")));
                    case "Noise" -> noise(args, false);
                    case "ShiftedNoise" -> noise(args, true);
                    case "Shift", "ShiftA", "ShiftB" -> shift(name.substring(VANILLA.length()),args);
                    case "HolderHolder" -> {
                        Object h = args.get("function");
                        yield h instanceof Holder<?> holder && holder.value() instanceof DensityFunction child
                                ? lower(child) : Optional.empty();
                    }
                    case "Mapped" -> unary(args);
                    case "MulOrAdd" -> linear(args);
                    case "Clamp" -> child(args, "input").map(n -> new FieldPlan.Clamp(n, constant(number(args, "minValue")), constant(number(args, "maxValue")), false));
                    case "Marker" -> child(args, "wrapped").map(n -> new FieldPlan.ScalarMarker(String.valueOf(args.get("type")), n));
                    case "Ap2" -> binary(args);
                    case "RangeChoice" -> choice(args);
                    case "Spline" -> spline(args.get("spline"),0);
                    case "BlendDensity" -> child(args,"input").map(n->new FieldPlan.ScalarMarker("unblended_density",n));
                    case "WeirdScaledSampler" -> weird(args);
                    // Blending, beardifier and unknown operations remain opaque.
                    default -> Optional.empty();
                };
            } else if(name.equals(VANILLA+"BlendAlpha") || name.equals(VANILLA+"BlendOffset")) {
                // Only valid for the explicitly unblended SinglePointContext of this probe.
                plan=Optional.of(new FieldPlan.ScalarMarker("unblended_"+name.substring(VANILLA.length()),
                    constant(name.endsWith("BlendAlpha")?1.0:0.0)));
            } else if(name.equals("net.minecraft.world.level.levelgen.synth.BlendedNoise")) {
                // Legacy blended noise is still native. The scalar leaf depends only on position.
                plan=Optional.of(nativeLeaf(function,FieldPlan.XYZ));
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            errors++;
            MTFE.LOGGER.warn("MTFE_ENGINE_TRANSLATION_ERROR type={}", name, e);
        } finally {
            loweringStack.pop();
            visiting.remove(function);
        }
        if (plan.isEmpty()) opaque.merge(name, 1, Integer::sum);
        nodes.put(function, plan);
        return plan;
    }
    private void verifyLithostitchedFixture() {
        try {
            Class<?> type=Class.forName(LITHO_SHIFT,false,RuntimeGraphProbe.class.getClassLoader());
            var ctor=type.getConstructor(DensityFunction.class,DensityFunction.class,DensityFunction.class,DensityFunction.class);
            var gradient=net.minecraft.world.level.levelgen.DensityFunctions.yClampedGradient(-64,320,-2,2);
            var shift=net.minecraft.world.level.levelgen.DensityFunctions.constant(-0.75);
            var nativeField=(DensityFunction)ctor.newInstance(gradient,shift,shift,shift);
            var translated=lower(nativeField).orElseThrow();
            var points=new ArrayList<FieldPlan.Point>();
            for(int y=-67;y<=323;y++)points.add(new FieldPlan.Point(-16,y,17));
            var scalar=FieldPlan.evaluate(List.of(translated),points);
            var batch=new FieldBatchExecutor(null,512).evaluate(List.of(translated),points);
            for(int i=0;i<points.size();i++){
                var p=points.get(i);
                long expected=Double.doubleToRawLongBits(nativeField.compute(new DensityFunction.SinglePointContext(p.x(),p.y(),p.z())));
                if(expected!=Double.doubleToRawLongBits(scalar.values()[0][i])||expected!=Double.doubleToRawLongBits(batch.values()[0][i]))
                    throw new IllegalStateException("Lithostitched shift fixture mismatch at "+p);
            }
            MTFE.LOGGER.info("MTFE_LITHO_SHIFT_RESULT verified={} mismatches=0",points.size()*2);
        }catch(ClassNotFoundException absent){MTFE.LOGGER.info("MTFE_LITHO_SHIFT_RESULT unavailable");}
        catch(ReflectiveOperationException e){throw new IllegalStateException("Lithostitched shift fixture failed",e);}
    }
    private Map<String,Integer> blockers(DensityFunction root) {
        var counts=new TreeMap<String,Integer>();
        var visited=Collections.newSetFromMap(new IdentityHashMap<DensityFunction,Boolean>());
        var queue=new ArrayDeque<DensityFunction>();queue.add(root);
        while(!queue.isEmpty()) {
            var f=queue.removeFirst();
            if(!visited.add(f)||nodes.getOrDefault(f,Optional.empty()).isPresent()) continue;
            var children=dependencies.getOrDefault(f,Set.of()).stream().filter(n->nodes.getOrDefault(n,Optional.empty()).isEmpty()).toList();
            if(children.isEmpty()) counts.merge(f.getClass().getName(),1,Integer::sum);
            else queue.addAll(children);
        }
        return counts;
    }
    private Optional<FieldPlan.Node> coordinateShift(Map<String,Object> args) {
        var n=child(args,"input");var x=child(args,"shiftX");var y=child(args,"shiftY");var z=child(args,"shiftZ");
        if(n.isEmpty()||x.isEmpty()||y.isEmpty()||z.isEmpty()) return Optional.empty();
        return Optional.of(new FieldPlan.CoordinateShift(n.orElseThrow(),x.orElseThrow(),y.orElseThrow(),z.orElseThrow()));
    }
    private SeededNoise.Session snapshot(DensityFunction.NoiseHolder holder) {
        return seeded.computeIfAbsent(holder.noise(), noise -> {
            try { return new SeededNoise.Session(MinecraftNoiseSnapshot.capture(noise), 64); }
            catch (ReflectiveOperationException e) { throw new IllegalStateException("Cannot capture seeded noise", e); }
        });
    }
    private void verifySeededNoise() {
        long verified = 0, mismatches = 0, hits = 0, preparations = 0;
        var random = new SplittableRandom(0x4d544645L);
        for (var entry : seeded.entrySet()) {
            var nativeNoise = entry.getKey();
            var engine = entry.getValue();
            for (int i=0;i<2048;i++) {
                double x, y, z;
                if (i<1536) {
                    x = (i / 128) * 4.0 - 24.0;
                    y = (i % 32) * 8.0 - 64.0;
                    z = ((i / 32) % 4) * 4.0;
                } else {
                    x = random.nextDouble(-30000000,30000000);
                    y = random.nextDouble(-1024,1024);
                    z = random.nextDouble(-30000000,30000000);
                }
                double expected = nativeNoise.getValue(x,y,z);
                double actual = engine.sample(x,y,z);
                verified++;
                if (Double.doubleToRawLongBits(expected) != Double.doubleToRawLongBits(actual)) {
                    if (mismatches++ < 10) MTFE.LOGGER.error("MTFE_SEEDED_NOISE_MISMATCH x={} y={} z={} expected={} actual={}",x,y,z,expected,actual);
                }
            }
            var c = engine.counters();
            hits += c.hits(); preparations += c.preparations();
        }
        MTFE.LOGGER.info("MTFE_SEEDED_NOISE_RESULT states={} verified={} mismatches={} axisHits={} axisPreparations={}",
                seeded.size(), verified, mismatches, hits, preparations);
        if (verified == 0 || mismatches != 0 || hits == 0) throw new IllegalStateException("Seeded noise parity gate failed");
    }
    private void verifyOpenCl(boolean allowCpu) {
        var opened=OpenClNoiseBackend.open(allowCpu);
        if(opened.isEmpty()) throw new IllegalStateException("Requested OpenCL conformance device unavailable");
        long verified=0,mismatches=0;
        try(var backend=opened.orElseThrow()) {
            MTFE.LOGGER.info("MTFE_OPENCL_DEVICE {}",backend.deviceName());
            for(var entry:seeded.entrySet()) {
                var random=new SplittableRandom(0x4d544645L);
                double[] coords=new double[2048*3];
                for(int i=0;i<2048;i++) {
                    coords[i*3]=i<1536?(i/128)*4.0-24:random.nextDouble(-30000000,30000000);
                    coords[i*3+1]=i<1536?(i%32)*8.0-64:random.nextDouble(-1024,1024);
                    coords[i*3+2]=i<1536?((i/32)%4)*4.0:random.nextDouble(-30000000,30000000);
                }
                double[] actual=backend.evaluate(entry.getValue().state(),coords);
                double[] repeated=backend.evaluate(entry.getValue().state(),coords);
                for(int j=0;j<actual.length;j++) if(Double.doubleToRawLongBits(actual[j])!=Double.doubleToRawLongBits(repeated[j])) mismatches++;
                for(int i=0;i<actual.length;i++) {
                    double expected=entry.getKey().getValue(coords[i*3],coords[i*3+1],coords[i*3+2]);
                    if(Double.doubleToRawLongBits(expected)!=Double.doubleToRawLongBits(actual[i])) {
                        if(mismatches++<10) MTFE.LOGGER.error("MTFE_OPENCL_MISMATCH expected={} actual={}",expected,actual[i]);
                    }
                    verified++;
                }
            }
            var c=backend.counters();
            MTFE.LOGGER.info("MTFE_OPENCL_RESIDENCY {}",c);
            if(c.stateReuses()!=seeded.size()||c.stateUploads()!=seeded.size()||c.dispatches()!=2L*seeded.size()) throw new IllegalStateException("OpenCL residency gate failed");
        }
        MTFE.LOGGER.info("MTFE_OPENCL_RESULT states={} verified={} mismatches={}",seeded.size(),verified,mismatches);
        if(verified==0 || mismatches!=0) throw new IllegalStateException("OpenCL noise parity gate failed");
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
            case "CUBE" -> FieldPlan.UnaryOp.CUBE;
            case "HALF_NEGATIVE" -> FieldPlan.UnaryOp.HALF_NEGATIVE;
            case "QUARTER_NEGATIVE" -> FieldPlan.UnaryOp.QUARTER_NEGATIVE;
            case "SQUEEZE" -> FieldPlan.UnaryOp.SQUEEZE;
            default -> null;
        };
        return op == null ? Optional.empty() : Optional.of(new FieldPlan.Unary(op, input.orElseThrow()));
    }
    private Optional<FieldPlan.Node> binary(Map<String, Object> args) {
        var a = child(args, "argument1"); var b = child(args, "argument2");
        if (!(args.get("type") instanceof Enum<?> e) || a.isEmpty() || b.isEmpty()) return Optional.empty();
        if(e.name().equals("MAX") || e.name().equals("MIN")) {
            boolean max=e.name().equals("MAX");
            DensityFunction right=(DensityFunction)args.get("argument2");
            return Optional.of(new FieldPlan.BoundedExtremum(max,a.orElseThrow(),b.orElseThrow(),max?right.maxValue():right.minValue()));
        }
        FieldPlan.BinaryOp op = switch (e.name()) {
            case "ADD" -> FieldPlan.BinaryOp.ADD;
            case "MUL" -> FieldPlan.BinaryOp.MULTIPLY_ZERO_SHORT_CIRCUIT;
            default -> null;
        };
        return op == null ? Optional.empty() : Optional.of(new FieldPlan.Binary(op, a.orElseThrow(), b.orElseThrow()));
    }
    private static FieldPlan.Constant constant(double v) { return new FieldPlan.Constant(v); }
    private static FieldPlan.Node add(FieldPlan.Node a, FieldPlan.Node b) { return new FieldPlan.Binary(FieldPlan.BinaryOp.ADD, a, b); }
    private static FieldPlan.Node mul(FieldPlan.Node a, FieldPlan.Node b) { return new FieldPlan.Binary(FieldPlan.BinaryOp.MULTIPLY, a, b); }
    private static FieldPlan.Node scaled(int axis, double scale) { return mul(new FieldPlan.Axis(axis), constant(scale)); }

    private Optional<FieldPlan.Node> linear(Map<String, Object> args) {
        var input = child(args, "input");
        if (!(args.get("specificType") instanceof Enum<?> e) || input.isEmpty()) return Optional.empty();
        var value = constant(number(args, "argument"));
        return switch (e.name()) {
            case "ADD" -> Optional.of(add(input.orElseThrow(), value));
            case "MUL" -> Optional.of(mul(input.orElseThrow(), value));
            default -> Optional.empty();
        };
    }
    private Optional<FieldPlan.Node> noise(Map<String, Object> args, boolean shifted) {
        if (!(args.get("noise") instanceof DensityFunction.NoiseHolder h) || h.noise() == null) return Optional.empty();
        double xz = number(args, "xzScale"), y = number(args, "yScale");
        if(!shifted && h.noise().getClass()==NormalNoise.class && Double.isFinite(xz) && Double.isFinite(y))
            directScales.computeIfAbsent(h.noise(),k->new LinkedHashSet<>()).add(new SliceLive.Scale(xz,y));
        FieldPlan.Node nx = scaled(FieldPlan.X, xz), ny = scaled(FieldPlan.Y, y), nz = scaled(FieldPlan.Z, xz);
        if (shifted) {
            var sx = child(args, "shiftX"); var sy = child(args, "shiftY"); var sz = child(args, "shiftZ");
            if (sx.isEmpty() || sy.isEmpty() || sz.isEmpty()) return Optional.empty();
            nx = add(nx, sx.orElseThrow()); ny = add(ny, sy.orElseThrow()); nz = add(nz, sz.orElseThrow());
        }
        return Optional.of(new FieldPlan.NoiseSample(nx, ny, nz, snapshot(h)));
    }
    private Optional<FieldPlan.Node> shift(String type,Map<String,Object> args) {
        if(!(args.get("offsetNoise") instanceof DensityFunction.NoiseHolder h) || h.noise()==null) return Optional.empty();
        FieldPlan.Node x=scaled(FieldPlan.X,0.25), y=scaled(FieldPlan.Y,0.25), z=scaled(FieldPlan.Z,0.25);
        if(type.equals("ShiftA")) y=constant(0.0);
        if(type.equals("ShiftB")) { y=x; x=z; z=constant(0.0); }
        return Optional.of(mul(new FieldPlan.NoiseSample(x,y,z,snapshot(h)),constant(4.0)));
    }
    private Optional<FieldPlan.Node> weird(Map<String,Object> args) {
        var rarity=child(args,"input");
        if(rarity.isEmpty() || !(args.get("noise") instanceof DensityFunction.NoiseHolder h) || h.noise()==null
                || !(args.get("rarityValueMapper") instanceof Enum<?> mapper)) return Optional.empty();
        if(!mapper.name().equals("TYPE1")&&!mapper.name().equals("TYPE2")) return Optional.empty();
        return Optional.of(new FieldPlan.WeirdNoise(mapper.name().equals("TYPE2"),rarity.orElseThrow(),snapshot(h)));
    }
    private static Map<String,Object> recordValues(Object record) throws ReflectiveOperationException {
        if(record==null || !record.getClass().isRecord()) throw new IllegalArgumentException("Not a record");
        Map<String,Object> args=new HashMap<>();
        for(RecordComponent part:record.getClass().getRecordComponents()) {
            var accessor=part.getAccessor();
            if(!accessor.trySetAccessible()) throw new IllegalAccessException(part.getName());
            args.put(part.getName(),accessor.invoke(record));
        }
        return args;
    }
    private final IdentityHashMap<Object,Optional<FieldPlan.Node>> splines=new IdentityHashMap<>();
    private Optional<FieldPlan.Node> spline(Object spline,int depth) throws ReflectiveOperationException {
        if(spline==null || depth>64 || splines.size()>8192) return Optional.empty();
        var previous=splines.get(spline);
        if(previous!=null) return previous;
        String type=spline.getClass().getName();
        Optional<FieldPlan.Node> result=Optional.empty();
        if(type.equals("net.minecraft.util.CubicSpline$Constant")) {
            result=Optional.of(constant(number(recordValues(spline),"value")));
        } else if(type.equals("net.minecraft.util.CubicSpline$Multipoint")) {
            var args=recordValues(spline);
            Object c=args.get("coordinate");
            if(c!=null && c.getClass().getName().equals(VANILLA+"Spline$Coordinate")
                    && recordValues(c).get("function") instanceof Holder<?> h && h.value() instanceof DensityFunction f) {
                var coordinate=lower(f);
                if(coordinate.isPresent() && args.get("locations") instanceof float[] locations
                        && args.get("derivatives") instanceof float[] derivatives && args.get("values") instanceof List<?> values
                        && values.size()<=1024) {
                    List<FieldPlan.Node> children=new ArrayList<>();
                    for(Object v:values) {
                        var n=spline(v,depth+1);
                        if(n.isEmpty()) return Optional.empty();
                        children.add(n.orElseThrow());
                    }
                    try {
                        result=Optional.of(new FieldPlan.Spline(coordinate.orElseThrow(),locations,children,derivatives));
                    } catch(IllegalArgumentException unsupported) {
                        // Runtime graph is authoritative; do not normalize/reorder exotic knots.
                        MTFE.LOGGER.warn("MTFE_SPLINE_UNSUPPORTED knots={} derivatives={}",Arrays.toString(locations),Arrays.toString(derivatives));
                    }
                }
            }
        }
        splines.put(spline,result);
        return result;
    }
    /** Explicit adapters for audited Tectonic record types. Shadow-only until versioned parity gates pass. */
    private Optional<FieldPlan.Node> tectonic(String type, Map<String, Object> args) {
        return switch (type) {
            case "ConfigConstant" -> Optional.of(constant(number(args, "value")));
            case "Invert" -> child(args, "input").map(n -> new FieldPlan.Unary(FieldPlan.UnaryOp.RECIPROCAL, n));
            case "ConfigClamp" -> {
                var n = child(args, "input"); var lo = child(args, "min"); var hi = child(args, "max");
                if (n.isEmpty() || lo.isEmpty() || hi.isEmpty()) yield Optional.empty();
                yield Optional.of(new FieldPlan.Clamp(n.orElseThrow(), lo.orElseThrow(), hi.orElseThrow(), true));
            }
            case "ConfigNoise" -> {
                if (!(args.get("noise") instanceof DensityFunction.NoiseHolder h) || h.noise() == null) yield Optional.empty();
                var sx = child(args, "shiftX"); var sz = child(args, "shiftZ");
                if (sx.isEmpty() || sz.isEmpty() || !(args.get("smootherScaling") instanceof Boolean smooth)) yield Optional.empty();
                var scale = constant(number(args, "scale"));
                var x = new FieldPlan.Axis(FieldPlan.X); var z = new FieldPlan.Axis(FieldPlan.Z);
                var nx = smooth ? mul(add(x, sx.orElseThrow()), scale) : add(mul(x, scale), sx.orElseThrow());
                var nz = smooth ? mul(add(z, sz.orElseThrow()), scale) : add(mul(z, scale), sz.orElseThrow());
                var sample = new FieldPlan.NoiseSample(nx, constant(0.0), nz, snapshot(h));
                yield Optional.of(add(mul(sample, constant(number(args, "multiplier"))), constant(number(args, "offset"))));
            }
            default -> Optional.empty();
        };
    }
    private Optional<FieldPlan.Node> choice(Map<String, Object> args) {
        var input = child(args, "input"); var yes = child(args, "whenInRange"); var no = child(args, "whenOutOfRange");
        if (input.isEmpty() || yes.isEmpty() || no.isEmpty()) return Optional.empty();
        return Optional.of(new FieldPlan.Choice(input.orElseThrow(), number(args, "minInclusive"),
                number(args, "maxExclusive"), yes.orElseThrow(), no.orElseThrow()));
    }
}
