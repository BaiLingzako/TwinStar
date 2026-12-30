use super::Channel;
use pumpkin_plugin_api::{
    Context, Player, Result, Server,
    host::{ipc::send_ipc_message, uuid::Uuid},
};
use std::{
    collections::BTreeMap,
    sync::{Arc, RwLock},
};
use twinstar_play_ipc::{ACCEPTED, Message, subscribe};

struct Active {
    server: Server,
    channels: BTreeMap<&'static str, Channel>,
}

/// Optional shared Play listener. Keep one per plugin. Call `close` on unload.
#[derive(Default)]
pub struct Inbox(RwLock<Option<Arc<Active>>>);

pub struct Delivery<'a> {
    pub channel: Channel,
    pub player: Player,
    pub data: &'a [u8],
}

impl Inbox {
    /// Subscribe once in `on_load`. Use the native plugin name as the namespace.
    pub async fn listen(&self, ctx: &Context, channels: &[Channel]) -> Result<()> {
        let packet = subscribe(channels.iter().map(|c| (c.id, c.limit)))?;
        let reply = send_ipc_message("twinstar".into(), packet)
            .await
            .map_err(|_| "TwinStar unavailable, check dependencies")??;
        if reply != ACCEPTED {
            return Err("TwinStar does not support Play subscriptions v1".into());
        }
        let active = Arc::new(Active {
            server: ctx.get_server(),
            channels: channels.iter().map(|c| (c.id, *c)).collect(),
        });
        *self.0.write().map_err(|_| "inbox unavailable")? = Some(active);
        Ok(())
    }

    /// Pass the unmodified arguments of `handle_ipc_message`. Other senders return `None`.
    pub fn receive<'a>(&self, sender: &str, raw: &'a [u8]) -> Result<Option<Delivery<'a>>> {
        if sender != "twinstar" {
            return Ok(None);
        }
        let msg = Message::decode(raw)?;
        let active = self
            .0
            .read()
            .map_err(|_| "inbox unavailable")?
            .clone()
            .ok_or("inbox closed")?;
        let channel = *active
            .channels
            .get(msg.channel)
            .ok_or("unexpected Play channel")?;
        if msg.body.len() > channel.limit {
            return Err("unexpected Play payload length".into());
        }
        let [high, low] = msg.uuid;
        let player = active
            .server
            .get_player_by_uuid(Uuid { high, low })
            .ok_or("player left")?;
        if player
            .as_java()
            .is_none_or(|java| java.get_connection_id() != msg.connection)
        {
            return Err("Play connection changed".into());
        }
        Ok(Some(Delivery {
            channel,
            player,
            data: msg.body,
        }))
    }

    pub fn close(&self) {
        if let Ok(mut state) = self.0.write() {
            let previous = state.take();
            drop(state);
            drop(previous);
        }
    }
}
