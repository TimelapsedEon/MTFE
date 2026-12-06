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
