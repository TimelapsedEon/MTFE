#!/usr/bin/env python3
"""Public-release interoperability signature audit; no method bodies or redistributed binaries."""
import hashlib,json,pathlib,subprocess,urllib.request,zipfile
ROOT=pathlib.Path("build/interop-audit")
ROOT.mkdir(parents=True,exist_ok=True)
PINS={"StreamsReflowing":"9Phpmmh2","FastNoise":"9vSFkDAr","VoxySeedGen":"d4Wve2GS","Roxy":"NLiP3Sr3"}
MARKERS=(b"net/minecraft/world/level/levelgen/DensityFunction",b"net/minecraft/world/level/levelgen/synth/NormalNoise",
         b"net/minecraft/world/level/levelgen/NoiseChunk",b"net/minecraft/world/level/levelgen/RandomState",
         b"getBaseHeight",b"getBaseColumn",b"fillFromNoise",b"preliminarySurfaceLevel",
         b"me/cortex/voxy/common/world")
for name,version in PINS.items():
    req=urllib.request.Request("https://api.modrinth.com/v2/version/"+version,headers={"User-Agent":"TimelapsedEon-MTFE interoperability audit"})
    with urllib.request.urlopen(req,timeout=60) as response: metadata=json.load(response)
    file=next(f for f in metadata["files"] if f["primary"])
    req=urllib.request.Request(file["url"],headers={"User-Agent":"TimelapsedEon-MTFE interoperability audit"})
    with urllib.request.urlopen(req,timeout=90) as response: data=response.read(64*1024*1024)
    if hashlib.sha512(data).hexdigest()!=file["hashes"]["sha512"]:raise RuntimeError("Integrity mismatch "+name)
    jar=ROOT/(name+".jar");jar.write_bytes(data)
    print("INTEROP_ARTIFACT",name,version,file["filename"],file["hashes"]["sha512"],flush=True)
    rows=[]
    with zipfile.ZipFile(jar) as archive:
        for info in archive.infolist():
            if not info.filename.endswith(".class") or info.file_size>2*1024*1024:continue
            raw=archive.read(info)
            markers=[m.decode() for m in MARKERS if m in raw]
            if not markers:continue
            cls=info.filename[:-6].replace("/",".")
            rows.append({"class":cls,"references":markers})
    candidates=[r["class"] for r in rows if any(s in r["class"].lower() for s in ("terrain","noise","height","sampler","chunk","mixin","compat"))][:120]
    signatures=[]
    if candidates:
        p=subprocess.run(["javap","-p","-classpath",str(jar),*candidates],text=True,capture_output=True,timeout=90)
        signatures=p.stdout.splitlines()
    report={"artifact":file["filename"],"version_id":version,"classes":rows,"signatures":signatures}
    (ROOT/(name+".json")).write_text(json.dumps(report,indent=2))
    print("INTEROP_REFERENCES",name,len(rows),flush=True)
    for row in rows:
        if any(k in row["class"].lower() for k in ("terrain","sampler","noise","height","chunk")):
            print("INTEROP_CLASS",row["class"],",".join(row["references"]),flush=True)
    for line in signatures:
        if any(k in line.lower() for k in ("class ","sample","height","noise","density","column","fill","interpolat","generate")):
            print("INTEROP_SIGNATURE",line.strip(),flush=True)
    jar.unlink()
