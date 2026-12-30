# 给自己的 Fabric 协议选择接收方式

在客户端自行注册 Play 频道和编解码器。服务端原生插件直接使用 `JavaPlayer` 发包。需要客户端发起请求时，插件在玩家加入时通过 `minecraft:register` 告知该连接接受哪些频道。每次加入都要声明。客户端能发送时，再发送作者自己的数据。

| 接收方式 | 适用情况 | 成本 |
| --- | --- | --- |
| [Pumpkin 原生监听](template/server/src/lib.rs) | 少数监听者，或者需要原生优先级、取消策略、观察其他协议 | 每个注册的处理器先进入，再判断频道 |
| [双子星可选订阅](routed/lib.rs) | 多份插件各自处理固定频道 | 共用一次南瓜事件，匹配后再调用指定作者 DLL。多一次插件间调用和玩家查询 |

两种方式可以在一台服务器上共存。给同一个请求只选一条处理路径，避免重复执行。未采用订阅时平台不安装 Play 消息处理器。使用订阅时，其他原生监听者仍能看到消息。这是协作分工，不提供保密、插件隔离或对恶意 DLL 的防护。

## 从示例开始

```powershell
python -X utf8 -I -B .\ts.py new lantern ..\lantern --routed
python -X utf8 -I -B .\ts.py build ..\lantern
```

同一个 [Fabric 模板](template/client/src/Example.java) 发 `02`，收到 `03 10`。其中 `10` 是十六进制的 16。`--routed` 仅更换服务端示例，它还会核对服务器上的主手物品。游戏内用 `/give @s lantern:token`，选中后对空气使用，客户端和服务端日志应出现 `lantern confirmed item stack 16`。替换为你自己的协议时，客户端可以换成 Fabric 的 `CustomPacketPayload`，服务端也可以用完全不同的下行频道。线上没有双子星额外包头。

## 在现有插件中使用多个频道

插件名、清单 ID 和频道命名空间相同。插件元数据的 `dependencies` 包含 `twinstar`。用本版的 `api` crate。`Inbox` 放在插件实例上。保留自己的其他 IPC 分支。

```rust
use twinstar::{Channel, Inbox};

const SELECT: Channel = Channel::new("lantern:screen/select", 32);
const QUERY: Channel = Channel::new("lantern:screen/query", 64);

struct MyPlugin {
    inbox: Inbox,
}
```

1. 在 `Plugin::new` 里用 `Inbox::default()` 构造。在 `on_load` 内调用一次 `self.inbox.listen(&ctx, &[SELECT, QUERY]).await?;`。只登记要接收的上行频道。不要为这些请求重复注册 `PlayerCustomPayloadEvent`。
2. 在自己的 `PlayerJoinEvent` 处理器中取得 `java`，调用 `SELECT.announce(&java).await;` 和 `QUERY.announce(&java).await;`。声明和接收是两件事。如果本来就有频道声明，可以沿用。
3. 在 `Plugin::handle_ipc_message` 中传入宿主给的原始参数。`None` 表示其他插件的 IPC。`Some` 中有当前连接对应的南瓜玩家、订阅的频道和作者发来的原始字节。`Err` 表示无法交付，例如连接已更换。
4. 在 `on_unload` 调用 `self.inbox.close();` 释放持有的服务端句柄。

```rust
async fn handle_ipc_message(&self, sender: String, data: Vec<u8>) -> Result<Vec<u8>> {
    let Some(msg) = self.inbox.receive(&sender, &data)? else {
        return self.other_ipc(sender, data).await;
    };
    match msg.channel {
        SELECT => self.select(msg.player, msg.data).await?,
        QUERY => self.query(msg.player, msg.data).await?,
        _ => return Err("unknown channel".into()),
    }
    Ok(Vec::new())
}
```

`other_ipc`、`select`、`query` 由作者实现。没有其他 IPC 时直接返回未支持的错误。`Ok(Vec::new())` 只结束本次服务端内部调用。回复玩家需单独调用 `Channel::send` 或原生 `send_custom_payload`。可以借用 `msg.data` 解析本次请求，离开回调后应只保留必要的自有值。

## 从 0.2.0 的 SDK 迁移

已经编译的直连插件可直接使用。如果要接入订阅，请把作者工程的 `server/Cargo.toml` 里两个路径依赖一起指向新 SDK 的 `api` 与 `pumpkin-plugin-api`。不要只复制 `api`，它在同级目录依赖 `wire`。以前用示例构建过的工程若锁定了旧辅助库，先在 `server` 目录用与 SDK 相同的 Cargo 缓存执行 `cargo update -p twinstar --offline`，审阅 `Cargo.lock` 的变化。已有锁文件时打包工具执行锁定构建。旧工程无需更改作者的 `wire`，除非你改变了自己的协议兼容性。

## 边界和排错

- 订阅自 0.2.1 起由 `twinstar.dll` 提供。当前版本的 Fabric 前置沿用同一套 Play 字节接口。清单中的 `wire` 是作者声明的两端兼容版本。改变字节含义时一并更新它。频道与玩家的版本匹配仍由作者负责。
- 频道为 `<id>:<path>`，全名至多 160 字节。路径由 `a-z`、`0-9`、下划线、点、短横线组成，可用斜杠分段。段不能为空、`.` 或 `..`。每个频道的上限为 1 到 32767 字节，可发空消息。一次订阅的编码长度为 6 加上各频道的 UTF-8 长度与每项 3 字节之和，最多 32767 字节。
- 同名、越界、别人的命名空间、重复登记、开服完成后才登记都返回错误。用 `?` 让必需订阅失败时阻止插件启动。启动日志 `TWINSTAR_PLAY channels=N` 是整台服已登记的频道数。没有订阅时不会打印这行。
- 超长或未命中订阅的消息不转交。作者自己检查字段、频率、操作顺序、权限、距离和物品。拒绝一条正常可预料的玩家输入可返回空成功。订阅处理器返回内部错误时，前置每个频道最多警告一次。请在作者自己的日志中保留必要诊断。
- Pumpkin 在网络事件路径等待回调。尽快处理并返回，避免在回调中等待另一条消息、阻塞磁盘操作或持锁发包。不要假设共享订阅总能加速单个插件。按插件名寻找接收方和进入 DLL 仍有代价。
