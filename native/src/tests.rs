use super::*;
use serde_json::json;

#[test]
fn channel_owner_and_limits_are_checked_before_activation() {
    use twinstar_play_ipc::{MAX_BODY, subscribe, subscriptions};
    let keys = [("flame:a/b", 1), ("flame:ui.v2", MAX_BODY)];
    let mut packet = subscribe(keys.into_iter()).unwrap();
    assert_eq!(
        subscriptions("flame", &packet).unwrap(),
        keys.into_iter().collect()
    );
    assert!(subscriptions("fla", &packet).is_err());
    for k in 0..packet.len() {
        assert!(subscriptions("flame", &packet[..k]).is_err());
    }
    packet.push(0);
    assert!(subscriptions("flame", &packet).is_err());
    let duplicate = subscribe([keys[0], keys[0]].into_iter()).unwrap();
    assert!(subscriptions("flame", &duplicate).is_err());
    for key in [
        "a:X",
        "flame:a/./b",
        "flame:/abc",
        "flame:b//c",
        "flame:a:b",
    ] {
        assert!(subscribe([(key, 1)].into_iter()).is_err());
    }
    assert!(subscribe([("flame:a", 0)].into_iter()).is_err());
    assert!(subscribe([("flame:a", MAX_BODY + 1)].into_iter()).is_err());
    assert!(subscribe(std::iter::repeat_n(("flame:a", 1), 4000)).is_err());
}

#[test]
fn internal_delivery_preserves_connection_and_arbitrary_body() {
    use twinstar_play_ipc::{MAX_BODY, Message};
    let body = vec![0xff; MAX_BODY];
    let message = Message {
        channel: "flame:key",
        uuid: [1, u64::MAX],
        connection: u64::MAX - 3,
        body: &body,
    };
    let mut packet = message.encode().unwrap();
    assert_eq!(Message::decode(&packet).unwrap(), message);
    let header = packet.len() - body.len();
    assert_eq!(Message::decode(&packet[..header]).unwrap().body.len(), 0);
    for k in 0..header {
        assert!(Message::decode(&packet[..k]).is_err());
    }
    packet.push(0);
    assert!(Message::decode(&packet).is_err());
    packet[3] = 0;
    assert!(Message::decode(&packet[..header]).is_err());
}

fn module(id: &str, wire: u16, stack: u8) -> Module {
    Module {
        id: id.into(),
        wire,
        blocks: BTreeMap::new(),
        items: vec![Definition {
            key: format!("{id}:x"),
            stack,
            block: None,
        }],
    }
}

fn gate() -> Gate {
    Gate::from_boot(Boot {
        base: 3,
        blocks: "palette".into(),
        entities: None,
        menus: None,
        block_count: 8,
        state_count: 20,
        registry: "snapshot".into(),
        modules: vec![module("beta", 3, 64), module("alpha", 2, 16)],
    })
    .unwrap()
}

fn report() -> serde_json::Value {
    json!({"api":2, "blocks":"palette", "registry":"snapshot", "modules":[
        {"id":"beta", "wire":3, "items":[["beta:x",4,64]]},
        {"id":"alpha", "wire":2, "items":[["alpha:x",3,16]]}
    ]})
}

#[test]
fn order_follows_keys_and_real_item_counts() {
    let state = gate();
    let valid = report();
    assert!(state.check(valid.to_string().as_bytes()).is_ok());
    for (path, bad) in [
        ("/api", json!(1)),
        ("/blocks", json!("different")),
        ("/registry", json!("bad")),
        ("/modules/1/wire", json!(3)),
        ("/modules/0/items/0/1", json!(3)),
        ("/modules/0/items/0/0", json!("alpha:x")),
        ("/modules/0/items/0/2", json!(16)),
        ("/modules/1/id", json!("beta")),
        ("/modules/1/items", json!([])),
        ("/modules/0/id", json!("delta")),
    ] {
        let mut altered = valid.clone();
        *altered.pointer_mut(path).unwrap() = bad;
        assert!(
            state.check(altered.to_string().as_bytes()).is_err(),
            "{path}"
        );
    }
    let mut missing = valid;
    missing["modules"].as_array_mut().unwrap().pop();
    assert!(
        state
            .check(missing.to_string().as_bytes())
            .unwrap_err()
            .contains("alpha")
    );
}

#[test]
fn entity_registry_is_required_on_both_sides() {
    let mut state = gate();
    let mut msg = report();
    msg["entities"] = json!("one");
    assert!(state.check(msg.to_string().as_bytes()).is_err());
    state.entities = Some("one".into());
    assert!(state.check(msg.to_string().as_bytes()).is_ok());
    assert!(state.check(report().to_string().as_bytes()).is_err());
    msg["entities"] = json!("two");
    assert!(state.check(msg.to_string().as_bytes()).is_err());
}

#[test]
fn menu_registry_is_checked_in_full_and_compact_reports() {
    for mut msg in [
        report(),
        json!({"api":2,"blocks":"palette","registry":"snapshot","summary":gate().summary}),
    ] {
        let mut state = gate();
        state.menus = Some("same".into());
        assert!(state.check(msg.to_string().as_bytes()).is_err());
        msg["menus"] = json!("different");
        assert!(state.check(msg.to_string().as_bytes()).is_err());
        msg["menus"] = json!("same");
        assert!(state.check(msg.to_string().as_bytes()).is_ok());
        assert!(gate().check(msg.to_string().as_bytes()).is_err());
    }
}

#[test]
fn incompatible_client() {
    let state = gate();
    let mut msg = report();
    msg.as_object_mut().unwrap().remove("blocks");
    for (api, reason) in [(1, "update twinstar.jar"), (2, "missing block registry")] {
        msg["api"] = json!(api);
        let error = state.check(msg.to_string().as_bytes()).unwrap_err();
        assert!(error.to_string().contains(reason));
    }
}

#[test]
fn compact_interoperability() {
    let state = gate();
    assert_eq!(
        state.summary,
        "6e1a73d2867272a353ec0c967e66b02c81e032848c624ac0b93932b19b5ef0c2"
    );
    let mut msg =
        json!({"api":2, "blocks":"palette", "registry":"snapshot", "summary":state.summary});
    assert!(state.check(msg.to_string().as_bytes()).is_ok());
    msg["blocks"] = json!("different");
    assert!(state.check(msg.to_string().as_bytes()).is_err());
    msg["blocks"] = json!("palette");
    msg["offers"] = json!([["beta", 3], ["alpha", 2]]);
    assert!(state.check(msg.to_string().as_bytes()).is_ok());
    msg["offers"][1][1] = json!(1);
    assert!(state.check(msg.to_string().as_bytes()).is_err());
    msg["offers"] = json!(null);
    msg["summary"] = json!("changed");
    assert!(state.check(msg.to_string().as_bytes()).is_err());
}

#[test]
fn reject_invalid_or_ambiguous_data() {
    let state = gate();
    let mut msg = report();
    msg["summary"] = json!(state.summary);
    assert!(state.check(msg.to_string().as_bytes()).is_err());
    assert!(state.check(&vec![0; 30_001]).is_err());
    assert!(state.check(b"{\"api\":1,\"api\":1}").is_err());
    for ids in [
        vec![module("aa", 1, 16), module("aa", 1, 64)],
        vec![module("aa", 1, 16), module("bb", 1, 16)],
    ] {
        assert!(
            Gate::from_boot(Boot {
                base: u16::MAX,
                blocks: "".into(),
                entities: None,
                menus: None,
                block_count: 0,
                state_count: 0,
                registry: "".into(),
                modules: ids
            })
            .is_err()
        );
    }
}
