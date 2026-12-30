//! Optional typed access to a plain host item and a raw Java Play channel.
use pumpkin_plugin_api::{ItemStack, JavaPlayer, Result};

pub async fn stack(key: &str, count: u8) -> Result<ItemStack> {
    if !key.contains(':') || key.starts_with("minecraft:") || count == 0 {
        return Err(format!("expected a nonempty extension stack: {key}"));
    }
    let item = ItemStack::new(key, count);
    if item.get_registry_key().await != key || item.get_max_count().await < count {
        return Err(format!("unknown key or excess count: {count} x {key}"));
    }
    Ok(item)
}

mod stacks;
pub use stacks::StackTemplate;

pub mod nbt {
    pub use crate::stacks::{compound, list};
}

mod inbox;
pub use inbox::{Delivery, Inbox};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Channel {
    id: &'static str,
    limit: usize,
}

impl Channel {
    #[must_use]
    pub const fn new(id: &'static str, limit: usize) -> Self {
        assert!(limit > 0 && limit <= twinstar_play_ipc::MAX_BODY);
        Self { id, limit }
    }

    #[must_use]
    pub const fn id(self) -> &'static str {
        self.id
    }

    #[must_use]
    pub fn accepts(self, id: &str, data: &[u8]) -> bool {
        self.id == id && data.len() <= self.limit
    }

    pub async fn announce(self, java: &JavaPlayer) {
        java.send_custom_payload("minecraft:register".to_owned(), self.id.as_bytes().to_vec())
            .await;
    }

    pub async fn send(self, java: &JavaPlayer, data: Vec<u8>) -> Result<()> {
        if data.len() > self.limit {
            return Err(format!("payload exceeds the limit on {}", self.id));
        }
        java.send_custom_payload(self.id.to_owned(), data).await;
        Ok(())
    }
}
