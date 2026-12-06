# Make Tectonic Fast(er) (MTFE)

Experimental NeoForge 1.21.1 add-on for Tectonic. Objective: lower generation cost without changing terrain, biome placement, seeds or existing settings.

## v0.1.0-alpha.3 — independent engine conformance preview

This branch implements a typed mathematical graph, independent seeded normal-noise evaluator, bounded axis and exact-coordinate reuse, shared regional lattice, demand-batched CPU execution and optional FP64 OpenCL batch execution. It is **not yet a production world-generation accelerator**. The normal chunk lifecycle and rendering pipeline are unchanged by default. The experimental live replacement is restricted to disposable headless tests.

### Client hardware and modpack verification

Use only a fresh disposable copy of the pack and world. Replace the earlier MTFE JAR with this build; keep Tectonic, Lithostitched, Roxy/Voxy and their usual dependencies/configurations unchanged. Do not add C2ME OpenCL or remove any existing renderer. No additional native binaries are packaged.

1. Enter a fresh Overworld; confirm normal chunk generation and Voxy rendering.
2. With operator permissions (singleplayer cheats enabled), run `/mtfe enginecheck cpu`.
3. Run `/mtfe enginecheck gpu` to test the physical GPU's OpenCL FP64 implementation. No software device is accepted by this command. If unavailable, it reports failure and leaves native generation unchanged.
4. Supply the `logs/latest.log` from the test instance; engine results, selected device, regional comparisons, mod presence hints and single-pass diagnostic timings are logged. Commands are synchronous and may briefly stall the test world. These do not enable live GPU generation or benchmark Voxy throughput.

Software OpenCL conformance is already exercised in CI with POCL. A physical GPU and the exact Roxy/Voxy client combination still require hardware validation. See [engine contract and gates](docs/ENGINE.md).

## Legacy v0.0.2 — experimental noise memoization

An experimental exact NormalNoise result cache is implemented, disabled by default; no speedup is claimed. Requires Tectonic 3.x; headless compatibility verified for Tectonic 3.0.28, Lithostitched 1.8.1 and optional C2ME 0.4.0-alpha.0.124 on NeoForge 21.1.267. No client-only classes or new content.

- Launch with JVM argument `-Dmtfe.timing=true` to record synchronous `NoiseBasedChunkGenerator.doFill` durations; off by default.
- Launch with `-Dmtfe.audit=true` to log the density resource census after the server starts; off by default.
- Operator commands: `/mtfe report`, `/mtfe reset`, `/mtfe audit`.
- Noise timings count completed fills across all noise-based dimensions; summed elapsed time is not CPU time or throughput. Live snapshots are approximate during concurrent writes. Exceptional fills are not counted; their thread-local sample is overwritten on the next fill. The probe assumes non-recursive doFill. C2ME may bypass the hook: verify nonzero counts before using a result.
- Resource audit examines effective JSON definitions for Tectonic and Minecraft Overworld density functions. It counts textual references and cache markers, not actual calls, cache hits, or the resolved seeded graph. It may miss registry modifications or resources no longer available at runtime.
- Diagnostics never rewrite the noise router. Use fresh benchmark worlds.

## Build

Java 21; `./gradlew build` (Windows: `gradlew.bat build`). The existing GitHub Actions workflow builds/tests and uploads JARs. Supply Tectonic and its dependencies in a real test instance. No Tectonic Java classes are linked at compile time.

## Experimental cache

`-Dmtfe.noiseCache=true` enables a 4096-slot per-thread direct-mapped cache during synchronous noise fills. It uses noise instance identity and exact raw double coordinates; collisions miss. Scope data is cleared at each completed fill. An exceptional fill can leave its scope active until the next fill; this is an experimental diagnostic build, not a recommended production setting. No coordinates or values are approximated. C2ME paths bypassing NormalNoise are not cached.

The CI performance pilot (script flag --cache-ab) runs baseline/cache/cache/baseline on the same runner for each mod configuration, fresh JVM/world per trial, with JFR disabled. CI correctness mode (--cache-verify) runs baseline/cache/shadow/baseline; shadow recomputes every hit and compares raw double result bits. It also compares stable registry-name/property and biome-key hashes immediately after noise fills and after final generation. Correctness timings include verification overhead and must not be used as speed benchmarks. It checks SHA-256 hashes of all block states and biome keys in 64 requested chunks; structures, entities and block entity NBT are not compared. Two trials per mode and one seed do not establish a production speedup. The cache remains off by default regardless of pilot result.

## Automated headless diagnostics

The Headless diagnostic probe workflow downloads SHA-512-pinned mod JARs from the Tester manifest, installs NeoForge 21.1.267 and runs two disposable production servers. It generates 64 requested chunks after a warmup request and records timing, generator/coordinate repetition, density resource roots and a Java Flight Recorder execution sample. Reports, console logs and recordings are uploaded as CI artifacts. No user installation is required. The harness explicitly sets the Minecraft EULA flag for these isolated test servers; local execution requires passing `--accept-eula`.

This is a profiled smoke test, not a throughput comparison or a terrain equivalence test. The headless JVM flag is for disposable dedicated servers only; it generates a test region and shuts down automatically.

## Development

The independent engine is being developed on engine-v2; see [engine contract](docs/ENGINE.md). Default generation remains native. Experimental cache and independent execution are disabled by default; replacement is headless-only.

See [benchmark plan](docs/BENCHMARK.md). Next: inspect sampled execution hotspots, measure exact density-call/cache behavior where warranted, and introduce measured, independently switchable transformations. The original diagnostic/cache path remains as a baseline; new engine work uses the separate engine contract.

## License

Project license remains All Rights Reserved pending owner selection. The upstream template license is retained. Tectonic's inspected source is CC0; no upstream code copied into this implementation.

## Live opt-in broker

`/mtfe accelerate on`, `shadow`, `report`, `off`. See [phase three red-team contract](docs/INTEGRATION.md). Default remains off; the opt-in broker reuses installed native noise results in eligible live workloads. No ordinary GPU generation or private SeedGen/Streams injection.
