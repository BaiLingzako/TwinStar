//! Checked per-stack components. No registry defaults are changed.
use pumpkin_plugin_api::{
    ItemStack, Result,
    common::{NbtEntry, NbtTag, NbtTree},
    persistent_data::{int_tree, string_tree},
};
use std::collections::{BTreeMap, BTreeSet};

const NODES: usize = 65_536;

fn append(tags: &mut Vec<NbtTag>, tree: NbtTree) -> Result<u32> {
    let len = tree.tags.len();
    if len >= NODES - tags.len() {
        return Err("NBT container exceeds the Pumpkin node limit".into());
    }
    let shifted = |i: u32| -> Result<u32> {
        if i as usize >= len {
            return Err("invalid NBT reference".into());
        }
        Ok(i + tags.len() as u32)
    };
    let root = shifted(tree.root)?;
    let mut children = tree.tags;
    for tag in &mut children {
        match tag {
            NbtTag::Compound(fields) => {
                for field in fields {
                    field.value = shifted(field.value)?;
                }
            }
            NbtTag::ListTag(indices) => {
                for i in indices {
                    *i = shifted(*i)?;
                }
            }
            _ => {}
        }
    }
    tags.extend(children);
    Ok(root)
}

/// Join Pumpkin NBT trees under one compound, preserving tag types and list order.
pub fn compound<'a>(fields: impl IntoIterator<Item = (&'a str, NbtTree)>) -> Result<NbtTree> {
    let mut unique = BTreeSet::new();
    let mut entries = Vec::new();
    let mut tags = Vec::new();
    for (key, tree) in fields {
        if !unique.insert(key) {
            return Err(format!("duplicate NBT key {key}"));
        }
        entries.push(NbtEntry {
            key: key.to_owned(),
            value: append(&mut tags, tree)?,
        });
    }
    let root = tags.len() as u32;
    tags.push(NbtTag::Compound(entries));
    Ok(NbtTree { root, tags })
}

/// Make a homogeneous NBT list from the same trees used by Pumpkin's persistent data API.
pub fn list(entries: impl IntoIterator<Item = NbtTree>) -> Result<NbtTree> {
    let mut kind = None;
    let mut tags = Vec::new();
    let mut children = Vec::new();
    for tree in entries {
        let root = append(&mut tags, tree)?;
        let ty = std::mem::discriminant(&tags[root as usize]);
        if kind.replace(ty).is_some_and(|first| first != ty) {
            return Err("expected a single NBT type in a list".into());
        }
        children.push(root);
    }
    let root = tags.len() as u32;
    tags.push(NbtTag::ListTag(children));
    Ok(NbtTree { root, tags })
}

fn fields(entries: &[NbtEntry]) -> BTreeMap<&str, u32> {
    entries.iter().map(|e| (e.key.as_str(), e.value)).collect()
}

// Compare reachable tags, ignoring arena indices and compound key order.
fn same(a: &NbtTree, b: &NbtTree) -> bool {
    use NbtTag::*;
    let mut pending = vec![(a.root, b.root)];
    let mut left = NODES;
    while let Some((i, j)) = pending.pop() {
        if left == 0 {
            return false;
        }
        left -= 1;
        let (Some(x), Some(y)) = (a.tags.get(i as usize), b.tags.get(j as usize)) else {
            return false;
        };
        let eq = match (x, y) {
            (Byte(x), Byte(y)) => x == y,
            (Short(x), Short(y)) => x == y,
            (Int(x), Int(y)) => x == y,
            (Long(x), Long(y)) => x == y,
            (Float(x), Float(y)) => x.to_bits() == y.to_bits(),
            (Double(x), Double(y)) => x.to_bits() == y.to_bits(),
            (ByteArray(x), ByteArray(y)) => x == y,
            (IntArray(x), IntArray(y)) => x == y,
            (LongArray(x), LongArray(y)) => x == y,
            (StringTag(x), StringTag(y)) => x == y,
            (ListTag(x), ListTag(y)) if x.len() == y.len() && x.len() <= left - pending.len() => {
                pending.extend(x.iter().copied().zip(y.iter().copied()));
                true
            }
            (Compound(x), Compound(y)) if x.len() == y.len() && x.len() <= left - pending.len() => {
                let (l, r) = (fields(x), fields(y));
                if l.len() != x.len() || !l.keys().eq(r.keys()) {
                    return false;
                }
                pending.extend(l.into_values().zip(r.into_values()));
                true
            }
            _ => false,
        };
        if !eq {
            return false;
        }
    }
    true
}

/// A private, immutable source of independent Pumpkin stacks owned by one plugin.
pub struct StackTemplate {
    stack: ItemStack,
    limit: u8,
}

impl StackTemplate {
    /// Require the supplied persistent patch to survive Pumpkin's NBT codec exactly.
    pub async fn from_components<'a>(
        key: &str,
        entries: impl IntoIterator<Item = (&'a str, NbtTree)>,
    ) -> Result<Self> {
        let base = crate::stack(key, 1).await?;
        let limit = base.get_max_count().await;
        let input = compound([
            ("id", string_tree(key)),
            ("count", int_tree(1)),
            ("components", compound(entries)?),
        ])?;
        let stack = ItemStack::from_nbt(&input)
            .ok_or_else(|| format!("Pumpkin rejected components for {key}"))?;
        if stack.get_registry_key().await != key || stack.get_max_count().await != limit {
            return Err(format!(
                "component patch changed identity or stack limit for {key}"
            ));
        }
        let saved = stack.to_nbt().await?.ok_or("empty template")?;
        if !same(&input, &saved) {
            return Err(format!(
                "persistent components changed while encoding {key}"
            ));
        }
        Ok(Self { stack, limit })
    }

    /// Check an existing author-built stack against a save and reload, without modifying it.
    pub async fn capture(input: &ItemStack) -> Result<Self> {
        if input.get_count().await == 0 {
            return Err("empty template".into());
        }
        let one = input.with_count(1).await;
        let data = one.to_nbt().await?.ok_or("empty template")?;
        let stack = ItemStack::from_nbt(&data).ok_or("Pumpkin could not reload the stack")?;
        let limit = stack.get_max_count().await;
        if limit == 0 || !stack.is_similar(one).await {
            return Err("item or components changed during save and reload".into());
        }
        Ok(Self { stack, limit })
    }

    pub async fn create(&self, count: u8) -> Result<ItemStack> {
        if count == 0 || count > self.limit {
            return Err(format!("expected a count in 1..={}", self.limit));
        }
        Ok(self.stack.with_count(count).await)
    }
}
