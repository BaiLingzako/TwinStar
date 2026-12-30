"""Development-only tracing of typed WIT event registrations on the pinned Pumpkin API."""
from collections import Counter
from contextlib import contextmanager
import json
from pathlib import Path
import re
import shutil
import subprocess
import tempfile

from java_build import require

MARKER="TWINSTAR_LISTEN/1 "
EFFECTS={
    "entity_grouping":frozenset("""
        EntityTargetEvent EntityBreedEvent PigZombieAngerEvent EntityToggleSitEvent
        EntityBlockFormEvent EntityChangeBlockEvent StriderTemperatureChangeEvent
        EntityPoseChangeEvent EntitySpawnEvent GenericGameEvent PacketSentEvent
        VehicleUpdateEvent EntityMountEvent VehicleEnterEvent
    """.split()),
    "passive_block_writes":frozenset(["BlockPhysicsEvent"]),
    "creaking":frozenset(["EntityDamageEvent","EntityDamageByEntityEvent","EntityDamageByBlockEvent"]),
}


def require_matching_api(kit,cargo,project,env,locked):
    cmd=[cargo,"metadata","--format-version=1","--offline","--filter-platform","x86_64-pc-windows-msvc"]
    if locked:
        cmd.append("--locked")
    meta=subprocess.run(cmd,cwd=project,env=env,stdout=subprocess.PIPE)
    require(not meta.returncode,"check Cargo dependencies and the lock file before tracing events")
    apis={Path(dep["manifest_path"]).resolve().parent for dep in json.loads(meta.stdout)["packages"]
          if dep["name"]=="pumpkin-plugin-api"}
    require(apis=={(kit/"pumpkin-plugin-api").resolve()},
            "event tracing needs this SDK's pumpkin-plugin-api; refusing to replace a different dependency")


def effect(event):
    return next((k for k,v in EFFECTS.items() if event in v),"unclassified")


@contextmanager
def trace_api(kit,root,author):
    require(re.fullmatch(r"[a-z][a-z0-9_-]{1,55}",author),"expected an author ID")
    with tempfile.TemporaryDirectory(dir=root) as tmp:
        api=Path(tmp).resolve()/"pumpkin-plugin-api"
        shutil.copytree(kit/"pumpkin-plugin-api",api)
        handlers=api/"src/events.rs"
        dispatch=(api/"src/generated/event_bindings.rs").read_text("utf8").split("extensions {")[0]
        kinds=re.findall(r"^\s*(\w+Event)\s*=>\s*(\w+),",dispatch,re.M)
        available=set(k for k,_ in kinds)
        require(kinds and len(kinds)==dispatch.count("=>") and set().union(*EFFECTS.values())<=available,
                "unsupported SDK event bindings")
        source=handlers.read_text("utf8")
        method="    pub fn register_event_handler<E, H>("
        call="        self.register_event(id, E::EVENT_TYPE, event_priority, blocking);"
        require(source.count(method)==1 and source.count(call)==1,"unsupported SDK event registration")
        names="\n".join(f'        EventType::{tag} => "{key}",' for key,tag in kinds)
        report=(kit/"event_trace.rs.in").read_text("utf8").replace("@NAMES@",names)
        report=report.replace("@AUTHOR@",author).replace("@MARKER@",MARKER)
        source=source.replace(method,"    #[track_caller]\n"+method)
        source=source.replace(call,call+"\n        twinstar_trace(E::EVENT_TYPE, id, blocking);")
        handlers.write_text(source+"\n"+report,"utf8",newline="\n")
        yield api


def observations(path):
    decoder=json.JSONDecoder()
    with path.open("rb") as f:
        bom=f.read(2)
    encoding="utf-16" if bom in (b"\xff\xfe",b"\xfe\xff") else "utf-8-sig"
    with path.open(encoding=encoding,errors="replace") as f:
        for line_no,line in enumerate(f,1):
            _,mark,data=line.partition(MARKER)
            if not mark:
                continue
            try:
                row,_=decoder.raw_decode(data.lstrip())
                author,event,site=row["author"],row["event"],row["file"]
                blocking,number,col,handler=row["blocking"],row["line"],row["column"],row["handler"]
                if (not re.fullmatch(r"[a-z][a-z0-9_-]{1,55}",author) or not re.fullmatch(r"\w+Event",event)
                        or not isinstance(site,str) or not site or type(blocking) is not bool
                        or not all(type(n) is int and n>=0 for n in (number,col,handler))):
                    raise ValueError()
            except (KeyError,ValueError,TypeError,RecursionError) as exc:
                raise ValueError(f"{path}:{line_no} invalid event trace") from exc
            yield author,event,site,number,col,blocking


def summarize(paths):
    seen=Counter(entry for path in paths for entry in observations(path))
    require(seen,"no typed registration traces found; use build --trace-events and collect INFO logs")
    rows=[]
    for (author,event,file,line,col,blocking),count in sorted(seen.items()):
        rows.append(dict(author=author,event=event,file=file,line=line,column=col,
                         blocking=blocking,observations=count,effect=effect(event)))
    return dict(observations=sum(seen.values()),sites=rows)
