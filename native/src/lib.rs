use pumpkin_plugin_api::{
    Plugin, PluginMetadata, Result, host::item_stack::ItemStack, register_plugin,
};
use serde::Deserialize;
use sha2::{Digest, Sha256};
use std::{collections::BTreeMap, fmt::Write as _, sync::OnceLock};

#[derive(Deserialize)]
struct Boot {
    base: u16,
    blocks: String,
    entities: Option<String>,
    menus: Option<String>,
    block_count: u32,
    state_count: u32,
    registry: String,
    modules: Vec<Module>,
}

#[derive(Deserialize)]
struct Module {
    id: String,
    wire: u16,
    items: Vec<Definition>,
    #[serde(default)]
    blocks: BTreeMap<String, BlockSpec>,
}

#[derive(Deserialize)]
struct Definition {
    key: String,
    stack: u8,
    block: Option<BlockSpec>,
}

#[derive(Deserialize)]
struct BlockSpec {
    properties: Vec<Axis>,
}

#[derive(Deserialize)]
struct Axis {
    name: String,
    values: Vec<String>,
    default: String,
}

fn verify_blocks(boot: &Boot) -> Result<()> {
    use pumpkin_plugin_api::host::world;
    if world::get_block_count() != boot.block_count
        || world::get_block_state_count() != boot.state_count
    {
        return Err("host block counts differ".into());
    }
    let mut entries = boot
        .modules
        .iter()
        .flat_map(|m| &m.items)
        .collect::<Vec<_>>();
    entries.sort_unstable_by_key(|row| row.key.as_str());
    let paired = entries.into_iter().enumerate().filter_map(|(offset, row)| {
        Some((
            &row.key,
            row.block.as_ref()?,
            usize::from(boot.base) + offset,
        ))
    });
    let standalone = boot
        .modules
        .iter()
        .flat_map(|m| &m.blocks)
        .map(|(key, spec)| (key, spec, 0));
    for (key, spec, expected_item) in paired.chain(standalone) {
        let block = world::get_block_by_name(key).ok_or_else(|| format!("missing block {key}"))?;
        let count = spec
            .properties
            .iter()
            .try_fold(1usize, |n, p| n.checked_mul(p.values.len()));
        let mut expected = spec
            .properties
            .iter()
            .map(|p| (p.name.clone(), p.default.clone()))
            .collect::<Vec<_>>();
        expected.sort_unstable();
        let mut actual = world::get_block_properties(block.default_state_id);
        actual.sort_unstable();
        if block.name != *key
            || usize::from(block.item_id) != expected_item
            || Some(block.state_ids.len()) != count
            || expected != actual
            || !block.state_ids.contains(&block.default_state_id)
        {
            return Err(format!("host block binding differs for {key}"));
        }
    }
    Ok(())
}

#[derive(Deserialize, PartialEq, Debug)]
#[serde(deny_unknown_fields)]
struct Observed {
    id: String,
    wire: u16,
    items: Vec<(String, u16, u8)>,
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Report {
    api: u8,
    blocks: Option<String>,
    entities: Option<String>,
    menus: Option<String>,
    registry: String,
    modules: Option<Vec<Observed>>,
    summary: Option<String>,
    offers: Option<Vec<(String, u16)>>,
}

struct Gate {
    blocks: String,
    entities: Option<String>,
    menus: Option<String>,
    registry: String,
    modules: BTreeMap<String, Observed>,
    summary: String,
}

fn digest(modules: &BTreeMap<String, Observed>) -> String {
    let mut data = String::from("TwinStar/1\n");
    for m in modules.values() {
        writeln!(data, "M {} {}", m.id, m.wire).unwrap();
        for (key, id, stack) in &m.items {
            writeln!(data, "I {key} {id} {stack}").unwrap();
        }
    }
    format!("{:x}", Sha256::digest(data.as_bytes()))
}

impl Gate {
    fn from_boot(boot: Boot) -> Result<Self> {
        let mut keys = BTreeMap::new();
        for m in &boot.modules {
            for entry in &m.items {
                if keys.insert(entry.key.as_str(), 0).is_some() {
                    return Err(format!("duplicate item {}", entry.key));
                }
            }
        }
        for (index, id) in keys.values_mut().enumerate() {
            *id =
                u16::try_from(usize::from(boot.base) + index).map_err(|_| "item limit exceeded")?;
        }
        let mut modules = BTreeMap::new();
        for m in &boot.modules {
            let mut items: Vec<_> = m
                .items
                .iter()
                .map(|i| (i.key.clone(), keys[i.key.as_str()], i.stack))
                .collect();
            items.sort_unstable();
            let observed = Observed {
                id: m.id.clone(),
                wire: m.wire,
                items,
            };
            if modules.insert(m.id.clone(), observed).is_some() {
                return Err(format!("duplicate module {}", m.id));
            }
        }
        let summary = digest(&modules);
        Ok(Self {
            registry: boot.registry,
            blocks: boot.blocks,
            entities: boot.entities,
            menus: boot.menus,
            modules,
            summary,
        })
    }

    async fn verify_host(&self) -> Result<()> {
        for module in self.modules.values() {
            for (key, _, stack) in &module.items {
                let item = ItemStack::new(key, 1);
                if item.get_registry_key().await != *key || item.get_max_count().await != *stack {
                    return Err(format!("host lookup failed for {key}"));
                }
            }
        }
        Ok(())
    }

    fn check_offers(&self, offers: impl IntoIterator<Item = (String, u16)>) -> Result<()> {
        let mut seen = std::collections::BTreeSet::new();
        for (id, wire) in offers {
            let Some(expected) = self.modules.get(&id) else {
                return Err(format!("server has no module {}", short(&id)));
            };
            if expected.wire != wire {
                return Err(format!(
                    "module {id} needs wire {} (client {wire})",
                    expected.wire
                ));
            }
            if !seen.insert(id) {
                return Err("duplicate client module".into());
            }
        }
        if let Some(id) = self.modules.keys().find(|id| !seen.contains(*id)) {
            return Err(format!("missing client module {id}"));
        }
        Ok(())
    }

    fn check(&self, bytes: &[u8]) -> Result<Vec<u8>> {
        if bytes.len() > 30_000 {
            return Err("excess configuration data".into());
        }
        let r: Report = serde_json::from_slice(bytes).map_err(|_| "invalid TwinStar report")?;
        if r.api != 2 {
            return Err("update twinstar.jar (API 2 required)".into());
        }
        let blocks = r
            .blocks
            .as_deref()
            .ok_or("invalid TwinStar report: missing block registry")?;
        match (r.modules, r.summary, r.offers) {
            (Some(ms), None, None) => {
                self.check_offers(ms.iter().map(|m| (m.id.clone(), m.wire)))?;
                for mut m in ms {
                    m.items.sort_unstable();
                    let expected = &self.modules[&m.id];
                    if m.items != expected.items {
                        let key = expected
                            .items
                            .iter()
                            .zip(&m.items)
                            .find(|(a, b)| a != b)
                            .map_or(m.id.as_str(), |(a, _)| a.0.as_str());
                        return Err(format!("item key, raw ID or stack limit differs for {key}"));
                    }
                }
            }
            (None, Some(hash), offers) => {
                if let Some(pairs) = offers {
                    self.check_offers(pairs)?;
                }
                if hash != self.summary {
                    return Err("module list, wire or item mismatch".into());
                }
            }
            _ => return Err("ambiguous module report".into()),
        }
        if r.registry != self.registry {
            return Err(
                "item numbering differs or default components disagree, check both installations"
                    .into(),
            );
        }
        if blocks != self.blocks {
            return Err("block identity, binding, default or states differ".into());
        }
        if r.entities != self.entities {
            return Err("entity identity, dimensions, attributes or tracking differ".into());
        }
        if r.menus != self.menus {
            return Err("menu identity or slot count differs".into());
        }
        Ok(b"ok/1".to_vec())
    }
}

fn short(s: &str) -> String {
    s.chars()
        .take(56)
        .filter(|c| c.is_ascii_alphanumeric() || matches!(c, '-' | '_'))
        .collect()
}

mod routing;

struct TwinStar {
    gate: OnceLock<Gate>,
    play: routing::Registration,
}

impl Plugin for TwinStar {
    fn new() -> Self {
        Self {
            gate: OnceLock::new(),
            play: routing::Registration::default(),
        }
    }

    fn metadata(&self) -> PluginMetadata {
        PluginMetadata {
            name: "twinstar".into(),
            version: env!("CARGO_PKG_VERSION").into(),
            authors: vec!["TwinStar".into()],
            description: "TwinStar registry agreement".into(),
            dependencies: vec![],
            permissions: vec![],
        }
    }

    async fn on_load(&self, ctx: pumpkin_plugin_api::Context) -> Result<()> {
        self.play.start(ctx)
    }

    async fn on_unload(&self, _: pumpkin_plugin_api::Context) -> Result<()> {
        self.play.close();
        Ok(())
    }

    async fn handle_ipc_message(&self, sender: String, data: Vec<u8>) -> Result<Vec<u8>> {
        if sender != "pumpkin" {
            return self.play.register(sender, &data);
        }
        match data.split_first() {
            Some((b'B', payload)) => {
                let boot: Boot =
                    serde_json::from_slice(payload).map_err(|_| "invalid host contract")?;
                verify_blocks(&boot)?;
                let gate = Gate::from_boot(boot)?;
                gate.verify_host().await?;
                tracing::info!(
                    "TWINSTAR_REGISTRY {} {} {}",
                    gate.registry,
                    gate.summary,
                    gate.blocks
                );
                self.play.activate(&gate)?;
                let ready = if gate.menus.is_some() {
                    b"ready/3"
                } else {
                    b"ready/2"
                };
                self.gate.set(gate).map_err(|_| "already active")?;
                Ok(ready.to_vec())
            }
            Some((b'C', payload)) => self.gate.get().ok_or("not active")?.check(payload),
            _ => Err("unknown lifecycle request".into()),
        }
    }
}

register_plugin!(TwinStar);

#[cfg(test)]
mod tests;
