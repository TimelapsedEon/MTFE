# Make Tectonic Fast(er) (MTFE)

Experimental NeoForge 1.21.1 add-on for Tectonic. Objective: lower generation cost without changing terrain, biome placement, seeds or existing settings.

## v0.0.1 — diagnostic foundation

No terrain optimization is implemented or claimed. Requires Tectonic 3.x; compatibility with specific versions is not yet runtime verified. No client-only classes or new content.

- Launch with JVM argument `-Dmtfe.timing=true` to record synchronous `NoiseBasedChunkGenerator.doFill` durations; off by default.
- Launch with `-Dmtfe.audit=true` to log the density resource census after the server starts; off by default.
- Operator commands: `/mtfe report`, `/mtfe reset`, `/mtfe audit`.
- Noise timings count completed fills across all noise-based dimensions; summed elapsed time is not CPU time or throughput. Live snapshots are approximate during concurrent writes. Exceptional fills are not counted; their thread-local sample is overwritten on the next fill. The probe assumes non-recursive doFill. C2ME may bypass the hook: verify nonzero counts before using a result.
- Resource audit examines effective JSON definitions for Tectonic and Minecraft Overworld density functions. It counts textual references and cache markers, not actual calls, cache hits, or the resolved seeded graph. It may miss registry modifications or resources no longer available at runtime.
- Diagnostics never rewrite the noise router. Use fresh benchmark worlds.

## Build

Java 21; `./gradlew build` (Windows: `gradlew.bat build`). The existing GitHub Actions workflow builds/tests and uploads JARs. Supply Tectonic and its dependencies in a real test instance. No Tectonic Java classes are linked at compile time.

## Development

See [benchmark plan](docs/BENCHMARK.md). Next: verify exact loaded Tectonic/C2ME builds, profile runtime density evaluations and establish existing compiler optimizations; only then introduce measured, independently switchable transformations. No new compiler or worker pool.

## License

Project license remains All Rights Reserved pending owner selection. The upstream template license is retained. Tectonic's inspected source is CC0; no upstream code copied into this implementation.
