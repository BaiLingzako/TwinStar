use pumpkin_plugin_api::{
    Context, EventPriority, Plugin, PluginMetadata, Result, Server,
    events::{EventHandler, EventRef, PlayerJoinEvent},
    register_plugin,
};
use twinstar::{Channel, Inbox};

const CHANNEL: Channel = Channel::new("@ID@:hello", 64);
const ITEM: &str = "@ID@:token";

struct Example(Inbox);
struct Join;

impl Plugin for Example {
    fn new() -> Self {
        Self(Inbox::default())
    }

    fn metadata(&self) -> PluginMetadata {
        PluginMetadata {
            name: "@ID@".into(),
            version: env!("CARGO_PKG_VERSION").into(),
            authors: vec!["Author".into()],
            description: "Item and shared listener example".into(),
            dependencies: vec!["twinstar".into()],
            permissions: vec![],
        }
    }

    async fn on_load(&self, ctx: Context) -> Result<()> {
        twinstar::stack(ITEM, 1).await?;
        self.0.listen(&ctx, &[CHANNEL]).await?;
        ctx.register_event_handler::<PlayerJoinEvent, _>(Join, EventPriority::Normal, false);
        Ok(())
    }

    async fn handle_ipc_message(&self, sender: String, data: Vec<u8>) -> Result<Vec<u8>> {
        let Some(msg) = self.0.receive(&sender, &data)? else {
            return Err("unknown IPC request".into());
        };
        if msg.channel == CHANNEL
            && msg.data == [2]
            && let Some(item) = msg
                .player
                .get_inventory_item(msg.player.get_selected_slot())
            && item.get_registry_key().await == ITEM
            && let Some(java) = msg.player.as_java()
        {
            let limit = item.get_max_count().await;
            CHANNEL.send(&java, vec![3, limit]).await?;
            tracing::info!("@ID@ confirmed item stack {}", limit);
        }
        Ok(Vec::new())
    }

    async fn on_unload(&self, _: Context) -> Result<()> {
        self.0.close();
        Ok(())
    }
}

impl EventHandler<PlayerJoinEvent> for Join {
    async fn handle(&self, _: Server, event: EventRef<'_, PlayerJoinEvent>) {
        if let Ok(join) = event.get()
            && let Some(java) = join.player.as_java()
        {
            CHANNEL.announce(&java).await;
        }
    }
}

register_plugin!(Example);
