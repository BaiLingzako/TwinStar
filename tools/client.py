"""Build and exercise the Fabric prerequisite with the locally cached Minecraft libraries."""
from pathlib import Path
import json
import os
import subprocess
import sys
import tempfile

PROJECT = Path(__file__).resolve().parents[1]
ROOT = PROJECT
sys.path.insert(0, str(PROJECT / "kit"))
from java_build import compile_java, dependencies, jar, tree, write, sha256

ROOTS = [ROOT / ".build/client/deps"]
BIN = ROOT / ".build/twinstar"
CLIENT = PROJECT / "client"
OUT = BIN / "runtime/twinstar.jar"


def classpath():
    locks = [ROOT / "client" / name for name in ("dependencies.json", "probe-dependencies.json")]
    return {k: v["sha256"] for lock in locks for k, v in json.loads(lock.read_bytes()).items()}


def main():
    BIN.mkdir(exist_ok=True, parents=True)
    with tempfile.TemporaryDirectory(dir=BIN, prefix="javac-") as tmp:
        work = Path(tmp)
        deps = dependencies(classpath(), ROOTS, work)
        compile_java(CLIENT / "src", work / "classes", deps)
        files = tree(CLIENT / "resources", work / "classes")
        files["META-INF/LICENSE-TwinStar"] = (PROJECT / "LICENSE").read_bytes()
        files["assets/twinstar/icon.png"] = (ROOT / "brand/TwinStar-Fabric.png").read_bytes()
        data = jar(files)
        pre = work / OUT.name
        write(pre, data)
        if (CLIENT / "tests").is_dir():
            compile_java(CLIENT / "tests", work / "tests", [pre, *deps])
            subprocess.run(["java", "-Djava.awt.headless=true", "-Duser.home="+str(work), "-ea", "-classpath",
                            os.pathsep.join(map(str, [work/"tests", pre, *deps])), "dev.twinstar.core.Verify"],
                            check=True, cwd=work)
        write(OUT, data)
        print("PASS", OUT.name, sha256(data).hexdigest())


if __name__ == "__main__":
    main()
