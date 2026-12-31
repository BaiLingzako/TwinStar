"""Make a local SDK with the matching plugin API, without the server workspace."""
from pathlib import Path
import json
import os
import sys
import tomllib

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
from client import OUT, BIN, PROJECT, ROOT, ROOTS, classpath, jar, sha256, tree, write


def optional_sources(root):
    crates = ("pumpkin-nbt", "pumpkin-codecs", "pumpkin-worldgen-api", "pumpkin-worldgen-math")
    files = {"optional/LICENSE": (root / "LICENSE").read_bytes()}
    deps = set()
    for name in crates:
        rel = "crates/" + name + "/"
        src = root / rel
        manifest = (src / "Cargo.toml").read_bytes()
        files["optional/" + rel + "Cargo.toml"] = manifest
        spec = tomllib.loads(manifest.decode())
        for section in ("dependencies", "dev-dependencies"):
            deps.update(spec.get(section, {}))
        for directory in ("src", "benches", "include"):
            for key, data in tree(src / directory).items():
                files["optional/" + rel + directory + "/" + key] = data
    base = tomllib.loads((root / "Cargo.toml").read_text("utf8"))["workspace"]
    rows = ['[workspace]', 'resolver = "3"', 'members = ["crates/*"]', '[workspace.lints.rust]',
            '[workspace.package]']
    for key in ("version", "edition", "rust-version", "license"):
        rows.append(key + " = " + json.dumps(base["package"][key]))
    rows.append("[workspace.dependencies]")
    for name in sorted(deps):
        values = base["dependencies"][name]
        body = ", ".join(k + " = " + json.dumps(v) for k, v in values.items())
        rows.append(name + " = { " + body + " }")
    files["optional/Cargo.toml"] = ("\n".join(rows) + "\n").encode()
    return files


def relative(path, dest):
    try:
        return Path(os.path.relpath(path, dest)).as_posix()
    except ValueError:
        return path.resolve().as_posix()


def contents(dest):
    host = PROJECT.parent / "Pumpkin-TwinStar"
    source = host / "crates/pumpkin-plugin-api"
    files = tree(PROJECT / "kit")
    files["LICENSE"] = (PROJECT / "LICENSE").read_bytes()
    files.update(optional_sources(host))
    for name in ("src", "wit"):
        for key, data in tree(source/name).items():
            files["pumpkin-plugin-api/" + name + "/" + key] = data
    for name in ("LICENSE-APACHE", "LICENSE-MIT"):
        files["pumpkin-plugin-api/"+name] = (source / name).read_bytes()
    wit = files.get("pumpkin-plugin-api/wit/plugin.wit", b"")
    if not all(name in wit for name in (b"set-block-state-if:", b"take-block-ticks:",
                                         b"open-block-menu:", b"take-completed-item-uses:")):
        raise ValueError("build the matching TwinStar host first")
    files["twinstar.jar"] = OUT.read_bytes()
    paths = {k: relative(v, dest) for k, v in {
        "libraries":ROOTS[0],"loader":ROOTS[0],"cargo_home":Path(os.environ.get("CARGO_HOME", Path.home()/".cargo")),
    }.items()}
    for k,v in {"paths.json": paths, "java-deps.json": classpath()}.items():
        files[k] = (json.dumps(v, indent=2, sort_keys=True) + "\n").encode()
    return files


def export(dest):
    files = contents(dest)
    for k,v in files.items():
        write(dest/k,v)
    if tree(dest) != files:
        raise ValueError("unlisted SDK files")
    print("SDK",dest,len(files),sha256(jar(files)).hexdigest())
    return files


if __name__=="__main__":
    export(BIN / "sdk")
