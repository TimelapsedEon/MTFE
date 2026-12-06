#!/usr/bin/env python3
"""Isolated production-server probe. No existing worlds or user configs are touched."""
import argparse
import hashlib
import json
import pathlib
import re
import statistics
import shutil
import subprocess
from collections import Counter
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[1]
PINS = {
    "tectonic-3.0.28-neoforge-21.1.jar": (
        "https://cdn.modrinth.com/data/lWDHr9jE/versions/n4iyW7aB/tectonic-3.0.28-neoforge-21.1.jar",
        "e07b9cb54f078b7bf74c925c5cebd6643f0b4c210b8f94474e68659b69468ece7d61432f70eafe7abaa1dfa798e4638aad297987c121dc127588c2623b7f7a81"),
    "lithostitched-1.8.1-neoforge-21.1.jar": (
        "https://cdn.modrinth.com/data/XaDC71GB/versions/cZu4cHY3/lithostitched-1.8.1-neoforge-21.1.jar",
        "6c02b8b269269d5aa84cb03bf824a1b5d52838e806c2fec8727eb4049925592dac9bb65c996858751fbb722f22ac59c4be09860e1f01e8f7b97c95be3faf7a57"),
    "c2me-neoforge-mc1.21.1-0.4.0-alpha.0.124.jar": (
        "https://cdn.modrinth.com/data/COlSi5iR/versions/VACgDPOc/c2me-neoforge-mc1.21.1-0.4.0-alpha.0.124.jar",
        "ad5675893a856663659b4d73285d154615e6c1924fef0f52513e3f07895ba474e3629778087aa8ec0edcfd802c21ee773f6483397bde858ff30a2b62887b208b"),
}
NEO = "21.1.267"

def download(url, target, sha512=None):
    request = urllib.request.Request(url, headers={"User-Agent": "TimelapsedEon-MTFE/0.0.1 CI"})
    with urllib.request.urlopen(request, timeout=90) as source, target.open("wb") as out:
        shutil.copyfileobj(source, out)
    if sha512 and hashlib.sha512(target.read_bytes()).hexdigest() != sha512:
        raise RuntimeError(f"SHA-512 mismatch: {target.name}")

def profile_summary(work):
    raw = subprocess.check_output(
        ["jfr", "print", "--json", "--events", "jdk.ExecutionSample",
         "--stack-depth", "64", str(work / "mtfe-probe.jfr")],
        text=True, timeout=90)
    events = json.loads(raw)["recording"]["events"]
    leaves, inclusive = Counter(), Counter()
    worldgen_samples = 0
    for event in events:
        frames = (event["values"].get("stackTrace") or {}).get("frames") or []
        methods = []
        for frame in frames:
            method = frame.get("method") or {}
            owner = (method.get("type") or {}).get("name", "").replace("/", ".")
            name = method.get("name", "")
            if owner and name:
                methods.append(owner + "." + name)
        if not methods:
            continue
        if not any(any(marker in method for marker in (
            "net.minecraft.world.level.levelgen.", "dev.worldgen.",
            "com.ishland.c2me.", "net.minecraft.world.level.chunk."
        )) for method in methods):
            continue
        worldgen_samples += 1
        leaves[methods[0]] += 1
        inclusive.update(set(methods))
    return {"total_samples": len(events), "worldgen_samples": worldgen_samples,
            "worldgen_leaf_top": leaves.most_common(15),
            "worldgen_inclusive_top": inclusive.most_common(20)}

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--c2me", action="store_true")
    parser.add_argument("--cache-ab", action="store_true")
    parser.add_argument("--cache-verify", action="store_true")
    parser.add_argument("--engine-shadow", action="store_true")
    parser.add_argument("--seeded-live", action="store_true")
    parser.add_argument("--slice-live", action="store_true")
    parser.add_argument("--broker-live", action="store_true")
    parser.add_argument("--pack-stack", action="store_true")
    parser.add_argument("--vanilla", action="store_true")
    parser.add_argument("--opencl-shadow", action="store_true", help="Require FP64 OpenCL parity; software devices allowed for CI")
    parser.add_argument("--accept-eula", action="store_true", required=True)
    args = parser.parse_args()
    mode = "vanilla" if args.vanilla else ("pack" if args.pack_stack else ("c2me" if args.c2me else "tectonic"))
    work = ROOT / "build" / "headless" / mode
    if work.exists():
        shutil.rmtree(work)
    work.mkdir(parents=True)
    mods = work / "mods"
    mods.mkdir()
    for filename, (url, digest) in PINS.items():
        if args.vanilla or (filename.startswith("c2me") and not args.c2me):
            continue
        download(url, mods / filename, digest)
    if args.pack_stack:
        for version, filename in [
            ("9Phpmmh2","StreamsReflowing-1.21.1-neoforge-2.17.5.jar"),
            ("9vSFkDAr","zfastnoise-1.0.13+1.21.1+neoforge.jar")]:
            req=urllib.request.Request("https://api.modrinth.com/v2/version/"+version,headers={"User-Agent":"TimelapsedEon-MTFE CI"})
            with urllib.request.urlopen(req,timeout=60) as response:
                metadata=json.load(response)
            file=next(f for f in metadata["files"] if f["filename"]==filename)
            download(file["url"],mods/filename,file["hashes"]["sha512"])
    jars = list((ROOT / "build" / "libs").glob("mtfe-*.jar"))
    jars = [p for p in jars if not p.name.endswith(("-sources.jar", "-javadoc.jar"))]
    if len(jars) != 1:
        raise RuntimeError(f"Expected one MTFE JAR, found {jars}")
    shutil.copy2(jars[0], mods)
    installer = work / "installer.jar"
    download(f"https://maven.neoforged.net/releases/net/neoforged/neoforge/{NEO}/neoforge-{NEO}-installer.jar", installer)
    with (work / "install.log").open("w") as log:
        subprocess.run(["java", "-jar", "installer.jar", "--installServer"], cwd=work, stdout=log, stderr=subprocess.STDOUT, check=True, timeout=360)
    (work / "eula.txt").write_text("eula=true\n")
    (work / "server.properties").write_text(
        "level-seed=39172641\nlevel-name=probe-world\nview-distance=3\nsimulation-distance=3\n"
        "max-tick-time=-1\nserver-ip=127.0.0.1\nserver-port=25565\n"
        "enable-query=false\nenable-rcon=false\n")
    if args.engine_shadow:
        run_trial(work, mode, args.c2me, False, 0, True, engine=True, opencl=args.opencl_shadow)
    elif args.broker_live:
        reports=[]
        for i, broker_mode in enumerate(["off","shadow","on","off"],1):
            world=work/"probe-world"
            if world.exists(): shutil.rmtree(world)
            reports.append(run_trial(work,mode,args.c2me,False,i,True,True,broker_mode=broker_mode,pack_stack=args.pack_stack))
        stages={}
        stage_names=["pre_surface","surface",*sorted(k for k in reports[0]["stage_trace"] if k.startswith("carvers_"))]
        noise_covered=all(len(r["stage_trace"].get("noise",{}))==64 for r in reports)
        if noise_covered or not args.pack_stack: stage_names.insert(0,"noise")
        for name in stage_names:
            rows=[r["stage_trace"].get(name,{}) for r in reports]
            stages[name]=all(len(x)==64 for x in rows) and all(x==rows[0] for x in rows)
        shadow,on=reports[1]["broker"],reports[2]["broker"]
        base=statistics.median([reports[0]["elapsed_ms"],reports[3]["elapsed_ms"]])
        summary={"mode":mode,"pack_stack":args.pack_stack,"native_doFill_covered":noise_covered,"stages_equal":stages,"shadow":shadow,"on":on,
                 "baseline_ms":base,"on_ms":reports[2]["elapsed_ms"],
                 "baseline_cpu_ms":statistics.median([reports[0]["process_cpu_ms"],reports[3]["process_cpu_ms"]]),"on_cpu_ms":reports[2]["process_cpu_ms"],
                 "startup_shadow":reports[1]["broker_startup"],"startup_on":reports[2]["broker_startup"],"baseline_full_repeatable":reports[0]["terrain_sha256"]==reports[3]["terrain_sha256"],
                 "full_equal":len({r["terrain_sha256"] for r in reports})==1,
                 "stream_network_hashes":[r["stream_hashes"] for r in reports]}
        (work/"broker-summary.json").write_text(json.dumps(summary,indent=2)+"\n")
        print("MTFE_BROKER_SUMMARY "+json.dumps(summary),flush=True)
        if reports[1]["broker_startup"]["failed"] or reports[2]["broker_startup"]["failed"]:
            raise RuntimeError("Native broker startup parity gate failed")
        if not all(stages.values()) or not any(k.startswith("carvers_") for k in stages) or shadow["failed"] or on["failed"] or not sum(x["verified"] for x in shadow["consumers"].values()) or not sum(x["avoided"] for x in on["consumers"].values()):
            raise RuntimeError("Native broker early-stage gate failed")
        if args.pack_stack:
            common=set.intersection(*(set(r["stream_hashes"]) for r in reports))
            if not common:
                raise RuntimeError("No common Streams watershed evidence")
            if any(len({r["stream_hashes"][k] for r in reports})!=1 for k in common):
                raise RuntimeError("Streams watershed hash disagreement")
    elif args.slice_live:
        reports = []
        for i, slice_mode in enumerate(["off", "shadow", "replace"], 1):
            world = work / "probe-world"
            if world.exists():
                shutil.rmtree(world)
            reports.append(run_trial(work, mode, args.c2me, False, i, True, True, slice_mode=slice_mode))
        shadow, replacement = reports[1]["slice_live"], reports[2]["slice_live"]
        stages = {}
        for name in ("noise","surface",*sorted(k for k in reports[0]["stage_trace"] if k.startswith("carvers_"))):
            rows = [r["stage_trace"].get(name,{}) for r in reports]
            stages[name] = all(len(x)==64 for x in rows) and all(x==rows[0] for x in rows)
        summary = {"mode":mode,"shadow":shadow,"replacement":replacement,"stages_equal":stages,
                   "baseline_ms":reports[0]["elapsed_ms"],"replacement_ms":reports[2]["elapsed_ms"]}
        (work/"slice-live-summary.json").write_text(json.dumps(summary,indent=2)+"\n")
        print("MTFE_SLICE_LIVE_SUMMARY "+json.dumps(summary),flush=True)
        if not all(stages.values()) or not any(k.startswith("carvers_") for k in stages) or shadow["mismatches"] or replacement["position_errors"] or shadow["unavailable"] or replacement["unavailable"]:
            raise RuntimeError("Native slice parity gate failed")
        if not args.c2me and (not shadow["compared"] or not replacement["replaced"] or not shadow["dispatches"] or not replacement["dispatches"]):
            raise RuntimeError("Native slice hook had no tested GPU work")
        if args.c2me and not replacement["replaced"]:
            print("MTFE_SLICE_C2ME_BYPASS: no eligible native leaf calls; C2ME remains authoritative",flush=True)
    elif args.seeded_live:
        reports = []
        for i, seeded_mode in enumerate(["off", "shadow", "replace", "off"], 1):
            world = work / "probe-world"
            if world.exists():
                shutil.rmtree(world)
            reports.append(run_trial(work, mode, args.c2me, False, i, True, True, seeded_mode=seeded_mode))
        shadow = reports[1]["seeded_live"]
        replace = reports[2]["seeded_live"]
        stages = {}
        for stage_name in ["noise", "surface", "carvers"]:
            evidence = [r["stage_trace"].get(stage_name, {}) for r in reports]
            # Carver trace names include the actual carving step.
            if stage_name == "carvers":
                keys = sorted(k for k in reports[0]["stage_trace"] if k.startswith("carvers_"))
                evidence = [{k:r["stage_trace"].get(k,{}) for k in keys} for r in reports]
                equal = bool(keys) and all(len(e[k])==64 for e in evidence for k in keys) and all(e==evidence[0] for e in evidence)
            else:
                equal = all(len(e)==64 for e in evidence) and all(e==evidence[0] for e in evidence)
            stages[stage_name] = equal
        summary = {"mode": mode, "shadow": shadow, "replacement": replace, "stages_equal": stages,
                   "baseline_full_repeatable": reports[0]["terrain_sha256"]==reports[3]["terrain_sha256"],
                   "full_equal": len({r["terrain_sha256"] for r in reports})==1,
                   "baseline_median_ms": statistics.median([reports[0]["elapsed_ms"],reports[3]["elapsed_ms"]]),
                   "replacement_ms": reports[2]["elapsed_ms"]}
        (work / "seeded-live-summary.json").write_text(json.dumps(summary,indent=2)+"\n")
        print("MTFE_SEEDED_LIVE_SUMMARY "+json.dumps(summary),flush=True)
        if not shadow["verified"] or shadow["mismatches"] or not replace["replaced"] or not shadow["memo_hits"] or not replace["memo_hits"] or not all(stages.values()):
            raise RuntimeError("Seeded live early-stage gate failed")
        # This gate certifies early-stage output only; full terrain remains independently gated.
    elif args.cache_verify:
        reports = []
        for i, (enabled, shadow) in enumerate([(False, False), (True, False), (True, True), (False, False)], 1):
            world = work / "probe-world"
            if world.exists():
                shutil.rmtree(world)
            reports.append(run_trial(work, mode, args.c2me, enabled, i, True, True, shadow))
        baseline = [r for r in reports if not r["cache_enabled"]]
        stage_equal = len({r["stage_sha256"] for r in reports}) == 1
        full_equal = len({r["terrain_sha256"] for r in reports}) == 1
        shadow = next(r for r in reports if r["shadow"])
        summary = {"mode": mode, "stage_equal": stage_equal, "full_equal": full_equal,
                   "baseline_stage_repeatable": len({r["stage_sha256"] for r in baseline}) == 1,
                   "baseline_full_repeatable": len({r["terrain_sha256"] for r in baseline}) == 1,
                   "shadow_verified": shadow["verified"], "shadow_mismatches": shadow["mismatches"],
                   "shadow_hits": shadow["cache_hits"], "trials": reports}
        stage_names = sorted(set().union(*(r["stage_trace"].keys() for r in reports)))
        comparisons = {}
        for name in stage_names:
            a, b = [r["stage_trace"].get(name, {}) for r in baseline]
            keys = sorted(set(a) | set(b))
            different = [key for key in keys if a.get(key) != b.get(key)]
            comparisons[name] = {"baseline_observations": [len(a), len(b)], "baseline_changed": len(different),
                                 "examples": different[:12],
                                 "trial_counts": [len(r["stage_trace"].get(name, {})) for r in reports]}
        summary["stage_trace_comparison"] = comparisons
        (work / "verification-summary.json").write_text(json.dumps(summary, indent=2) + "\n")
        print("MTFE_VERIFY_SUMMARY " + json.dumps({k: v for k, v in summary.items() if k != "trials"}), flush=True)
        if not summary["baseline_stage_repeatable"] or not stage_equal or shadow["mismatches"] or shadow["verified"] == 0 or shadow["verified"] != shadow["cache_hits"]:
            raise RuntimeError("Noise-stage/cache gate failed; keep experimental cache disabled")
        if not summary["baseline_full_repeatable"]:
            raise RuntimeError("Full terrain gate inconclusive: cache-disabled baselines differ; keep experimental cache disabled")
        if not full_equal:
            raise RuntimeError("Full terrain gate failed against repeatable baseline; keep experimental cache disabled")
    elif args.cache_ab:
        reports = []
        for i, enabled in enumerate([False, True, True, False], 1):
            # New JVM and world for each trial. No changes to mod configuration.
            world = work / "probe-world"
            if world.exists():
                shutil.rmtree(world)
            reports.append(run_trial(work, mode, args.c2me, enabled, i, True))
        baseline = [r for r in reports if not r["cache_enabled"]]
        cached = [r for r in reports if r["cache_enabled"]]
        hashes = {r["terrain_sha256"] for r in reports}
        base_ms = statistics.median(r["elapsed_ms"] for r in baseline)
        cache_ms = statistics.median(r["elapsed_ms"] for r in cached)
        summary = {"mode": mode, "trials": reports, "terrain_equal": len(hashes) == 1,
                   "baseline_median_ms": base_ms, "cache_median_ms": cache_ms,
                   "wall_improvement_pct": 100 * (base_ms - cache_ms) / base_ms,
                   "baseline_noise_mean_ms": statistics.median(r["mean_noise_ms"] for r in baseline),
                   "cached_noise_mean_ms": statistics.median(r["mean_noise_ms"] for r in cached),
                   "cache_hits": sum(r["cache_hits"] for r in cached),
                   "cache_misses": sum(r["cache_misses"] for r in cached)}
        (work / "ab-summary.json").write_text(json.dumps(summary, indent=2) + "\n")
        print("MTFE_AB_SUMMARY " + json.dumps({k: v for k, v in summary.items() if k != "trials"}), flush=True)
        if not summary["terrain_equal"]:
            raise RuntimeError("Terrain fingerprint mismatch; experimental cache rejected")
    else:
        run_trial(work, mode, args.c2me, False, 0, False)

def run_trial(work, mode, c2me, enabled, trial, ab, stage=False, shadow=False, engine=False, opencl=False, seeded_mode="off", slice_mode="off", broker_mode="off", pack_stack=False):
    argsfile = work / "libraries" / "net" / "neoforged" / "neoforge" / NEO / "unix_args.txt"
    cmd = ["java", "-Xms512m", "-Xmx3g", "-Dmtfe.timing=true", "-Dmtfe.audit=true",
           "-Dmtfe.headlessProbe=true", "-Dmtfe.noiseCache=" + str(enabled).lower(),
           "-Dmtfe.abTrial=" + str(ab).lower(), "-Dmtfe.validateStage=" + str(stage).lower(),
           "-Dmtfe.broker=" + broker_mode, "-Dmtfe.sliceLive=" + slice_mode, "-Dmtfe.seededLive=" + seeded_mode, "-Dmtfe.openclShadow=" + str(opencl).lower(), "-Dmtfe.openclAllowCpu=" + str(opencl).lower(),
           "-Dmtfe.verifyCache=" + str(shadow).lower(), "-Dmtfe.engineShadow=" + str(engine).lower(), "@" + str(argsfile.relative_to(work)), "nogui"]
    logpath = work / ("console-" + str(trial) + ".log" if ab else "console.log")
    try:
        with logpath.open("w") as log:
            result = subprocess.run(cmd, cwd=work, stdout=log, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL, timeout=360)
    finally:
        if logpath.exists():
            print("\n".join(logpath.read_text(errors="replace").splitlines()[-160:]), flush=True)
    content = logpath.read_text(errors="replace")
    marker = re.search(r"MTFE_HEADLESS_RESULT requestedChunks=(\d+) elapsedMs=([\d.]+) Completed noise fills=(\d+), summed elapsed=([\d.]+) ms, mean=([\d.]+) ms, max=([\d.]+) ms", content)
    if result.returncode or not marker or "MTFE_HEADLESS_ERROR" in content:
        raise RuntimeError("Headless probe did not finish successfully")
    chunks, wall, fills, total, mean, maximum = marker.groups()
    cpu=re.search(r"MTFE_PROCESS_CPU elapsedMs=(-?[\d.]+)",content)
    if not cpu: raise RuntimeError("Missing process CPU evidence")
    coords = re.search(r"MTFE_HEADLESS_COORDS unique=(\d+) repeat=(\d+) maxPerCoordinate=(\d+) overflow=(\d+)", content)
    if not coords:
        raise RuntimeError("Coordinate probe did not report")
    unique, repeated, max_per, overflow = map(int, coords.groups())
    profile = None if ab else profile_summary(work)
    cache = re.search(r"MTFE_NOISE_CACHE enabled=(true|false) hits=(\d+) misses=(\d+)", content)
    terrain = re.search(r"MTFE_TERRAIN_HASH ([0-9a-f]{64})", content)
    if not cache or not terrain or (cache[1] == "true") != enabled:
        raise RuntimeError("Missing cache or terrain evidence")
    hits, misses = map(int, cache.groups()[1:])
    stage_marker = re.search(r"MTFE_NOISE_STAGE chunks=(\d+) duplicates=(\d+) sha256=([0-9a-f]{64})", content)
    verify_marker = re.search(r"MTFE_CACHE_VERIFY enabled=(true|false) verified=(\d+) mismatches=(\d+)", content)
    if stage and not pack_stack and (not stage_marker or int(stage_marker[1]) != 64 or int(stage_marker[2]) != 0):
        raise RuntimeError("Incomplete noise-stage fingerprint")
    if not verify_marker or (verify_marker[1] == "true") != shadow:
        raise RuntimeError("Missing shadow verification evidence")
    traces = {}
    for stage_name, x, z, digest in re.findall(r"MTFE_TRACE stage=(\w+) x=(-?\d+) z=(-?\d+) sha256=([0-9a-f]{64})", content):
        traces.setdefault(stage_name, {})[f"{x},{z}"] = digest
    if stage and (len(traces.get("pre_surface" if pack_stack else "noise", {})) != 64 or len(traces.get("final", {})) != 64):
        raise RuntimeError("Missing required stage trace snapshots")
    live = re.search(r"MTFE_SEEDED_LIVE mode=(OFF|SHADOW|REPLACE) verified=(\d+) mismatches=(\d+) replaced=(\d+) fallbacks=(\d+) axisHits=(\d+) axisPreparations=(\d+) memoHits=(\d+) memoMisses=(\d+)",content)
    if not live or live[1] != seeded_mode.upper():
        raise RuntimeError("Missing seeded live evidence")
    live_report = dict(zip(("verified","mismatches","replaced","fallbacks","axis_hits","axis_preparations","memo_hits","memo_misses"),map(int,live.groups()[1:])))
    sl = re.search(r"MTFE_SLICE_LIVE mode=(OFF|SHADOW|REPLACE) eligible=(\d+) columns=(\d+) compared=(\d+) mismatches=(\d+) replaced=(\d+) positionErrors=(\d+) fallbacks=(\d+) dispatches=(\d+) computed=(\d+) unavailable=(true|false)",content)
    if not sl or sl[1]!=slice_mode.upper():
        raise RuntimeError("Missing native slice evidence")
    slice_report = dict(zip(("eligible","columns","compared","mismatches","replaced","position_errors","fallbacks","dispatches","computed"),map(int,sl.groups()[1:-1])))
    slice_report["unavailable"]=sl[11]=="true"
    def parse_broker(prefix):
        headers=re.findall(prefix+r" mode=(OFF|SHADOW|ON)(?: failed=(true|false) workers=(\d+))?",content)
        if not headers or headers[0][0]!=broker_mode.upper():
            raise RuntimeError("Missing broker mode evidence: "+prefix)
        data={"mode":headers[0][0],"failed":headers[0][1]=="true","consumers":{}}
        for line in re.findall(prefix+r" consumer=([^\r\n]+)",content):
            parts=line.split()
            if parts[0] not in data["consumers"]:
                data["consumers"][parts[0]]={k:int(v) for k,v in (p.split("=") for p in parts[1:])}
        return data
    broker=parse_broker("MTFE_BROKER")
    broker_startup=parse_broker("MTFE_BROKER_STARTUP")
    stream_hashes={key:shape for key,shape in re.findall(r"\[SR-NETHASH\] plate (PlateKey\[.*?\]) .*?shape=([0-9a-f]+)",content)}
    engine_report = None
    if engine:
        marker = re.search(r"MTFE_ENGINE_RESULT roots=(\d+) translatedRoots=(\d+) nodes=(\d+) translatedNodes=(\d+) errors=(\d+) verified=(\d+) mismatches=(\d+) hits=(\d+) evaluations=(\d+) leafCalls=(\d+)", content)
        if not marker:
            raise RuntimeError("Missing engine shadow evidence")
        seeded_marker = re.search(r"MTFE_SEEDED_NOISE_RESULT states=(\d+) verified=(\d+) mismatches=(\d+) axisHits=(\d+) axisPreparations=(\d+)", content)
        if not seeded_marker or int(seeded_marker[1]) == 0 or int(seeded_marker[2]) == 0 or int(seeded_marker[3]) != 0 or int(seeded_marker[4]) == 0:
            raise RuntimeError("Seeded noise parity gate failed")
        engine_report = dict(zip(("roots", "translated_roots", "nodes", "translated_nodes", "errors", "verified", "mismatches", "hits", "evaluations", "leaf_calls"), map(int, marker.groups())))
        regional = re.search(r"MTFE_REGION_RESULT chunks=(\d+) independent=(\d+) unique=(\d+) roots=(\d+) verified=(\d+) mismatches=(\d+) leafCalls=(\d+)", content)
        if not regional:
            raise RuntimeError("Missing regional lattice evidence")
        region = dict(zip(("chunks","independent","unique","roots","verified","mismatches","leaf_calls"),map(int,regional.groups())))
        if region["chunks"] != 16 or region["independent"] != 19600 or region["unique"] != 14161 or region["verified"] != region["roots"] * region["unique"] or not region["roots"] or region["mismatches"]:
            raise RuntimeError("Regional lattice parity gate failed")
        engine_report["region"] = region
        batch = re.search(r"MTFE_BATCH_RESULT cpuVerified=(\d+) cpuMismatches=(\d+) gpuVerified=(\d+) gpuMismatches=(\d+) gpuDispatches=(\d+) gpuSamples=(\d+) gpuFailures=(\d+) splits=(\d+)",content)
        if not batch:
            raise RuntimeError("Missing demand-batched execution evidence")
        batch_report = dict(zip(("cpu_verified","cpu_mismatches","gpu_verified","gpu_mismatches","gpu_dispatches","gpu_samples","gpu_failures","splits"),map(int,batch.groups())))
        if batch_report["cpu_verified"] != region["verified"] or batch_report["cpu_mismatches"]:
            raise RuntimeError("Batched JVM gate failed")
        if opencl and (batch_report["gpu_verified"] != region["verified"] or batch_report["gpu_mismatches"] or not batch_report["gpu_dispatches"] or not batch_report["gpu_samples"] or batch_report["gpu_failures"]):
            raise RuntimeError("Hybrid regional gate failed")
        engine_report["batch"] = batch_report
        if opencl:
            cl = re.search(r"MTFE_OPENCL_RESULT states=(\d+) verified=(\d+) mismatches=(\d+)", content)
            if not cl or int(cl[1]) != int(seeded_marker[1]) or int(cl[2]) != int(seeded_marker[2]) or int(cl[3]) != 0:
                raise RuntimeError("OpenCL parity gate failed")
            engine_report["opencl"] = dict(zip(("states","verified","mismatches"),map(int,cl.groups())))
        engine_report["seeded_noise"] = dict(zip(("states","verified","mismatches","axis_hits","axis_preparations"),map(int,seeded_marker.groups())))
        if engine_report["roots"] != 15 or not engine_report["verified"] or engine_report["errors"] or engine_report["mismatches"]:
            raise RuntimeError("Engine shadow gate failed")
    census = [line for line in content.splitlines() if "MTFE density resource census:" in line or "MTFE repeated textual reference:" in line or "MTFE_HEADLESS_REGISTRY" in line]
    report = {"mode": mode, "neoforge": NEO, "seed": 39172641, "requested_chunks": int(chunks), "elapsed_ms": float(wall), "process_cpu_ms":float(cpu[1]), "completed_noise_fills": int(fills), "summed_noise_ms": float(total), "mean_noise_ms": float(mean), "max_noise_ms": float(maximum), "census": census,
              "unique_generator_coordinates": unique, "repeated_fills": repeated, "max_fills_per_coordinate": max_per, "coordinate_overflow": overflow,
              "jfr": profile, "cache_enabled": enabled, "cache_hits": hits, "cache_misses": misses,
              "terrain_sha256": terrain[1], "stage_sha256": stage_marker[3] if stage_marker else None,
              "stage_trace": traces, "broker":broker, "broker_startup":broker_startup, "stream_hashes":stream_hashes, "slice_live": slice_report, "seeded_live": live_report, "engine_shadow": engine_report, "shadow": shadow, "verified": int(verify_marker[2]), "mismatches": int(verify_marker[3]),
              "note": "Sequential generation; pilot trial, not a full benchmark."}
    (work / ("report-" + str(trial) + ".json" if ab else "report.json")).write_text(json.dumps(report, indent=2) + "\n")
    print("MTFE_PROBE_REPORT " + json.dumps(report), flush=True)
    if int(chunks) != 64 or (int(fills) == 0 and not pack_stack):
        raise RuntimeError("Expected 64 completed chunk requests and nonzero noise timing")
    if overflow or unique + repeated != int(fills) or (profile is not None and profile["total_samples"] == 0):
        raise RuntimeError("Incomplete coordinate or sampling evidence")
    if not enabled and (hits or misses):
        raise RuntimeError("Cache activity while disabled")
    return report

if __name__ == "__main__":
    main()
