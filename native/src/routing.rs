use crate::Gate;
use pumpkin_plugin_api::{
    Context, EventPriority, Result, Server,
    events::{EventHandler, EventRef, PlayerCustomPayloadEvent},
    host::ipc::send_ipc_message,
};
use std::{
    collections::BTreeMap,
    sync::{
        Mutex,
        atomic::{AtomicBool, Ordering},
    },
};
use twinstar_play_ipc::{ACCEPTED, Message, subscriptions};

#[derive(Default)]
pub(super) struct Registration(Mutex<Option<Pending>>);

struct Pending {
    ctx: Context,
    modules: BTreeMap<String, BTreeMap<String, usize>>,
}

impl Registration {
    pub(super) fn start(&self, ctx: Context) -> Result<()> {
        let mut slot = self
            .0
            .lock()
            .map_err(|_| "subscription state unavailable")?;
        if slot.is_some() {
            return Err("already collecting subscriptions".into());
        }
        *slot = Some(Pending {
            ctx,
            modules: BTreeMap::new(),
        });
        Ok(())
    }

    pub(super) fn register(&self, sender: String, packet: &[u8]) -> Result<Vec<u8>> {
        let keys = subscriptions(&sender, packet)?;
        let mut slot = self
            .0
            .lock()
            .map_err(|_| "subscription state unavailable")?;
        let pending = slot.as_mut().ok_or("Play subscriptions are closed")?;
        if pending.modules.contains_key(&sender) {
            return Err(format!("{sender} already registered its Play channels"));
        }
        pending.modules.insert(
            sender,
            keys.into_iter().map(|(k, n)| (k.to_owned(), n)).collect(),
        );
        Ok(ACCEPTED.to_vec())
    }

    pub(super) fn activate(&self, gate: &Gate) -> Result<()> {
        let Pending { ctx, modules } = self
            .0
            .lock()
            .map_err(|_| "subscription state unavailable")?
            .take()
            .ok_or("missing registration context")?;
        if modules.is_empty() {
            return Ok(());
        }
        let mut routes = BTreeMap::new();
        for (owner, keys) in modules {
            if !gate.modules.contains_key(&owner) {
                return Err(format!("Play subscriber missing from registry: {owner}"));
            }
            for (key, limit) in keys {
                let route = Route {
                    owner: owner.clone(),
                    limit,
                    reported: AtomicBool::new(false),
                };
                if routes.insert(key, route).is_some() {
                    return Err("duplicate Play channel".into());
                }
            }
        }
        let count = routes.len();
        ctx.register_event_handler::<PlayerCustomPayloadEvent, _>(
            Router(routes),
            EventPriority::Normal,
            false,
        );
        tracing::info!("TWINSTAR_PLAY channels={}", count);
        Ok(())
    }

    pub(super) fn close(&self) {
        if let Ok(mut slot) = self.0.lock() {
            slot.take();
        }
    }
}

struct Route {
    owner: String,
    limit: usize,
    reported: AtomicBool,
}

struct Router(BTreeMap<String, Route>);

impl EventHandler<PlayerCustomPayloadEvent> for Router {
    async fn handle(&self, _: Server, event: EventRef<'_, PlayerCustomPayloadEvent>) {
        let Ok(payload) = event.get() else { return };
        let Some(route) = self.0.get(&payload.channel) else {
            return;
        };
        if payload.data.len() > route.limit {
            return;
        }
        let Some(java) = payload.player.as_java() else {
            return;
        };
        let id = payload.player.get_id();
        let message = Message {
            channel: &payload.channel,
            uuid: [id.high, id.low],
            connection: java.get_connection_id(),
            body: &payload.data,
        };
        let Ok(bytes) = message.encode() else { return };
        let failure = match send_ipc_message(route.owner.clone(), bytes).await {
            Ok(Ok(_)) => return,
            Ok(Err(_)) => "subscriber returned an error",
            Err(_) => "subscriber unavailable",
        };
        if !route.reported.swap(true, Ordering::Relaxed) {
            tracing::warn!(
                "TwinStar Play {}: {} (once per channel)",
                payload.channel,
                failure
            );
        }
    }
}
