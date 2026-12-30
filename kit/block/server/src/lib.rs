use pumpkin_plugin_api::{
    Context, EventPriority, Plugin, PluginMetadata, Result, Server,
    common::Hand,
    events::{EventHandler, EventRef, PlayerInteractEvent},
    host::{
        event::InteractAction,
        world::{self, BlockFlags},
    },
    register_plugin,
};

const TILE: &str = "@ID@:tile";
struct Tiles;
struct Toggle {
    dawn: u16,
    dusk: u16,
}

fn state(value: &str) -> Result<u16> {
    world::resolve_block_state(TILE, &[("side".into(), value.into())])
        .ok_or_else(|| format!("missing {TILE} side={value}"))
}

impl Plugin for Tiles {
    fn new() -> Self {
        Self
    }

    fn metadata(&self) -> PluginMetadata {
        PluginMetadata {
            name: "@ID@".into(),
            version: env!("CARGO_PKG_VERSION").into(),
            authors: vec!["Author".into()],
            description: "Two-state block example".into(),
            dependencies: vec!["twinstar".into()],
            permissions: vec![],
        }
    }

    async fn on_load(&self, ctx: Context) -> Result<()> {
        let toggle = Toggle {
            dawn: state("dawn")?,
            dusk: state("dusk")?,
        };
        ctx.register_event_handler::<PlayerInteractEvent, _>(toggle, EventPriority::Normal, true);
        Ok(())
    }
}

impl EventHandler<PlayerInteractEvent> for Toggle {
    async fn handle(&self, _: Server, event: EventRef<'_, PlayerInteractEvent>) {
        let Ok(mut click) = event.get() else { return };
        if click.cancelled
            || click.block != TILE
            || !matches!(click.action, InteractAction::RightClickBlock)
            || click.player.is_sneaking()
        {
            return;
        }
        let Some(pos) = click.clicked_pos else { return };
        let world = click.player.get_world();
        let main = matches!(click.hand, Hand::Right);
        click.cancelled = true;
        if event.set(click).is_err() || !main {
            return;
        }
        let old = world.get_block_state_id(pos);
        let next = if old == self.dawn {
            self.dusk
        } else if old == self.dusk {
            self.dawn
        } else {
            return;
        };
        let flags = BlockFlags::NOTIFY_NEIGHBORS | BlockFlags::NOTIFY_LISTENERS;
        let _ = world.set_block_state_if(pos, old, next, flags).await;
    }
}

register_plugin!(Tiles);
