"""Resolve an offline Java classpath from author-selected files and library roots."""
from hashlib import file_digest
import json
import os
from pathlib import Path

from java_build import require


def relative(path,base):
    try:
        return Path(os.path.relpath(path,base)).as_posix()
    except ValueError:
        return path.as_posix()


def candidates(roots,wanted):
    for source in roots:
        root=source.resolve(strict=True)
        if root.is_file():
            require(root.suffix.casefold()==".jar",f"expected a JAR or a directory: {source}")
            yield root
            continue
        require(root.is_dir(),f"not a library directory: {source}")
        for directory,folders,files in os.walk(root):
            base=Path(directory)
            folders[:]=sorted(name for name in folders if (base/name).resolve()==base/name)
            for name in sorted(files):
                if name.casefold() in wanted:
                    path=(base/name).resolve()
                    if path.is_relative_to(root) and path.is_file():
                        yield path


def configure(lock,output,roots,cargo_home):
    output=output.absolute()
    require(output.suffix.casefold()==".json","choose a JSON file for the dependency paths")
    require(not output.exists(),f"choose a new paths file: {output}")
    cargo_home=(cargo_home or Path(os.environ.get("TWINSTAR_CARGO_HOME")
                                 or os.environ.get("CARGO_HOME") or Path.home()/".cargo")).resolve()
    expected={name.casefold() for name in lock}
    by_digest={}
    for path in candidates(roots,expected):
        with path.open("rb") as f:
            digest=file_digest(f,"sha256").hexdigest()
        by_digest.setdefault(digest,path)
    missing=[name for name,value in lock.items() if value not in by_digest]
    require(not missing,"missing or mismatched JARs, pass renamed files explicitly: "+", ".join(missing))
    libraries={name:relative(by_digest[digest],output.parent) for name,digest in lock.items()}
    content=dict(java=libraries,cargo_home=relative(cargo_home,output.parent))
    output.parent.mkdir(parents=True,exist_ok=True)
    with output.open("x",encoding="utf8",newline="\n") as f:
        json.dump(content,f,indent=2,sort_keys=True,ensure_ascii=False)
        f.write("\n")
    return dict(paths=str(output),verified_jars=len(libraries),cargo_cache_present=(cargo_home/"registry").is_dir())
