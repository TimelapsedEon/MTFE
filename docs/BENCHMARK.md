# MTFE verification plan

Use Java 21, Minecraft 1.21.1, NeoForge and exact Tectonic/C2ME builds. Record JAR hashes, seed, settings, datapacks, JVM options, hardware, CPU affinity and generation radius. Use fresh worlds and identical scripted chunk requests. Separate warmup; at least five alternating measured repetitions.

Matrix: Tectonic; Tectonic + MTFE; Tectonic + C2ME; Tectonic + C2ME + MTFE. Vanilla is reference only. Full pack follows isolated trials. Record wall-clock chunks/sec, latency distribution, allocation/GC, CPU time and peak heap via external profiler/harness. The timer measures completed noise-fill elapsed time only.

Run `/mtfe audit`, save logs, then `/mtfe reset` immediately before measured generation and `/mtfe report` afterward. Confirm counts are nonzero and correspond to expected execution path. Verify C2ME density compiler bindings/configuration. Use diagnostic mode separately from final throughput tests.

Correctness gate: compare canonical per-chunk block states, biomes, heightmaps and structure starts/references. Include several seeds and coast, mountain, plains and cave regions. Compare seeded density samples at boundaries and random positions. Preserve floating-point ordering, cache context, blending and structure semantics. Never modify existing terrain during tests.

Optimization gate: inspect resolved graph, profile actual evaluation counts and cache misses. Repeated textual references are only candidates. Verify C2ME does not already eliminate them. Each transformation must be independently disableable and rejected if it changes generation or fails to produce repeatable net gains. Leave unknown graph types untouched.

Status: v0.0.1 adds resource census and synchronous noise-fill timing. No runtime density-call instrumentation, headless benchmark automation, terrain hashes, compatibility test or speedup established yet.
