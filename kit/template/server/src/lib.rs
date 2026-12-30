use pumpkin_plugin_api::{
    Context, EventPriority, Plugin, PluginMetadata, Result, Server,
    events::{EventHandler, EventRef, PlayerCustomPayloadEvent, PlayerJoinEvent},
    register_plugin,
};
use twinstar::Channel;

const CHANNEL: Channel = Channel::new("@ID@:hello", 64);
const ITEM: &str = "@ID@:token";
struct Example;

impl Plugin for Example {
    fn new() -> Self {
        Self
    }

    fn metadata(&self) -> PluginMetadata {
        PluginMetadata {
            name: "@ID@".into(),
            version: env!("CARGO_PKG_VERSION").into(),
            authors: vec!["Author".into()],
            description: "Item and channel example".into(),
            dependencies: vec!["twinstar".into()],
            permissions: vec![],
        }
    }

    async fn on_load(&self, ctx: Context) -> Result<()> {
        twinstar::stack(ITEM, 1).await?;
        ctx.register_event_handler::<PlayerJoinEvent, _>(Self, EventPriority::Normal, false);
        ctx.register_event_handler::<PlayerCustomPayloadEvent, _>(Self, EventPriority::Normal, false);
        Ok(())
    }
}

impl EventHandler<PlayerJoinEvent> for Example {
    async fn handle(&self, _: Server, event: EventRef<'_, PlayerJoinEvent>) {
        if let Ok(join) = event.get()
            && let Some(java) = join.player.as_java()
        {
            CHANNEL.announce(&java).await;
        }
    }
}

impl EventHandler<PlayerCustomPayloadEvent> for Example {
    async fn handle(&self, _: Server, event: EventRef<'_, PlayerCustomPayloadEvent>) {
        let Ok(msg) = event.get() else { return };
        if !CHANNEL.accepts(&msg.channel, &msg.data) || msg.data != [2] {
            return;
        }
        if let Some(java) = msg.player.as_java()
            && let Ok(item) = twinstar::stack(ITEM, 1).await
        {
            let limit = item.get_max_count().await;
            let _ = CHANNEL.send(&java, vec![3, limit]).await;
            tracing::info!("@ID@ confirmed item stack {}", limit);
        }
    }
}

register_plugin!(Example);
