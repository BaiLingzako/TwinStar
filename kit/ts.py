"""Create, compile, or pair independent Fabric JARs and Pumpkin Native WIT plugins."""
from __future__ import annotations

import argparse
from graphlib import CycleError, TopologicalSorter
from hashlib import file_digest
from io import BytesIO
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import tomllib
from zipfile import BadZipFile, ZipFile

KIT = Path(__file__).resolve().parent
sys.path.insert(0, str(KIT))
from java_build import compile_java, dependencies, jar, require, sha256, tree, write

ITEM_LIMIT = 65536 - 1686
STATE_LIMIT = 65535 - 37840
EFFECT_LIMIT = 256 - 41
RESERVED = {"twinstar", "minecraft", "pumpkin", "fabric", "fabricloader", "java"}


def encode(obj):
    return (json.dumps(obj, sort_keys=True, indent=2, ensure_ascii=False) + "\n").encode()


def unique(items):
    result = dict(items)
    require(len(result) == len(items), "duplicate json field")
    return result


def decode(data):
    return json.loads(data.decode("utf8"), object_pairs_hook=unique)


def valid(name):
    return (isinstance(name, str) and name not in RESERVED
            and re.fullmatch(r"[a-z][a-z0-9_-]{1,55}", name))


def number(n, limit=65535):
    return type(n) is int and 1 <= n <= limit


def validate_access(groups, size):
    require(isinstance(groups, list), "expected slot_access array")
    seen=set()
    for rule in groups:
        require(isinstance(rule,dict) and set(rule)=={"slots","insert","extract"}, "expected slots, insert and extract")
        slots=rule["slots"]
        require(isinstance(slots,list) and slots, "expected nonempty slot list")
        for index in slots:
            require(type(index) is int and 0<=index<size and index not in seen, "invalid or duplicate access slot")
            seen.add(index)
        for action in ("insert","extract"):
            ports=rule[action]
            require(isinstance(ports,list)
                    and all(p in ("player","down","up","north","south","west","east") for p in ports)
                    and len(set(ports))==len(ports), "invalid or duplicate slot access port")


def count_states(spec):
    require(isinstance(spec,dict) and {"properties"}<=set(spec)<={"properties","physics","entity","slots","slot_access","wake_on"} and type(spec.get("entity",False)) is bool
            and ("slots" not in spec or spec.get("entity") and number(spec["slots"],256))
            and isinstance(spec.get("physics",{}),dict)
            and isinstance(spec["properties"],list), "expected block.properties")
    validate_access(spec.get("slot_access",[]),spec.get("slots",0))
    wake=spec.get("wake_on",[])
    require(isinstance(wake,list) and all(k in ("place","neighbor","inventory") for k in wake)
            and len(set(wake))==len(wake) and ("inventory" not in wake or "slots" in spec),
            "invalid or duplicate wake trigger")
    axes=set()
    count=1
    for axis in spec["properties"]:
        require(isinstance(axis,dict) and set(axis)=={"name","values","default"}, "expected name, values and default")
        name,values=axis["name"],axis["values"]
        require(isinstance(name,str) and re.fullmatch("[a-z][a-z0-9_]{0,63}",name)
                and name not in axes, f"invalid or duplicate property {name}")
        axes.add(name)
        require(isinstance(values,list) and len(values)>=2 and
                all(isinstance(v,str) and re.fullmatch("[a-z0-9_]{1,64}",v) for v in values)
                and len(set(values))==len(values) and axis["default"] in values,
                f"bad values or default for {name}")
        count*=len(values)
        require(count<=STATE_LIMIT,"block state capacity exceeded")
    return count


def validate(m):
    require(isinstance(m, dict) and set(m) - {"entities","blocks","menus","effects"} == {"format", "id", "storage", "wire", "requires", "items"},
            "expected format, id, storage, wire, requires and items")
    name = m["id"]
    require(valid(name) and number(m["format"], 1) and number(m["wire"]) and number(m["storage"]),
            f"invalid id/format/wire/storage for {name}")
    require(isinstance(m["requires"], list) and isinstance(m["items"], list), "expected lists")
    ids = {name}
    for row in m["requires"]:
        require(isinstance(row, dict) and set(row)=={"id","wire"} and valid(row["id"])
                and row["id"] not in ids and number(row["wire"]), f"invalid dependency {row}")
        ids.add(row["id"])
    menus = m.get("menus", {})
    require(isinstance(menus, dict), "expected a menus map")
    for key, count in menus.items():
        require(isinstance(key, str) and key.startswith(name + ":") and len(key) <= 160
                and all(re.fullmatch(r"[a-z0-9_.-]+", s) and s not in (".", "..")
                        for s in key.split(":", 1)[1].split("/")) and number(count, 256),
                f"invalid menu {key}")
    effects = m.get("effects", {})
    require(isinstance(effects,dict), "expected an effects map")
    for key,spec in effects.items():
        require(isinstance(key,str) and key.startswith(name+":") and len(key)<=160
                and all(re.fullmatch(r"[a-z0-9_.-]+",s) and s not in (".","..")
                        for s in key.split(":",1)[1].split("/")), f"invalid effect {key}")
        require(isinstance(spec,dict) and set(spec)=={"category","color"}
                and spec["category"] in ("beneficial","neutral","harmful")
                and type(spec["color"]) is int and 0<=spec["color"]<=0xffffff,
                f"invalid effect settings for {key}")
    require(len(effects)<=EFFECT_LIMIT, f"effect capacity exceeded for {name}")
    require(len({key.replace("/", ".") for key in effects})==len(effects),
            f"duplicate effect translation key in {name}")
    entities = m.get("entities", [])
    require(isinstance(entities, list), "expected an entities list")
    entity_keys = set()
    for e in entities:
        require(isinstance(e, dict) and {"key", "width", "height"} <= set(e)
                <= {"key", "width", "height", "eye_height", "living", "mob", "tracking_range", "update_interval"}
                and type(e.get("living",False)) is bool and type(e.get("mob",False)) is bool
                and (not e.get("mob") or e.get("living")),
                f"invalid entity type {e}")
        key = e["key"]
        require(isinstance(key, str) and key.startswith(name + ":") and key not in entity_keys
                and len(key) <= 160 and all(re.fullmatch(r"[a-z0-9_.-]+", s) and s not in (".","..")
                for s in key.split(":", 1)[1].split("/")), f"bad or duplicate entity key {key}")
        entity_keys.add(key)
    keys = set()
    links = {}
    states = 0
    standalone=m.get("blocks",{})
    require(isinstance(standalone,dict),"expected a blocks map")
    for key,spec in standalone.items():
        require(isinstance(key,str) and key.startswith(name+":") and len(key)<=160
                and all(re.fullmatch(r"[a-z0-9_.-]+",s) and s not in (".","..")
                        for s in key.split(":",1)[1].split("/")), f"invalid block {key}")
        states+=count_states(spec)
        require(states<=STATE_LIMIT,f"state capacity exceeded at {key}")
    require(len(m["items"])<=ITEM_LIMIT, f"item capacity exceeded for {name}")
    for row in m["items"]:
        require(isinstance(row,dict) and {"key","stack"} <= set(row) <= {"key","stack","block","components","craft_remainder"}
                and number(row["stack"],64), f"invalid item {row}")
        key = row["key"]
        require(isinstance(key,str) and key.startswith(name+":") and key not in keys and len(key)<=160
                and all(re.fullmatch(r"[a-z0-9_.-]+",s) and s not in (".","..")
                        for s in key.split(":",1)[1].split("/")), f"bad or duplicate key {key}")
        keys.add(key)
        if "craft_remainder" in row:
            target = row["craft_remainder"]
            require(isinstance(target, str) and len(target) <= 160 and target != "minecraft:air",
                    f"bad crafting remainder for {key}")
            owner, sep, path = target.partition(":")
            require(sep and (owner == "minecraft" or owner in ids)
                    and all(re.fullmatch(r"[a-z0-9_.-]+", part) and part not in (".", "..")
                            for part in path.split("/")), f"bad crafting remainder for {key}: {target}")
            if owner == name:
                links[key] = target
        components=row.get("components",{})
        require(isinstance(components,dict), f"expected a component map for {key}")
        for kind,raw in components.items():
            require(isinstance(kind,str) and re.fullmatch(r"minecraft:[a-z0-9_]+",kind)
                    and kind not in {"minecraft:item_name","minecraft:item_model","minecraft:max_stack_size"}
                    and isinstance(raw,str) and raw.strip(), f"invalid component {kind} for {key}")
        require("minecraft:max_damage" not in components or row["stack"]==1,
                f"{key} with max_damage must use stack 1")
        if "block" in row:
            require(key not in standalone,f"duplicate block {key}")
            states += count_states(row["block"])
            require(states<=STATE_LIMIT,f"state capacity exceeded at {key}")
    if links:
        graph = TopologicalSorter()
        for key, target in links.items():
            require(target in keys, f"unknown crafting remainder for {key}: {target}")
            graph.add(key, target)
        try:
            graph.prepare()
        except CycleError as e:
            raise ValueError("circular crafting remainder: " + " -> ".join(e.args[1])) from e
    return name


def new(dest, name, block=False, routed=False):
    require(valid(name), "choose a Fabric ID starting with a lowercase letter, 2 to 56 characters")
    require(not dest.exists(), f"destination already exists: {dest}")
    try:
        relative = Path(os.path.relpath(KIT, dest / "server")).as_posix()
    except ValueError:
        relative = KIT.as_posix()
    require('"' not in relative, "unsupported path")
    mapping = {"@ID@":name, "@PACKAGE@":"m_"+name.replace("_", "_u").replace("-", "_h"), "@SDK@":relative}
    template = KIT/("block" if block else "template")
    files = tree(template)
    if routed:
        files["server/src/lib.rs"] = (KIT/"routed/lib.rs").read_bytes()
    for path, data in files.items():
        text = data.decode("utf8")
        for key,value in mapping.items():
            path = path.replace(key,value)
            text = text.replace(key,value)
        write(dest / path, text.encode())
    print("Created", name, dest)


def verify_pair(module, version, client, server):
    name = validate(module)
    require(isinstance(version,str) and 1<=len(version)<=64, "server version")
    require(b"__pumpkin_native_wit_set_import_resolver" in server, "expected a native Pumpkin WIT library")
    with ZipFile(BytesIO(client)) as z:
        require(len(z.namelist())==len(set(z.namelist())) and z.testzip() is None, "damaged JAR or duplicate entry")
        require(decode(z.read("twinstar.json")) == module and validate(decode(z.read("twinstar.json"))) == name,
                "client and server declarations differ")
        meta = decode(z.read("fabric.mod.json"))
        declared = meta.get("depends")
        require(meta.get("id")==name and isinstance(declared,dict) and "twinstar" in declared,
                "expected Fabric id and twinstar dependency")
        for dep in module["requires"]:
            require(dep["id"] in declared, f"missing Fabric dependency {dep['id']}")
    return name


def pack(dest, module, version, client, server, *, trace=False):
    name = verify_pair(module, version, client, server)
    checksum = sha256(server).hexdigest()
    info = encode({"version":version,"sha256":checksum,"module":module})
    require(len(info)<=1<<20, "server declaration exceeds 1 MiB")
    files = {f"client/mods/{name}.jar":client, f"server/plugins/ts_{name}.dll":server,
             f"server/plugins/ts_{name}.json":info}
    if (dest/"datapack").is_dir():
        pack_files=tree(dest/"datapack")
        require("pack.mcmeta" in pack_files, "missing datapack/pack.mcmeta")
        files.update({f"world/datapacks/{name}/{k}":v for k,v in pack_files.items()})
    output = dest/"target"/("twinstar-trace" if trace else "twinstar")/name
    if output.exists():
        actual={f.relative_to(output).as_posix() for f in output.rglob("*") if f.is_file()}
        stale=actual-files.keys()-{"files.json"}
        require(not stale,f"stale files under {output}, move them before pairing: {sorted(stale)[:3]}")
    for k, data in files.items():
        write(output/k, data)
    write(output/"files.json", encode({k:sha256(data).hexdigest() for k,data in files.items()}))
    print("Built", name, "wire", module["wire"], "items", len(module["items"]), "in", output)
    return output


def read_release(root, diagnostics=None):
    index=root/"files.json"
    require(index.is_file(), "missing files.json; point to target/twinstar/<id>")
    hashes=decode(index.read_bytes())
    require(isinstance(hashes,dict), "invalid files.json")
    actual={p.relative_to(root).as_posix() for p in root.rglob("*") if p.is_file() and p!=index}
    require(actual==hashes.keys(), f"missing or unlisted files: {sorted(actual^hashes.keys())[:4]}")
    for name in sorted(actual):
        with (root/name).open("rb") as f:
            require(file_digest(f,"sha256").hexdigest()==hashes[name], f"digest mismatch: {name}")
    sides=[k for k in actual if re.fullmatch(r"server/plugins/ts_[^/]+\.json",k)]
    require(len(sides)==1, "expected one author declaration in server/plugins")
    raw=(root/sides[0]).read_bytes()
    require(len(raw)<=1<<20,"server declaration exceeds 1 MiB")
    side=decode(raw)
    require(isinstance(side,dict) and set(side)=={"module","version","sha256"},"bad server declaration")
    module=side["module"]
    name=validate(module)
    client=f"client/mods/{name}.jar"
    server=f"server/plugins/ts_{name}.dll"
    metadata=f"server/plugins/ts_{name}.json"
    required={client,server,metadata}
    require(required<=actual, f"missing paired files: {sorted(required-actual)}")
    extra=actual-required
    prefix=f"world/datapacks/{name}/"
    require(not extra or (prefix+"pack.mcmeta" in extra and all(f.startswith(prefix) for f in extra)),
            f"unexpected files or missing {prefix}pack.mcmeta")
    require(side["sha256"]==hashes[server], "DLL differs from its declaration")
    binary=(root/server).read_bytes()
    verify_pair(module,side["version"],(root/client).read_bytes(),binary)
    if diagnostics is not None:
        from event_trace import MARKER
        if MARKER.encode() in binary:
            diagnostics.append(dict(module=name,path=server,reason="event trace marker in DLL; use a normal build for distribution"))
    return module


def plan(modules):
    by_id={}
    items=blocks=states=0
    for m in modules:
        name=validate(m)
        require(name not in by_id, f"duplicate module {name}")
        by_id[name]=m
        items+=len(m["items"])
        for spec in m.get("blocks",{}).values():
            blocks+=1
            states+=count_states(spec)
        for row in m["items"]:
            if "block" in row:
                blocks+=1
                states+=count_states(row["block"])
    keys = {row["key"] for module in by_id.values() for row in module["items"]}
    for module in by_id.values():
        for row in module["items"]:
            target = row.get("craft_remainder")
            if target and not target.startswith("minecraft:"):
                require(target in keys, f"unknown crafting remainder for {row['key']}: {target}")
    effects=sum(len(m.get("effects",{})) for m in by_id.values())
    require(effects<=EFFECT_LIMIT, f"effect capacity exceeded: {effects}/{EFFECT_LIMIT}")
    require(items<=ITEM_LIMIT, f"item capacity exceeded: {items}/{ITEM_LIMIT}")
    require(states<=STATE_LIMIT, f"state capacity exceeded: {states}/{STATE_LIMIT}")
    graph=TopologicalSorter()
    for name in sorted(by_id):
        deps=by_id[name]["requires"]
        for dep in deps:
            key=dep["id"]
            require(key in by_id and by_id[key]["wire"]==dep["wire"],f"{name} requires {key} wire {dep['wire']}")
        graph.add(name,*sorted(dep["id"] for dep in deps))
    try:
        order=list(graph.static_order())
    except CycleError as e:
        raise ValueError("circular dependencies: "+" -> ".join(e.args[1])) from e
    result=dict(order=order,items=items,blocks=blocks,states=states)
    defaults=[row["components"] for m in by_id.values() for row in m["items"] if row.get("components")]
    if defaults:
        result["items_with_defaults"]=len(defaults)
        result["component_values"]=sum(map(len,defaults))
    return result


def pack_warnings(packs):
    results = []
    shared = {}
    types = {
        "crafting_shaped", "crafting_shapeless", "crafting_transmute", "crafting_dye",
        "crafting_decorated_pot", "crafting_imbue", "stonecutting", "smithing_transform",
        "smelting", "blasting", "smoking", "campfire_cooking",
    }
    for name, base in sorted(packs.items()):
        data = base/"world/datapacks"/name/"data"
        for path in sorted(data.rglob("*.json")):
            rel = path.relative_to(data).as_posix()
            parts = rel.split("/")
            if len(parts)<3 or parts[1] not in ("recipe","loot_table","tags"):
                continue
            entry = dict(module=name, path=rel)
            shared.setdefault(rel,[]).append(name)
            try:
                body = decode(path.read_bytes())
                require(isinstance(body,dict), "expected JSON object")
            except (ValueError,RecursionError) as exc:
                results.append(entry | dict(reason=f"check data pack JSON ({exc})"))
                continue
            if parts[1]=="tags" and body.get("replace") is True:
                results.append(entry | dict(reason="check pack order because this tag uses replace=true"))
            if parts[1]!="recipe":
                continue
            result = body.get("result")
            kind = body.get("type")
            if (isinstance(kind,str) and kind.removeprefix("minecraft:") in types
                    and isinstance(result,dict) and result.get("components")):
                results.append(entry | dict(reason="this Pumpkin recipe reader ignores result.components"))
    for path,names in sorted(shared.items()):
        if len(names)>1 and path.split("/")[1]!="tags":
            results.append(dict(modules=names,path=path,reason="check pack order for this overlapping data pack resource"))
    return results


def check(releases,against=None):
    modules=[]
    packs={}
    diagnostics=[]
    for root in releases:
        try:
            modules.append(read_release(root,diagnostics))
            packs[modules[-1]['id']]=root
        except (OSError,ValueError,BadZipFile,KeyError,TypeError,AttributeError) as e:
            raise ValueError(f"{root}: {e}") from e
    result=plan(modules)
    warnings=pack_warnings(packs)+sorted(diagnostics,key=lambda row:row["module"])
    if warnings:
        result['warnings']=warnings
    if against is not None:
        from world_check import compare
        try:
            result["world_ledger"]=compare(against,modules,decode)
        except (OSError,ValueError,TypeError,KeyError,AttributeError,IndexError,RecursionError) as e:
            raise ValueError(f"{against}: {e}") from e
    return result


def assemble(dest, releases, world, against=None):
    """Package verified author files only, without touching an installation or its saves."""
    require(world and not re.search(r'[<>:"/\\|?*\x00-\x1f]',world)
            and not world.endswith((" ",".")) and world.casefold()!="plugins",
            "use a single world directory name")
    dest=dest.resolve()
    require(not dest.exists(), f"destination already exists: {dest}")
    roots=[p.resolve() for p in releases]
    require(all(not dest.is_relative_to(p) for p in roots),"output inside an author release")
    if against is not None:
        require(not dest.is_relative_to(against.resolve()),"output inside the world being checked")
    report=check(roots,against)
    archives={"client":{}, "server":{}}
    names={"client":set(),"server":set()}
    sources={}
    for p in roots:
        index=(p/"files.json").read_bytes()
        hashes=decode(index)
        for path,digest in hashes.items():
            side, rel=path.split("/",1)
            if side=="world":
                side,rel="server",world+"/"+rel
            require(rel.casefold() not in names[side],f"duplicate destination: {rel}")
            names[side].add(rel.casefold())
            data=(p/path).read_bytes()
            require(sha256(data).hexdigest()==digest,f"file changed during assembly: {path}")
            archives[side][rel]=data
            if side=="client":
                sources[Path(rel).stem]=sha256(index).hexdigest()
    dest.parent.mkdir(parents=True,exist_ok=True)
    report.update(world=world,authors=sources,archives={})
    with tempfile.TemporaryDirectory(dir=dest.parent) as tmp:
        output=Path(tmp)/"assembly"
        for side,files in archives.items():
            payload=jar(files)
            filename=side+".zip"
            write(output/filename,payload)
            report["archives"][filename]=dict(sha256=sha256(payload).hexdigest(),files=sorted(files))
        write(output/"assembly.json",encode(report))
        output.rename(dest)
    return report


def environments(settings=None):
    location = Path(settings or os.environ.get("TWINSTAR_PATHS") or KIT/"paths.json").resolve()
    config=decode(location.read_bytes())
    require(isinstance(config,dict),"invalid paths file")
    def path(value):
        require(isinstance(value,str) and value.strip(),"invalid dependency path")
        return (location.parent/value).resolve()
    if "java" in config:
        require(isinstance(config["java"],dict),"invalid JAR index")
        roots={name:path(value) for name,value in config["java"].items()}
    else:
        roots=[path(config.get(name)) for name in ("libraries","loader")]
    env = os.environ.copy()
    if os.name == "nt":
        import ctypes
        ctypes.windll.kernel32.SetErrorMode(0x8003)
        compiler = Path.home() / ".rustup/toolchains/stable-x86_64-pc-windows-msvc/bin"
        if not shutil.which("cargo") and compiler.is_dir():
            env["PATH"] = str(compiler) + os.pathsep + env["PATH"]
    env.update(CARGO_HOME=env.get("TWINSTAR_CARGO_HOME") or str(path(config.get("cargo_home"))),
               CARGO_NET_OFFLINE="true", CARGO_BUILD_JOBS="4", CARGO_INCREMENTAL="0")
    return roots, env


def rust(dest, env, diagnostic=None, *, refresh_lock=False):
    path = dest / "server"
    env["CARGO_TARGET_DIR"] = str(dest / "target" / ("rust-trace" if diagnostic else "rust"))
    project = tomllib.loads((path/"Cargo.toml").read_text("utf8"))
    cargo = shutil.which("cargo", path=env["PATH"])
    require(cargo, "cargo missing")
    flags = [cargo, "rustc", "--release", "--offline", "--lib", "--message-format=json-render-diagnostics"]
    locked=not refresh_lock and (path/"Cargo.lock").exists()
    if diagnostic:
        from event_trace import require_matching_api
        require_matching_api(KIT,cargo,path,env,locked)
        flags += ["--config","paths=["+json.dumps(diagnostic.as_posix(),ensure_ascii=False)+"]"]
    if locked:
        flags.append("--locked")
    if os.name == "nt":
        flags += ["--", "-Clink-arg=/Brepro", "-Clink-arg=/DEBUG:NONE", "-Clink-arg=/INCREMENTAL:NO"]
    build = subprocess.run(flags, cwd=path, env=env, stdout=subprocess.PIPE)
    if build.returncode:
        hint=(" If Cargo requires changing the existing lock after a dependency change, "
              "review it first and use build --refresh-lock to allow offline updates.") if "--locked" in flags else ""
        raise ValueError("Cargo build failed."+hint)
    outputs = []
    apis = set()
    for line in build.stdout.splitlines():
        row = json.loads(line)
        if row.get("reason") != "compiler-artifact":
            continue
        if diagnostic and row["target"]["name"]=="pumpkin_plugin_api":
            apis.add(Path(row["manifest_path"]).resolve().parent)
        if "cdylib" in row["target"]["crate_types"]:
            if Path(row["manifest_path"]).resolve() == (path/"Cargo.toml").resolve():
                outputs.extend(Path(f) for f in row["filenames"] if f.endswith(".dll"))
    require(not diagnostic or apis=={diagnostic},"event trace did not use the temporary SDK")
    require(len(outputs)==1, "expected one Windows cdylib from the project")
    return project["package"]["version"], outputs[0].read_bytes()


def build(dest, module, trace=False, *, refresh_lock=False, settings=None):
    roots, env = environments(settings)
    require(os.name == "nt", "this kit targets Windows x64")
    classes_root = dest / "target"
    classes_root.mkdir(exist_ok=True)
    source = dest / "client"
    with tempfile.TemporaryDirectory(dir=classes_root) as tmp:
        work = Path(tmp)
        cp = dependencies(decode((KIT / "java-deps.json").read_bytes()), roots, work)
        views = work / "fabric-compile"
        subprocess.run(["java", "-Djava.awt.headless=true", "-classpath", os.pathsep.join(map(str, cp)),
                        KIT / "FabricClasspath.java", views], check=True, cwd=work)
        cp = [views, *cp, KIT/"twinstar.jar", *sorted((source/"libs").glob("*.jar"))]
        compile_java(source/"src", work/"classes", cp)
        files = tree(source/"resources", work/"classes")
        require("twinstar.json" not in files, "only the project root defines twinstar.json")
        files["twinstar.json"] = encode(module)
        client = jar(files)
    if trace:
        from event_trace import trace_api
        with trace_api(KIT,classes_root,module["id"]) as api:
            version, server = rust(dest, env, api, refresh_lock=refresh_lock)
        print("Diagnostic build only. Install this pair in a test server and collect INFO logs.")
    else:
        version, server = rust(dest, env, refresh_lock=refresh_lock)
    return pack(dest, module, version, client, server, trace=trace)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    commands = p.add_subparsers(dest="cmd", required=True)
    create = commands.add_parser("new")
    examples = create.add_mutually_exclusive_group()
    examples.add_argument("--routed",action="store_true",help="use the shared Play listener")
    examples.add_argument("--block",action="store_true",help="use the two-state full cube example")
    create.add_argument("name")
    create.add_argument("project", type=Path)
    settings=commands.add_parser("configure",help="locate matching JARs in selected local folders and files")
    settings.add_argument("output",type=Path,metavar="PATHS.json")
    settings.add_argument("libraries",nargs="+",type=Path,metavar="DIRECTORY_OR_JAR")
    settings.add_argument("--cargo-home",type=Path,help="path to a populated offline Cargo cache")
    compile_pair=commands.add_parser("build")
    compile_pair.add_argument("--paths",type=Path,help="use paths from configure instead of the SDK defaults")
    compile_pair.add_argument("project",type=Path)
    compile_pair.add_argument("--refresh-lock",action="store_true",
                              help="allow Cargo to update server/Cargo.lock offline after dependency changes")
    compile_pair.add_argument("--trace-events",action="store_true",
                              help="put a development pair with WIT event tracing under target/twinstar-trace")
    commands.add_parser("events",help="explain typed registrations from diagnostic logs").add_argument(
        "logs",nargs="+",type=Path)
    pair = commands.add_parser("pair")
    pair.add_argument("project", type=Path)
    pair.add_argument("jar", type=Path)
    pair.add_argument("dll", type=Path)
    pair.add_argument("version")
    inspect = commands.add_parser("check", help="check one or more release directories without running them")
    inspect.add_argument("releases", nargs="+", type=Path)
    bundle = commands.add_parser("assemble", help="check and split author releases into client.zip and server.zip")
    bundle.add_argument("destination", type=Path)
    bundle.add_argument("releases", nargs="+", type=Path)
    bundle.add_argument("--world", default="twinstar-world")
    for command in (inspect,bundle):
        command.add_argument("--against",type=Path,metavar="WORLD_DIR",
                             help="compare a stopped world's TwinStar ledger without modifying it")
    args = p.parse_args()
    if args.cmd in ("check","assemble","events","configure"):
        try:
            if args.cmd=="configure":
                from local_deps import configure
                result=configure(decode((KIT/"java-deps.json").read_bytes()),args.output,
                                 args.libraries,args.cargo_home)
            elif args.cmd=="events":
                from event_trace import summarize
                result=summarize(args.logs)
            elif args.cmd=="check":
                result=check(args.releases,args.against)
            else:
                result=assemble(args.destination,args.releases,args.world,args.against)
        except (ValueError,OSError) as exc:
            p.error(str(exc))
        print(json.dumps(result, ensure_ascii=False, indent=2))
        return
    dest = args.project.resolve()
    if args.cmd=="new":
        return new(dest, args.name, args.block, args.routed)
    module = decode((dest/"twinstar.json").read_bytes())
    validate(module)
    if args.cmd=="build":
        try:
            return build(dest, module, args.trace_events, refresh_lock=args.refresh_lock, settings=args.paths)
        except (ValueError,OSError) as exc:
            p.error(str(exc))
    return pack(dest, module, args.version, args.jar.read_bytes(), args.dll.read_bytes())


if __name__=="__main__":
    main()
