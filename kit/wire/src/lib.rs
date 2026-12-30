//! Private Native WIT messages between the platform and an opt-in subscriber.
use std::collections::BTreeMap;

const LISTEN: &[u8] = b"TSL\x01";
const EVENT: &[u8] = b"TSP\x01";
pub const ACCEPTED: &[u8] = b"TSA\x01";
pub const MAX_BODY: usize = 32_767;
const MAX_REGISTRATION: usize = 32_767;
const MAX_KEY: usize = 160;
type Result<T> = std::result::Result<T, &'static str>;

fn valid_key(name: &str) -> bool {
    name.len() <= MAX_KEY
        && name.split_once(':').is_some_and(|(ns, path)| {
            (2..=56).contains(&ns.len())
                && ns.as_bytes()[0].is_ascii_lowercase()
                && ns.bytes().all(|c| {
                    c.is_ascii_lowercase() || c.is_ascii_digit() || matches!(c, b'_' | b'-')
                })
                && path.split('/').all(|part| {
                    !matches!(part, "" | "." | "..")
                        && part.bytes().all(|c| {
                            c.is_ascii_lowercase()
                                || c.is_ascii_digit()
                                || matches!(c, b'_' | b'-' | b'.')
                        })
                })
        })
}

fn bytes<'a>(buf: &mut &'a [u8], n: usize) -> Result<&'a [u8]> {
    let (value, rest) = buf.split_at_checked(n).ok_or("truncated TwinStar IPC")?;
    *buf = rest;
    Ok(value)
}

fn key<'a>(buf: &mut &'a [u8]) -> Result<&'a str> {
    let n = usize::from(bytes(buf, 1)?[0]);
    std::str::from_utf8(bytes(buf, n)?).map_err(|_| "invalid channel name")
}

fn read_u16(buf: &mut &[u8]) -> Result<u16> {
    let b = bytes(buf, 2)?;
    Ok(u16::from_be_bytes([b[0], b[1]]))
}

pub fn subscribe<'a>(entries: impl ExactSizeIterator<Item = (&'a str, usize)>) -> Result<Vec<u8>> {
    if entries.len() == 0 || entries.len() > u16::MAX as usize {
        return Err("expected a nonempty channel list");
    }
    let mut buf = LISTEN.to_vec();
    buf.extend((entries.len() as u16).to_be_bytes());
    for (name, limit) in entries {
        if !valid_key(name) || !(1..=MAX_BODY).contains(&limit) {
            return Err("invalid Play channel or byte limit");
        }
        buf.push(name.len() as u8);
        buf.extend(name.as_bytes());
        buf.extend((limit as u16).to_be_bytes());
        if buf.len() > MAX_REGISTRATION {
            return Err("channel list exceeds 32767 bytes");
        }
    }
    Ok(buf)
}

pub fn subscriptions<'a>(sender: &str, packet: &'a [u8]) -> Result<BTreeMap<&'a str, usize>> {
    if packet.len() > MAX_REGISTRATION {
        return Err("channel list exceeds 32767 bytes");
    }
    let mut buf = packet
        .strip_prefix(LISTEN)
        .ok_or("unknown TwinStar request")?;
    let count = read_u16(&mut buf)?;
    let mut routes = BTreeMap::new();
    for _ in 0..count {
        let name = key(&mut buf)?;
        let limit = usize::from(read_u16(&mut buf)?);
        if !valid_key(name) || name.split_once(':').map(|p| p.0) != Some(sender) {
            return Err("expected a channel in the sender's namespace");
        }
        if !(1..=MAX_BODY).contains(&limit) || routes.insert(name, limit).is_some() {
            return Err("duplicate Play channel or invalid byte limit");
        }
    }
    if routes.is_empty() || !buf.is_empty() {
        return Err("invalid channel list");
    }
    Ok(routes)
}

#[derive(Debug, PartialEq, Eq)]
pub struct Message<'a> {
    pub channel: &'a str,
    pub uuid: [u64; 2],
    pub connection: u64,
    pub body: &'a [u8],
}

impl<'a> Message<'a> {
    pub fn encode(&self) -> Result<Vec<u8>> {
        if self.channel.len() > MAX_KEY || self.body.len() > MAX_BODY {
            return Err("Play message too large");
        }
        let mut buf =
            Vec::with_capacity(EVENT.len() + 1 + self.channel.len() + 24 + self.body.len());
        buf.extend(EVENT);
        buf.push(self.channel.len() as u8);
        buf.extend(self.channel.as_bytes());
        for n in [self.uuid[0], self.uuid[1], self.connection] {
            buf.extend(n.to_be_bytes());
        }
        buf.extend(self.body);
        Ok(buf)
    }

    pub fn decode(packet: &'a [u8]) -> Result<Self> {
        let mut buf = packet
            .strip_prefix(EVENT)
            .ok_or("unknown TwinStar delivery")?;
        let channel = key(&mut buf)?;
        let mut number = || {
            let mut b = [0; 8];
            b.copy_from_slice(bytes(&mut buf, 8)?);
            Ok::<_, &'static str>(u64::from_be_bytes(b))
        };
        let uuid = [number()?, number()?];
        let connection = number()?;
        if channel.is_empty() || channel.len() > MAX_KEY || buf.len() > MAX_BODY {
            return Err("invalid Play delivery");
        }
        Ok(Self {
            channel,
            uuid,
            connection,
            body: buf,
        })
    }
}
