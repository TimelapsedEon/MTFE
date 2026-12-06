# MTFE phase three: integration and red-team contract

## Product objective
Resource-efficient ordinary exploration with Tectonic/Lithostitched, Streams Reflowing 2.17.5, Voxy SeedGen 0.3.1, Voxy/Roxy, C2ME and Fast Noise 1.0.13. No required pregeneration; no altered save format; no replacement of renderer or watershed algorithm. Independent operation remains supported.

## Red-team decisions
- A full scalar router match does not establish live interpolation, aquifer, structure or blending parity. Keep Minecraft authoritative. Do not hand raw density to consumers expecting final elevation.
- Seed equality does not establish graph/config or coordinate-context equality. The only live shared field in this increment is native NormalNoise at exact raw coordinates, scoped to actual seeded object identity; no post-carving field reuse. Distinct reconstructed seed states do not share.
- The independent CPU replacement had mixed timings and the GPU slice pilot covered under 1% of eligible requests. Neither earns default activation. Keep them as diagnostic backends, not simultaneous optimizers.
- Preserve installed Fast Noise/C2ME math by caching actual native results rather than executing a replacement sampler. Shadow compares hits, initial live hits are calibrated and periodic hits checked; a discrepancy trips the entire session to native. This is empirical, not a proof for arbitrary modded stateful noise. Opt-in only, disposable test worlds.
- Limit memory to 32 workers x 8192 local slots + 16 x 2048 shared slots, plus metadata. Weak thread-local references avoid retaining stopped sessions. No per-world cache files. Shared locks are nonblocking, only a deterministic subset of keys uses shared storage. Low-hit workers bypass periodically; no waiting for background work.
- Native fill/base-height/base-column scopes identify Minecraft consumers. Installed Streams and SeedGen worker names observed in the real pack select consumer attribution; these are best-effort adapters at the common noise boundary, not private-method interception. Unknown or changed worker paths fall back to native. A mod using independent native code or a reconstructed sampler may bypass the hook; count actual requests, hits and cross-consumer reuse rather than claim integration from presence.
- Streams and SeedGen retain full control of terrain semantics and scheduling. Never cache mutable world heightmaps, return post-carve geometry as pre-carve height, or inject speculative LOD data. Direct stage-aware field/height adapters and coordinated GPU work remain subsequent gates, not implied by this broker.
- Feature-stage baseline drift remains a strict unresolved gate. Measure fixed-workload wall/CPU/allocations and frame-time latency in the full pack; don't optimize for hit rate alone.

## User test
Install alpha.3 in a disposable instance. Default off. Run /mtfe accelerate on to enable actual native-result reuse, /mtfe accelerate report to log per-consumer evidence, /mtfe accelerate off to discard session. /mtfe accelerate shadow computes native and compares hits. No GPU dispatch in ordinary gameplay. For spawn testing launch with -Dmtfe.broker=on (optional); default-off is intentional until the full pack proves correctness and performance. Exit normally and provide latest.log. Use a fresh same-seed world for baseline comparisons; existing chunks do not benchmark generation.
