# 双子星作者手册 · 开发中

你在写两份独立程序。客户端是 Fabric 模组，拥有自己的名称、入口、资源、界面、按键和渲染。服务器运行你的 Pumpkin 原生动态库。它向南瓜订阅事件，持有权威状态，直接调用南瓜的公开 API。双子星在开服前注册共享类型，在进世界前核对双方的约定。

本版面向 Windows x64，Java 版 26.4.1，Fabric Loader 0.20.1，Fabric API 0.170.1+26.4.1，JDK 25，Rust stable MSVC 和 Python 3.11+。服务端接口基于 Pumpkin `cfe644483` 的 Native WIT，请使用同一套资料中的 WIT 和 Rust 接口。配套目录提供开发接口、模板及可选的上游 NBT 编解码库和地形生成接口。构建作者作品无需服务器源码。

[物品类型的默认组件](DEFAULTS.md) · [物品组件、合成与原版附魔台](STACKS.md) · [事件和并行调度](PERFORMANCE.md) · [自定义通信与可选订阅](CHANNELS.md) · [方块与物理](BLOCKS.md) · [库存、菜单与方块更新](STATE.md) · [实体、状态效果和追踪](ENTITIES.md) · [普通物品示例](template/) · [配套 WIT 定义](https://github.com/BaiLingzako/Pumpkin-TwinStar/blob/37e0e370761944851eb99a4a6ae0b8a0b1ee5e4c/crates/pumpkin-plugin-api/wit/plugin.wit)

## 跑通第一个作者项目

在 SDK 所在目录的 PowerShell 运行，目标目录须尚未创建。这里用 `aurora` 作为例子。

```powershell
python -X utf8 -I -B .\ts.py new aurora ..\aurora
python -X utf8 -I -B .\ts.py build ..\aurora
```

本地版 `paths.json` 指向本工作区已有的依赖缓存。移动 SDK 后可改这三个路径。环境变量 `TWINSTAR_CARGO_HOME` 可单独指定本次构建使用的 Cargo 缓存。`libraries`、`loader` 是装有 `java-deps.json` 中各文件的目录，JAR 由工具按摘要校验。`cargo_home` 是已缓存 Rust 依赖的目录。编译过程离线运行。已生成的 Cargo.toml 指向本 SDK，若将项目或 SDK 搬到别处，同步调整其中的路径。

如果 `server/Cargo.lock` 已存在，常规构建默认禁止 Cargo 修改它。升级 SDK 或修改依赖以后，若 Cargo 提示需要更新锁文件，先保存原版本，核对项目的依赖和本地缓存，再明确允许本次离线调整。此选项可以修改锁文件，即使随后作者自己的代码未能通过编译。完成后检查版本差异，下次普通构建仍会锁定版本。

```powershell
python -X utf8 -I -B .\ts.py build ..\aurora --refresh-lock
```

想了解事件选择可能如何影响多线程时，用 [`build --trace-events` 和 `events`](PERFORMANCE.md#检查自己的实际注册)。只在隔离环境使用这类构建。正式分发仍然用普通 `build`。

产物位于 `../aurora/target/twinstar/aurora/`。

| 相对路径 | 安装到 |
| --- | --- |
| `client/mods/aurora.jar` | 玩家端 mods，与 Fabric API、twinstar.jar 一起 |
| `server/plugins/ts_aurora.dll` 和同名 `.json` | 服务器 plugins，与 twinstar.dll 一起 |
| `world/datapacks/aurora/`（可选） | 放入服务器实际世界的 `datapacks/aurora/`，默认目录为 `server/twinstar-world/` |
| `files.json` | 供发布方核对文件摘要 |

可以把一个或多个作者原样交付的目录交给 SDK 做离线检查。在上面创建的项目旁另有一个 `nightfall` 方块项目时，命令如下。

```powershell
python -X utf8 -I -B .\ts.py check ..\aurora\target\twinstar\aurora ..\nightfall\target\twinstar\nightfall
```

输入是带 `files.json` 的作者发布目录，在合并到服务器之前运行。检查文件是否齐全且摘要匹配，JAR 和服务端声明是否一致，是否有重复模组、缺依赖、协议版本冲突、循环依赖或合计类型超限。输出中 `order` 是一种满足依赖的顺序，`items` 包含可放置的物品，`blocks` 和 `states` 分别是新增方块数和状态数。检查只读磁盘，不执行作者代码。默认只看本次提交的包。DLL 内部元数据、Fabric 实际注册和组件能否正确解码仍需启动验证。

### 对照已有世界

先停服、备份，给命令加上 `--against 世界目录`。传入拟安装的**全部作者包**，包括旧世界仍然使用的作者包。以下命令只读取世界登记文件 `twinstar.json` 和可能存在的 `twinstar.json.pending`，并检查已有登记的世界是否保留 `level.dat`。不读取玩家背包和区块，不更新世界，也不启动服务端。

```powershell
python -X utf8 -I -B .\ts.py check ..\aurora\target\twinstar\aurora ..\nightfall\target\twinstar\nightfall --against ..\backup\twinstar-world
```

输出 `world_ledger.state` 为 `unchanged` 时，登记的类型与存储版本一致。`additions` 表示只增加了作者或物品。`pending` 表示上一次登记未完成，当前清单恰好匹配待完成的变更，需要在备份副本中检查启动结果。若缺少旧键、修改旧键的堆叠、默认组件、方块属性或作者存储版本，命令会列出差异并返回失败。通过检查不能保证作者自己保存的数据或其他插件兼容。

`assemble` 也支持 `--against`。这个参数用于读取登记记录，压缩包里的世界目录名仍由 `--world` 指定。不能将输出目录放入正在检查的世界。

服务器只加载受信任的原生代码。文件摘要用于发现配套文件装错，不能代替作者身份验证。先在独立的空世界尝试。重启后从控制台执行 `give 玩家名 aurora:token 3`。主手拿信物对空右键，双端日志会出现 `aurora confirmed item stack 16`。示例只查询物品上限，删掉示例逻辑即可换成自己的行为。清单改名后请同步改 Java、Rust 与资源路径。

## 多份作品一起分发

```powershell
python -X utf8 -I -B .\ts.py assemble ..\set-01 ..\aurora\target\twinstar\aurora ..\nightfall\target\twinstar\nightfall
```

输出目录必须是新目录。命令先执行与 `check` 相同的只读检查，成功后生成三个文件。

- `client.zip` 只装作者的 `mods/*.jar`。给玩家这一份。
- `server.zip` 装作者的 `plugins/` 和 `twinstar-world/datapacks/<作者>/`。默认目录与本版示例配置一致。世界目录名不同时，打包时加 `--world 自己的世界名`。只接受单级目录名。
- `assembly.json` 记录作者包索引摘要、顺序、警告、两个压缩包的摘要和文件列表。打包顺序不影响结果。

两个 ZIP 均不含平台三件套、游戏、Fabric、世界存档或个人配置。安装前在已有平台的空测试实例里核对路径。命令不会向真实服务器或游戏实例写入文件。

`check` 与 `assemble` 可能附带 `warnings`。例如本版南瓜读取配方时忽略的 `result.components`、多包同路径的配方或掉落表、使用 `replace=true` 的标签。多个作者向同一标签追加值是常见做法。警告保留作者选择，不会改写文件。数据包检查只涵盖直接放在 `data/<命名空间>/` 下的上述 JSON 文件，不模拟数据包加载、过滤和优先级。发现 `--trace-events` 的日志标识时还会提示改用正式构建。这项提示不能完整判断一个 DLL 是如何构建的。

## 共享清单

项目根目录 `twinstar.json` 是唯一来源。构建时会按需分别写进 JAR 根目录和 DLL 旁的元数据。

```json
{
  "format": 1,
  "id": "aurora",
  "wire": 1,
  "storage": 1,
  "requires": [],
  "items": [
    {"key": "aurora:token", "stack": 16}
  ]
}
```

- `id` 同时是 Fabric ID、南瓜插件名、物品命名空间。使用 `[a-z][a-z0-9_-]{1,55}`。保留 twinstar、minecraft、pumpkin、fabric、fabricloader 和 java。频道也建议用相同命名空间。
- `wire` 和 `storage` 为 1 至 65535 的整数。协议不兼容时提升 wire，双方须完全相等。storage 记录持久数据格式。现有世界要求原来的 storage、全部原键、堆叠上限与默认组件保持一致，允许增加物品和作者。预览版未提供移除、改名或迁移。每次改变安装内容前备份整个世界及作者数据。世界记录只保存共享声明，作者私有存档由作者自行维护。
- 依赖另一个作者时填 `"requires":[{"id":"river","wire":2}]`。在 DLL 的 `PluginMetadata.dependencies` 同时声明 `twinstar` 和 `river`，在 `fabric.mod.json` 的 `depends` 里声明需要的 Fabric 模组版本。不要在插件依赖列表写 DLL 文件名。循环依赖、重复条目和缺失依赖会被拒绝。
- `items` 可以为空。每个物品独占完整键，长度至多 160，路径可含以 `/` 分隔的 `[a-z0-9_.-]+`，不允许空段、`.`、`..`。上限 1 至 64。文件上限 1 MiB，包含打包后的服务端元数据。注册表编号为 16 位，已有原版项也占空间。
- 客户端与服务端都按完整键排序后追加注册。添加新包可能改变旧物品的数字编号。持久化、配方、跨版本消息都用完整键。不要自己保存运行时编号。

## 客户端

从 `client/resources/fabric.mod.json` 指向你的 Java 入口。双子星用清单提前注册普通 Item。声明了 `block` 的条目则会得到独立的 Block、所有状态以及同键的 BlockItem。可在初始化后的游戏事件里用 `BuiltInRegistries.ITEM.getValue(Identifier.parse("aurora:token"))` 获取。请勿再注册一次相同的键。Fabric 上其他不影响物品、方块和状态表的客户端功能照常使用。改变这些编号的其他模组可能导致配置阶段拒绝，先在新实例里组合验证。

- 物品定义文件 `assets/aurora/items/token.json` 指向物品模型。模板引用了一个原版模型作示意，随时可换为自己的资源。举例，将 `model.model` 写成 `aurora:item/token`，新建 `assets/aurora/models/item/token.json`，使用 `minecraft:item/generated` 父模型及 `textures.layer0 = aurora:item/token`，纹理置于 `assets/aurora/textures/item/token.png`。
- 本地化示例见 `assets/aurora/lang/zh_cn.json`。键 `aurora:tools/token` 的默认译名键为 `item.aurora.tools.token`，物品资源文件仍保留路径分隔符。避免将 `tools.token` 和 `tools/token` 同时用作需要不同译名的路径。
- 自定义客户端物品类时，可在 `entrypoints` 中添加一项 `"twinstar:items":["your.package.Items"]`。这个类实现 `dev.twinstar.api.ItemFactory` 的 `Item create(ResourceKey<Item> key, Item.Properties defaults)`。每个作者有一个工厂，在该方法按键构造实例并返回，注册由前置统一完成。可返回 `new MyItem(defaults)`，保留传入的默认组件。构造时不要访问尚未初始化的游戏界面。
- [独立方块](BLOCKS.md)可以没有同名物品。绑定方块的物品和其他物品均可使用 `components` 声明双端都能读写的持久化组件。堆叠由 `stack` 定义。工厂应保留声明的全部默认值和其余原始默认值。具体组件是否有完整的游戏行为取决于南瓜。客户端子类的行为不会在 Rust 自动执行。

## 选择自己的协议

`client/src/Example.java` 与 `server/src/lib.rs` 是一对完整示例。它们选择 `aurora:hello` 作为普通 Java Play 频道。主手使用信物时客户端发单字节 `02`，服务器回 `03` 和单字节的堆叠上限。字节含义、方向、频率和状态机都属于本例。其他作品无需认识它。

| 可选工具 | 行为 |
| --- | --- |
| `BytesChannel.register(id, limit, handler)` | 初始化时注册该作者的双向 Fabric Play 编解码和接收器。回调接收原始 byte[] 和 Fabric Context |
| `channel.send(byte[])` | 在客户端线程调用。服务端尚未声明这个频道时返回 false |
| `Channel::new("aurora:hello", 64)` | Rust 静态常量。长度上限由协议选定，辅助库双方均支持 1 到 32767 |
| `channel.announce(&java).await` | 玩家进服时通过 `minecraft:register` 告知客户端该连接可以接收此频道 |
| `channel.accepts(&channel_id, &bytes)` | 检查频道与长度，内容校验仍由作者负责 |
| `channel.send(&java, bytes).await` | 只发往指定的 Java 玩家，无双子星消息外壳 |

可以直接使用 Fabric 的 `PayloadTypeRegistry`、`ClientPlayNetworking` 与南瓜 `PlayerCustomPayloadEvent`、`JavaPlayer.send_custom_payload`。双方商定字节格式即可。一端使用原始 API，另一端使用工具也可以互通。每个频道只注册一次。自写的 Fabric 发送端也要等服务端声明频道。`twinstar:hello` 与 `twinstar:reply` 保留给进服配置，游戏消息不走它们。

也可以在创建时加 `--routed`，只替换插件的接收方式。双子星按作者登记的完整频道转交，请求编解码与处理仍由作者决定。参阅[多个频道、接收及回复](CHANNELS.md)。

## 服务端

`server/src/lib.rs` 是普通 Pumpkin Native WIT 插件。`on_load` 完成后才会启动游戏刻，启动时不要等待玩家消息或首个 tick。`PluginMetadata.version` 需与打包版本一致。推荐沿用 `env!("CARGO_PKG_VERSION")`。

查阅 SDK 的 [配套 WIT 接口](https://github.com/BaiLingzako/Pumpkin-TwinStar/blob/37e0e370761944851eb99a4a6ae0b8a0b1ee5e4c/crates/pumpkin-plugin-api/wit/plugin.wit) 和 [Rust 入口](https://github.com/BaiLingzako/Pumpkin-TwinStar/blob/37e0e370761944851eb99a4a6ae0b8a0b1ee5e4c/crates/pumpkin-plugin-api/src/lib.rs)。WIT 的短横线在 Rust 中对应下划线。`async func` 要 `.await`。常见调用包括以下几组。

- 通过 `msg.player` 获取发信者，`get_id()`、`get_world()`、`get_position()`、`is_sneaking()` 与 `has_permission(...).await` 读取服务器状态。
- `player.get_inventory().get_selected_slot()` 获取主手槽。用 `player.get_inventory_item(slot)` 读取具体物品，再用 `stack.get_registry_key().await` 读取扩展物品的完整键。固定版接口对原版物品返回短名（如 `brick`）。统一成完整键时只为没有冒号的键补 `minecraft:`。取到的是快照，修改副本不会写回槽位。处理空槽和无效引用。
- `twinstar::stack("aurora:token", 3).await?` 只是辅助函数。也可用上游 `ItemStack::new("aurora:token", 3)`，验证读回的完整键和数量。未知键可能得到空气。使用 `player.get_inventory().give_item(stack, false).await` 时处理背包满后的剩余物品。
- 一个玩家发来的消息只表示意图。涉及物品或世界修改时，检查服务端手持物、距离、世界、权限、次数及当前状态。照顾断线、重复动作和并发。异步调用之间没有隐含的事务。
- `PlayerItemConsumeEvent` 在这个基点的 Java 版中发生于**尝试使用**，也能在非食物上触发。要确认本插件的物品实际用完了持续动作，在已有的定时任务里调用 `let (missed, uses) = server.take_completed_item_uses(64);`。遍历 `for (player, hand, used) in uses`，用 `used.get_registry_key().await` 取键。`used` 是使用前整叠物品的快照。原版的剩余物、冷却和消耗已经处理，手中物品可能已变，创造模式也能完成使用。这个通知不处理瞬时点击，不能取消。
- 第一次调用才开始收集本作者的完成记录，可传 0 订阅。每次最多取 256 条。每个作者全服保留最近 1024 条，停服后清空。`missed` 统计溢出和领取前会话已失效的记录。不要依赖它做唯一账本或补发物品。原版及其他插件的物品不会进入这里。
- 上游会把自定义消息分发给订阅者。尽早筛掉其他频道。避免每次登录自动互发大量消息，避免全服遍历、逐刻扫描、跨等待持有全局锁。订阅会影响南瓜并行调度的事件前请独立测量。

## 接入已有工程

`ts.py build` 可读取 `client/libs/*.jar` 作为编译依赖。已有 Gradle 或其他构建系统时，还可直接用 `ts.py pair`，无需模板。你负责在 JAR 内放入相同的 `twinstar.json`，提供有效的 Fabric 元数据，并将 Rust 编译为当前 Native WIT 的 Windows cdylib。

```powershell
python -X utf8 -I -B .\ts.py pair ..\aurora ..\build\my.jar ..\build\my.dll 0.1.0
```

工具会核对清单、基本格式、Fabric 身份与依赖，并生成摘要。最终以宿主激活和真实客户端联测为准。Native WIT 路径通过宿主完成查询。旧式自带 `pumpkin-core` 的 Rust ABI 插件在 DLL 内有独立静态表。装有扩展方块的服务器拒绝这种组合。纯物品世界也要按宿主精确构建重编旧式插件并通过宿主管理器查物品。此预览不承诺跨南瓜版本的二进制兼容。
