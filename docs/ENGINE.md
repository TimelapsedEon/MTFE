# MTFE engine-v2: independent resource-efficient generation

Status: first implementation milestone, read-only seeded graph shadow evaluation. No live generation replacement, speedup, GPU backend or Voxy compatibility is claimed.

## Contract

Target Minecraft/NeoForge 1.21.1, Tectonic and Voxy/Roxy; do not require other accelerators. Keep Minecraft's lifecycle, chunk format, native features, blending and structure callbacks authoritative. Independent implementation inspired by regional deduplication, vectorized evaluation and lazy materialization; no third-party source imported. Default remains existing MTFE behavior until gates pass. Optimization target is work/energy per fixed region at bounded memory and acceptable frame latency, not maximum GPU utilization.

- Stage 1: capture runtime seeded router; lower known pure mathematical nodes to typed IR, preserve context barriers. Unknown operations remain native and do not become cacheable based on names alone. Scalar shadow compare raw bits against actual seeded functions.
- Stage 2: translate seeded noise state, coordinate setup, interpolation semantics and complete context-free subgraphs; regional CPU sampling, shared boundaries, exact axis dependency analysis. Bounded per-world caches with graph/session identity; no global seed-only cache.
- Stage 3: eliminate redundant work through conservative bounds, constant folding without reassociation, lazy branches and structural deduplication only where purity is proven.
- Stage 4: benchmark GPU batch execution versus optimized CPU; explicit buffer lifetimes, double buffering, FP64 semantics and no fast-math shortcuts. Fail open, no per-node JNI/dispatch.
- Stage 5: preserve native chunk lifecycle and unsupported generation stages, validate authoritative output and C2ME overlap.
- Stage 6: optional version-aware Voxy/Roxy adapter, distinct speculative and authoritative caches, replacement with actual chunks, no fake playable chunks or forced pregeneration.

Initial reference backend uses batch-scoped Java maps and delegates recognized noise leaves to Minecraft; it is a correctness oracle, not a production high-throughput backend. Markers (especially interpolation), blends, spline internals, modded operations and compiled C2ME functions are not lowered by the initial adapter. The runtime graph census is partial when opaque nodes hide descendants. Do not interpret node coverage as time coverage. SinglePointContext comparisons are not NoiseChunk or final chunk equivalence.

## Gates

The existing 53b3aa2 headless verification had identical noise-stage fingerprints and 6,429,911 raw-bit cache comparisons with zero mismatches, but different final fingerprints even between cache-disabled runs. Preserve the strict full-chunk gate. Report baseline nondeterminism separately from cache-induced divergence; do not claim equivalence. Engine shadow is a separate opt-in gate run with cache disabled. Capture per-stage/per-chunk differences before enabling any authoritative replacement. CPU/GPU performance and actual Voxy ingestion require physical client testing; CI headless tests cannot establish these.

Run `./gradlew build` and `python3 scripts/headless_probe.py --accept-eula --engine-shadow` (also with `--c2me`). Engine shadow collects coverage, raw-bit comparison counts, cache hits and native leaf evaluations. These counts are diagnostic, not performance metrics.

## Second increment

The initial Tectonic-only gate passed 93,440 scalar comparisons over 292 translated node identities with no mismatches. The C2ME gate found all 15 roots already compiled (no eligible nodes). Capture a pre-compiler router at RandomState construction for the opt-in diagnostic; leave effective C2ME execution unmodified. This does not certify C2ME compiled output parity. The expanded IR includes axis coordinates, native seeded noise sampling at explicit coordinates, linear/unary operations, Tectonic's audited custom records, and typed scalar-only marker nodes. The latter do not implement live interpolation semantics. MIN/MAX with native bound-based short-circuit and spline internals remain unsupported. The reference evaluator's per-batch memoization is capped at 262,144 entries.

Verification snapshots now include per-chunk noise, surface, carver, feature and final stages where hooks are observed. The report separates baseline drift from experimental effects and retains the strict full-terrain gate. Missing intermediate hooks are evidence gaps, not passes. Feature snapshots are local observations, not a guarantee that neighboring feature writes have finished.

## Third increment

The expanded Tectonic-only shadow gate passed 143,680 comparisons on 449 translated nodes, with six translated roots. Constructor-return priority did not precede C2ME's own compiler. Remove that mixin and instead use the optional retained-original-router getter exposed by C2ME. The accessor is version-specific and a missing original must not be treated as a successful accelerated path.

Implement a self-contained normal double-Perlin evaluator with immutable copied permutation/octave state, per-axis direct-mapped preparation tables, exact raw-coordinate keys, preserved arithmetic and octave accumulation order. The JVM reference backend consumes the new evaluator through its explicit NoiseSample nodes. Direct seeded-noise differential testing precedes graph testing. No third-party accelerator source copied; the arithmetic contract was checked against Minecraft 1.21.1's noise behavior. Legacy vertical snapping, derivatives, blended noise and live interpolation remain native/opaque. This is still a diagnostic, not a performance claim.

## Fourth increment: shared regional lattice

The third increment passed both Tectonic and Tectonic+C2ME shadows: each compared 92,160 independent noise values and 143,680 lowered scalar evaluations with zero raw-bit mismatches. The optional C2ME original-router accessor worked. The seeded-noise coordinate preparation tables recorded 980,742 hits versus 420,090 preparations per fixture; these are operation counts, not timings.

RegionalLattice groups arbitrary chunk requests, deduplicates shared absolute-coordinate columns, exposes indexed sample lookup, and dispatches bounded batches. For the 4x4 Overworld fixture, 19,600 independent corner requests become 14,161 distinct points per field. Headless parity verifies all eligible roots at every unique corner. Tectonic ConfigNoise also now uses the independent seeded sampler. This is a raw field lattice, not chunk-context interpolation or materialization. The tested grid is not a hard-coded worldgen configuration.

## Fifth increment: OpenCL normal-noise backend

An optional JNA/OpenCL 1.2 executor uploads immutable seeded octave state and coordinates, runs batched FP64 normal-noise evaluation, and reads exact doubles. It requires a little-endian, round-to-nearest FP64 device with denormal and INF/NAN support. No relaxed math or FMA contraction; no client graphics context or third-party native files. Only diagnostics call the backend. No automatic substitution or dispatch scheduling yet. CI explicitly allows POCL CPU devices and compares every fixture sample directly with Minecraft, not merely with the Java recreation. This gate does not prove physical GPU performance or vendor-driver parity. Transfers are presently per noise batch; persistent buffers and GPU graph execution are future work.

## Sixth increment: broader math coverage

Software OpenCL conformance passed in both configurations, 92,160 raw-bit comparisons each, and regional parity passed 84,966 comparisons each. Add native-bound-preserving MIN/MAX, explicit normal-noise shift transforms, float Hermite splines, Y gradient and rarity-scaled noise. Preserve lazy branches and float intermediates. Legacy BlendedNoise is a positional native leaf; it is not an independent implementation or GPU-capable node. Blender and beardifier remain opaque. New operations are gated by the same native-reference comparisons. No context-sensitive nodes are silently approximated.

The first extended-graph build compiled but failed its runtime gate on Tectonic spline interval validation. The C2ME shadow translated 799 of 1,094 discovered identities, nine roots, and compared 255,680 scalar values with zero numerical mismatches, but five translation exceptions invalidated the gate. Permit nondecreasing finite knot coordinates (upper-bound selection skips duplicates), retain derivative values exactly rather than sanitizing them, and leave other unsupported layouts opaque with explicit evidence. No knot reordering.

## Live bounded CPU experiment

The independent normal-noise implementation is now exercised inside actual synchronous doFill via a try/finally scope. Copied state is per noise instance; bounded worker sessions retain only immutable copies across fills, reset on a server epoch, and enforce 16,384 axis-entry / 32-session limits per thread. Shadow compares native return bits at real coordinates; replacement requires the disposable headless probe. Unsupported states fall back. The old cache and new experiment cannot run simultaneously. Four fresh-world trials (off, shadow, replace, off) compare noise, surface and carver fingerprints and record full terrain drift separately. Default remains off. This is not a release gate, and does not activate GPU generation or replace Minecraft chunk materialization.

## Demand-batched regional execution

The corrected spline gate passed both configurations: 12 of 15 roots and 1,007 of 1,173 discovered identities translated; 322,240 scalar and 169,932 regional raw-bit comparisons per configuration. The remaining opaque operations still require native chunk context. New demand-batched execution projects coordinates per axis mask, allocates bounded dense memo arrays, preserves conditional masks and spline selection, and recursively splits oversized batches. It dispatches only sufficiently large requested seeded-noise batches to OpenCL; native leaves and exact arithmetic remain CPU-side. Driver failures disable GPU dispatch and fall back to CPU for the executor. The conformance gate requires nonzero actual dispatches, zero driver failures and raw-bit agreement with the previously native-verified regional reference. The executor is still diagnostic and does not claim live performance or Voxy support.

## Integrated reuse and client diagnostic preview

The first bounded live CPU experiment passed 4,980,240 Tectonic and 4,980,313 Tectonic+C2ME actual noise-call comparisons without mismatches or fallbacks. Replacement trials matched all 64 chunk fingerprints through carvers. Final feature-stage drift still occurs between baseline worlds. Single-run elapsed time was mixed (10,670.93 ms vs baseline median 10,988.74 ms without C2ME; 13,932.01 ms vs 13,098.46 ms with C2ME). Not a repeatable speedup. Add an 8,192-slot exact raw-coordinate memo keyed by immutable state identity, retained across adjacent fills, with eviction coordinated with the bounded worker state budget. The shadow test continues comparing every call including memo hits against native output. No production activation.

Preview version 0.1.0-alpha.1 adds explicit operator CPU and physical-GPU conformance commands for a disposable integrated-server test world. Mod presence hints do not prove Voxy compatibility. GPU command rejects software devices. These commands do not change chunks or enable replacement; they run synchronously and log raw-bit checks and diagnostic single-pass timings. No direct LOD injection has been implemented. Real GPU-driver and renderer coexistence testing is required before any client optimization release.

## Phase two: domain transforms and device residency

Client alpha.1 passed physical gfx1100 FP64 conformance with 11/15 roots. Four unlowered roots include final density; two Lithostitched ShiftDensityFunction instances were opaque. Add generic coordinate-domain transforms with Java narrowing semantics and per-root terminal blocker reports. Input graphs with unresolved dependencies stay native. OpenCL now retains bounded identity-keyed device seed buffers and geometrically grown staging buffers; repeated dispatches reuse them. Explicit residency gate repeats each direct comparison and checks uploads/reuses. Blocking dispatch remains for this increment; no live GPU replacement is enabled. Existing strict terrain and headless gates remain unchanged.

Phase two also removes per-miss AxisData allocation using primitive arrays and one scratch record per axis (thread-confined). The demand executor compresses exact raw-bit coordinate triples after transformations for known seeded samplers; duplicates are expanded in original order and small or arbitrary callbacks bypass compression. Diagnostic counters distinguish requested from executed samples. An optional native Lithostitched shift fixture compares both backends over 391 heights, including negative and fractional-coordinate truncation. No change to world ownership or native chunk caches.

## Native slice pilot and context contract

Unblended single-point probes explicitly lower BlendAlpha=1, BlendOffset=0 and BlendDensity as identity, marked scalar-only. These are not valid blanket substitutions in live NoiseChunk or blending old terrain. Native interpolation ownership is preserved. The new live pilot hooks only vanilla direct Noise.fillArray inside the actual NoiseChunk.fillSlice provider, builds one bounded X-slice of exact seeded noise on OpenCL, deduplicates raw coordinates, and consumes columns in native order. The provider's index/counter updates are retained; mismatched coordinates fall back to native scalar values and fail the gate. It is headless-only, capped at 64 device dispatches per disposable world, and mutually exclusive with other replacement experiments. C2ME may bypass these vanilla leaves entirely; zero work is recorded as bypass, not GPU acceleration. Shadow validates actual native array values, replacement is checked against stage fingerprints. This does not replace full chunk generation or apply scalar marker semantics to live context. No production mode enabled.

The first direct Noise.fillArray pilot reached zero eligible calls under Tectonic, so the gate correctly failed. Replace it with the proven NormalNoise.getValue hook, active only inside native NoiseChunk.fillSlice. A read-only catalog records the exact seeded noise identity and affine scales from the runtime router. Every consumed value requires a raw-bit match to an actual requested coordinate; no provider/index/interpolation state is modified. The native slice mixin is not applied in ordinary installations. This pilot can also match compiled graph requests if they use the same seeded objects and exact coordinate lattice. The report's historical columns field counts consumed scalar values in this revision. Budget stays capped at 64 dispatches.

## Phase three

See [integration and red-team contract](INTEGRATION.md) for the shared native noise field broker, live opt-in, resource bounds and full-pack requirements.
