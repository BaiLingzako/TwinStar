"""Read-only comparison with the registration ledger from a stopped TwinStar world."""
from hashlib import sha256
import json
from java_build import require


def ordered(values):
    return dict(sorted(values.items()))


def block(spec):
    require(isinstance(spec,dict) and {"properties"}<=set(spec)<={"properties","entity","standalone","slots"}
            and isinstance(spec["properties"],list) and type(spec.get("entity",False)) is bool
            and type(spec.get("standalone",False)) is bool,
            "invalid block in world ledger")
    axes=[]
    for prop in spec["properties"]:
        require(isinstance(prop,dict) and set(prop)=={"name","values","default"}
                and isinstance(prop["name"],str) and isinstance(prop["default"],str)
                and isinstance(prop["values"],list) and all(isinstance(v,str) for v in prop["values"]),
                "invalid property in world ledger")
        axes.append(dict(name=prop["name"],values=prop["values"],default=prop["default"]))
    result=dict(properties=axes)
    for flag in ("entity","standalone"):
        if spec.get(flag):
            result[flag]=True
    if spec.get("slots") is not None:
        require(spec.get("entity") and type(spec["slots"]) is int and 1<=spec["slots"]<=256,
                "invalid block inventory capacity")
        result["slots"]=spec["slots"]
    return result


def ledger(schemas, items, components, blocks, entities=None, effects=None):
    record=dict(format=1,schemas=ordered(schemas),items=ordered(items))
    if components:
        record["components"]={k:ordered(v) for k,v in sorted(components.items())}
    if blocks:
        record["blocks"]={k:block(v) for k,v in sorted(blocks.items())}
    if entities:
        record["entities"]=ordered(entities)
    if effects:
        record["effects"]=sorted(effects)
    return record


def declared(modules):
    schemas={m["id"]:m["storage"] for m in modules}
    items,components,blocks={},{},{}
    entities={e["key"]:("mob" if e.get("mob",False) else e.get("living",False))
              for m in modules for e in m.get("entities",[])}
    for m in modules:
        for key,spec in m.get("blocks",{}).items():
            axes=sorted(spec["properties"],key=lambda prop:prop["name"])
            blocks[key]=dict(properties=axes,entity=spec.get("entity",False),standalone=True,slots=spec.get("slots"))
        for row in m["items"]:
            key=row["key"]
            items[key]=row["stack"]
            if row.get("components"):
                components[key]=row["components"]
            if "block" in row:
                require(key not in blocks,f"duplicate block {key}")
                axes=sorted(row["block"]["properties"],key=lambda prop:prop["name"])
                blocks[key]=dict(properties=axes,entity=row["block"].get("entity",False),slots=row["block"].get("slots"))
    effects={key for m in modules for key in m.get("effects",{})}
    return ledger(schemas,items,components,blocks,entities,effects)


def digest(previous,record):
    raw=json.dumps([previous,record],separators=(",",":"),ensure_ascii=False,allow_nan=False)
    return sha256(raw.encode()).hexdigest()


def read(path,decode):
    data=decode(path.read_bytes())
    require(isinstance(data,dict) and {"ledger","digest"}<=set(data)<={"ledger","digest","previous"},
            f"invalid world record in {path.name}")
    raw=data["ledger"]
    require(isinstance(raw,dict) and type(raw.get("format")) is int and raw["format"]==1
            and {"format","schemas","items"}<=set(raw)<={"format","schemas","items","components","blocks","entities","effects"},
            f"unsupported world ledger in {path.name}")
    previous=data.get("previous")
    require(previous is None or isinstance(previous,str),"invalid preceding digest")
    for field,limit in (("schemas",65535),("items",255)):
        require(isinstance(raw[field],dict) and all(type(n) is int and 0<=n<=limit
                for n in raw[field].values()),f"invalid {field} in {path.name}")
    components,blocks=raw.get("components",{}),raw.get("blocks",{})
    require(isinstance(components,dict) and all(isinstance(row,dict)
            and all(isinstance(v,str) for v in row.values()) for row in components.values()),
            f"invalid components in {path.name}")
    require(isinstance(blocks,dict),f"invalid blocks in {path.name}")
    entities=raw.get("entities",{})
    require(isinstance(entities,dict) and all(type(v) is bool or v=="mob" for v in entities.values()),
            f"invalid entities in {path.name}")
    effects=raw.get("effects",[])
    require(isinstance(effects,list) and all(isinstance(v,str) for v in effects)
            and len(set(effects))==len(effects),f"invalid effect keys in {path.name}")
    normalized=ledger(raw["schemas"],raw["items"],components,blocks,entities,effects)
    require(digest(previous,normalized)==data["digest"],f"world ledger digest mismatch in {path.name}")
    return normalized,data["digest"]


def compare(folder,modules,decode):
    main=folder/"twinstar.json"
    pending=folder/"twinstar.json.pending"
    require(main.is_file() or pending.is_file(),"expected a world directory with a TwinStar ledger")
    current=declared(modules)
    old,previous=ledger({},{},{},{}),None
    if main.exists():
        old,previous=read(main,decode)
        require((folder/"level.dat").is_file(),"world level.dat is missing")
    issues=[]
    for name,storage in old["schemas"].items():
        if name not in current["schemas"]:
            issues.append(f"missing author {name}")
        elif current["schemas"][name]!=storage:
            issues.append(f"{name} requires storage {storage}")
    for key in sorted(set(old.get("effects",[]))-set(current.get("effects",[]))):
        issues.append(f"missing effect {key}")
    for key,living in old.get("entities",{}).items():
        if current.get("entities",{}).get(key)!=living:
            issues.append(f"missing or changed entity base for {key}")
    for key,spec in old.get("blocks",{}).items():
        if current.get("blocks",{}).get(key)!=spec:
            issues.append(f"changed block binding or state schema for {key}")
    for key,stack in old["items"].items():
        if key not in current["items"]:
            issues.append(f"missing item {key}")
            continue
        if current["items"][key]!=stack:
            issues.append(f"{key} requires stack {stack}")
        binding=current.get("blocks",{}).get(key)
        if key not in old.get("blocks",{}) and binding and not binding.get("standalone"):
            issues.append(f"changed block binding or state schema for {key}")
        a,b=old.get("components",{}).get(key,{}),current.get("components",{}).get(key,{})
        if a!=b:
            names=", ".join(k for k in sorted(a.keys()|b.keys()) if a.get(k)!=b.get(k))
            issues.append(f"changed default components for {key} ({names})")
    state="unchanged" if current==old else "additions"
    if pending.exists():
        _,expected=read(pending,decode)
        if digest(previous,current)!=expected:
            issues.append("incomplete registry change requires exactly the pending schema")
        state="pending"
    if issues:
        extra=f" and {len(issues)-12} more" if len(issues)>12 else ""
        raise ValueError("incompatible world ledger\n"+"\n".join(issues[:12])+extra)
    return dict(state=state,previous=previous,
                added_authors=sorted(current["schemas"].keys()-old["schemas"].keys()),
                added_items=len(current["items"])-len(old["items"]))
