"""Offline Fabric compilation and deterministic packaging."""
from hashlib import file_digest, sha256
import io
import os
from pathlib import Path
import subprocess
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo


def require(value, message):
    if not value:
        raise ValueError(message)


def write(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    if not path.exists() or path.read_bytes() != data:
        path.write_bytes(data)


def dependencies(lock, roots, scratch):
    files = []
    for name, digest in lock.items():
        path = roots.get(name) if isinstance(roots,dict) else next(
            (f/name for f in roots if (f/name).is_file()), None)
        require(path and path.is_file(),f"missing {name}; configure local paths or check the SDK cache")
        with path.open("rb") as f:
            require(file_digest(f,"sha256").hexdigest()==digest,f"mismatched {name}")
        files.append(path)
        if name.startswith("fabric-api-"):
            with ZipFile(path) as archive:
                for n in sorted(archive.namelist()):
                    if n.startswith("META-INF/jars/") and n.endswith(".jar"):
                        out = scratch / "api" / Path(n).name
                        write(out, archive.read(n))
                        files.append(out)
    return files


def compile_java(sources, classes, deps):
    classes.mkdir(exist_ok=False, parents=True)
    paths = sorted(sources.rglob("*.java"))
    if paths:
        proc = ["javac", "-J-Duser.language=en", "-proc:none", "--release", "25", "-encoding", "UTF-8",
                "-classpath", os.pathsep.join(map(str, deps)), "-d", classes, *paths]
        subprocess.run(proc, cwd=classes.parent, check=True)


def tree(*dirs):
    files = {}
    for root in dirs:
        for f in sorted(root.rglob("*")):
            if f.is_file():
                key = f.relative_to(root).as_posix()
                require(key not in files and f.resolve().is_relative_to(root.resolve()), f"duplicate or invalid {key}")
                files[key] = f.read_bytes()
    return files


def jar(files):
    result = io.BytesIO()
    with ZipFile(result, mode="w") as archive:
        for filename, data in sorted(files.items()):
            info = ZipInfo(filename, (2026, 12, 30, 0, 0, 0))
            info.create_system = 0
            archive.writestr(info, data, compress_type=ZIP_DEFLATED, compresslevel=6)
    return result.getvalue()
