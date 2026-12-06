# MTFE verification plan

Use Java 21, Minecraft 1.21.1, NeoForge and exact Tectonic/C2ME builds. Record JAR hashes, seed, settings, datapacks, JVM options, hardware, CPU affinity and generation radius. Use fresh worlds and identical scripted chunk requests. Separate warmup; at least five alternating measured repetitions.

Matrix: Tectonic; Tectonic + MTFE; Tectonic + C2ME; Tectonic + C2ME + MTFE. Vanilla is reference only. Full pack follows isolated trials. Record wall-clock chunks/sec, latency distribution, allocation/GC, CPU time and peak heap via external profiler/harness. The timer measures completed noise-fill elapsed time only.

Run `/mtfe audit`, save logs, then `/mtfe reset` immediately before measured generation and `/mtfe report` afterward. Confirm counts are nonzero and correspond to expected execution path. Verify C2ME density compiler bindings/configuration. Use diagnostic mode separately from final throughput tests.

Correctness gate: compare canonical per-chunk block states, biomes, heightmaps and structure starts/references. Include several seeds and coast, mountain, plains and cave regions. Compare seeded density samples at boundaries and random positions. Preserve floating-point ordering, cache context, blending and structure semantics. Never modify existing terrain during tests.

Optimization gate: inspect resolved graph, profile actual evaluation counts and cache misses. Repeated textual references are only candidates. Verify C2ME does not already eliminate them. Each transformation must be independently disableable and rejected if it changes generation or fails to produce repeatable net gains. Leave unknown graph types untouched.

## First completed headless smoke test

Commit fc416374c8b86d736900244f15f52127cf6b8ec0, workflow 47593593625: Tectonic 3.0.28 + Lithostitched 1.8.1, with and without C2ME 0.4.0-alpha.0.124, NeoForge 21.1.267, seed 39172641. Both passed. 138 density resources (122 Tectonic, 16 vanilla), 162 registered functions. 16 requested chunks yielded 48 completed noise fills in both cases; mean 40.421 ms without C2ME and 25.377 ms with C2ME. Different hosted runners and a single short probe make these diagnostic values unsuitable for performance claims. C2ME confirmed bindings for ConfigClamp, ConfigNoise and Invert.

The follow-up probe records generator identity plus chunk coordinate and JFR execution samples for 64 requests. Unique + repeated must equal the observed fill count. Sampling cannot establish exact call counts or cache misses. No terrain hash, controlled speedup, or generation-changing optimization has been established.

The upstream C2ME compiler used by the pinned backport already implements tree normalization, constant folding and branch elimination. Do not replicate these blindly. See [OptoPasses.java](https://github.com/RelativityMC/C2ME-fabric/blob/0126574cdbedfc9abefe5904b23ce8e54797eaa9/c2me-opts-dfc/src/main/java/com/ishland/c2me/opts/dfc/common/ast/opto/OptoPasses.java).
