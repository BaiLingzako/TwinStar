# 选事件前，先看它对南瓜调度的影响

基准为 Pumpkin `cfe644483` 的 Java 服务器。下面的行为来自这一版实现，升级上游后要重新核对。事件名称使用上游 Rust 类型。具体可用的 WIT 事件以 SDK 中 `pumpkin-plugin-api/wit/plugin.wit` 为准。

## 只读监听也可能影响实体并行

南瓜会根据实体之间可能读写的范围，把互不影响的实体分组并尝试并行更新。做这一步前，服务器先检查是否有人监听一组特定事件。判断依据是处理器列表里有没有条目。只把回调设为非阻塞，或在回调开头过滤物品，都不能让这个判断变回未监听。

| 固定基准中的检查 | 涉及的上游事件 |
| --- | --- |
| 直接跳过本轮实体分组计划 | `EntityTargetEvent`、`EntityBreedEvent`、`PigZombieAngerEvent`、`EntityToggleSitEvent`、`EntityBlockFormEvent`、`EntityChangeBlockEvent`、`StriderTemperatureChangeEvent`、`EntityPoseChangeEvent`、`EntitySpawnEvent`、`GenericGameEvent`、`PacketSentEvent`、`VehicleUpdateEvent`、`EntityMountEvent`、`VehicleEnterEvent` |
| 遇到能被动改变方块的实体时有额外检查 | `BlockPhysicsEvent` |
| 嘎枝（Creaking）参与相关更新时有额外检查 | `EntityDamageEvent`、`EntityDamageByEntityEvent`、`EntityDamageByBlockEvent` |

这些条件针对世界的实体更新阶段。它们不能用来推断网络、区块、磁盘与其他世界都在同一线程。未触发这些条件也不保证实体一定能并行。实体数量、相互影响的范围、所处位置和宿主设置都会参与决定。

## 检查自己的实际注册

在 SDK 目录对使用本版 `pumpkin-plugin-api` 的模板工程构建一对仅供本机诊断的文件。这个命令只影响 `ts.py build` 构建的作者插件，`pair` 传入的现成 DLL 不会被改动。诊断构建会把这一版 SDK 的 WIT 库复制到临时目录，在 `Context::register_event_handler` 正常返回前记录一次来源。Cargo 的依赖路径替换只作用于这次编译。命令会核对实际参与编译的 API 路径。常规构建和已发布的服务器不含这种记录。

```powershell
python -X utf8 -I -B .\ts.py build ..\aurora --trace-events
```

1. 使用 `../aurora/target/twinstar-trace/aurora/` 中的作者包启动独立测试服，按常规方式安装客户端文件、插件和数据包。正常发行目录 `target/twinstar/aurora` 不受影响。平台三件套无需替换。诊断用的 Rust 构建缓存位于 `target/rust-trace`。
2. 记录 INFO 级日志。检查启动时注册的监听器，也要触发代码中可能稍后才注册监听器的场景。完成后正常停服。每次注册会输出一行含 `TWINSTAR_LISTEN/1` 的消息。可直接读取 `server/logs/latest.log`。汇总结果只显示文件名、行和列。原始日志还可能包含本机目录、玩家或其他插件的信息，分享时应只摘取所需记录。
3. 在 SDK 目录读取日志，可同时传入多个文件。只想看不同功能的区别时，把两份日志分开读取。确认后用普通 `build` 重新构建发行包。

```powershell
python -X utf8 -I -B .\ts.py events ..\server\logs\latest.log
```

| `effect` | 在固定版源码中应核对的条件 |
| --- | --- |
| `entity_grouping` | 上表第一行。该处理器存在时会阻止实体更新的分组计划 |
| `passive_block_writes` | 会被动修改方块的实体相关检查 |
| `creaking` | 嘎枝需要串行更新的相关检查 |
| `unclassified` | 没有命中上面三类，仍可能影响性能或其他行为 |

`observations` 为日志中出现的注册记录数。`sites` 按作者 ID、事件、文件位置和阻塞标记汇总。重复传入同一文件或把多次重启的记录合并会累加。它不统计事件触发次数，不测游戏刻用时，也不追踪处理器注销。诊断构建不对其他插件作推断。直接使用低层 `register_event`、未执行的代码路径、未启用诊断的依赖和被过滤的日志都可能漏记。日志没有有效记录时命令会报错。没有任何订阅的工程也可能产生这种结果。

## 独立插件回调会排队

这版 Pumpkin 的 Native WIT 宿主通过 `LegacySyncReentry` 共用一个入口许可。来自不同玩家、进入不同插件的独立调用也可能相互等待。同一调用链的嵌套 IPC 可沿用许可。即使南瓜仍在并行更新实体，一个慢回调也会拖延其他玩家的消息。原生直连和可选共享路由都受这个限制。

## 设计作者插件时

- 为明确的游戏语义选择事件。真正需要获知服务器确认的一次伤害时，使用对应的南瓜事件。客户端发来的自定义消息只能表达意图，不能证明命中。需要某类事件时保留它，并把可能影响告诉服主。
- 如果某项功能可以关闭，在 `on_load` 就决定是否注册相关处理器。不要用常驻全包监听观察一个自有频道。上行请求可以直接筛选 `PlayerCustomPayloadEvent`，也可以选择[共享订阅](CHANNELS.md)。这两个入口均不在上表的直接条件里。
- `blocking=false` 的观察者可以和其他观察者一起被等待。原生事件调用方仍可能等到它们都返回。避免在其中等待另一条玩家请求、做大量文件读写或等待持有相同锁的任务。只在很短的范围里取出必要的状态，离开锁后再调用宿主。
- 配置解析、组件模板检查、内容键解析等稳定工作尽量在加载时完成。运行时数字编号只在当前启动期间有效。多次相关读写跨越 `await` 时，重新检查依赖的条件。改变一个方块可用有预期旧值的 `set_block_state_if`，它不把背包、多个方块或插件文件合并成一个事务。
- 发送视觉反馈时由作者确定真正需要收到的玩家。只发给操作者可以直接调用玩家句柄。全服可见的演出仍应考虑维度、距离、跟踪范围、每条消息大小和发送频率。
- 区分进入处理器次数、进程开销、游戏刻时间和玩家等待时间。共享订阅在多插件合装时能减少无关作者回调，仍有一次插件间调用和重新查找玩家的成本。单个插件优先评估原生直连。

## 对照源码

相对于 Pumpkin 的 `crates/pumpkin-core/src`，查看 `world/entities/entity_islands.rs` 的 `plugins_observe_entity_ticks` 和 `plugins_observe_passive_block_writes`，以及 `world/mod.rs` 的 `plan_islands`。个别生物的额外判断在 `entity/mob/creaking.rs`。`plugin/mod.rs` 的 `has_handlers` 与 `dispatch_event` 分别负责检查监听器与等待处理器。
