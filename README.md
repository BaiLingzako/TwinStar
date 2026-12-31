<img align="right" src="brand/TwinStar-Fabric.png" width="84" alt="双子星标志">

# 双子星 TwinStar

在 Pumpkin 服务器里制作需要客户端配合的新内容。你写一个 **Fabric 模组**和一个 **Pumpkin 原生插件**，用同一份清单登记双方都要认识的物品、方块、实体和菜单。双子星负责注册、连接校验和世界记录。交互规则、界面、消息格式与玩法归你。

**开发预览** · Minecraft Java 26.4.1 · Windows x64 · Fabric Loader 0.20.1 · Fabric API 0.170.1+26.4.1

[搭建双端环境](docs/BUILD.md) · [作者手册](kit/README.md) · [能做什么](#按开发任务查资料) · [性能和已知限制](docs/VALIDATION.md)

## 先看一个例子

想做一块能在两种外观间切换的砖，可以直接读[示例声明](kit/block/twinstar.json)、[Fabric 方块](kit/block/client/src/Tiles.java)和[服务端交互](kit/block/server/src/lib.rs)。示例把 `side` 声明成 `dawn` 与 `dusk` 两种状态。插件在玩家右键时读出旧状态，只有方块仍处于该状态才写入新值。客户端按[方块状态资源](kit/block/client/resources/assets/@ID@/blockstates/tile.json)选择模型。

已有配套 SDK 的作者，在 **SDK 目录**用 PowerShell 执行下面的命令。第一次运行前准备好 JDK 25、Python 3.11+ 和 Rust stable MSVC。目标目录须尚未存在。只有仓库源码时，请先完成[构建和依赖准备](docs/BUILD.md)。

```powershell
python -X utf8 -I -B .\ts.py new nightfall ..\nightfall --block
python -X utf8 -I -B .\ts.py build ..\nightfall
python -X utf8 -I -B .\ts.py check ..\nightfall\target\twinstar\nightfall
```

`build` 使用本机缓存离线编译。缺少 Rust 依赖时，按[首次编译说明](docs/BUILD.md#首次编译作者项目)准备缓存。检查结果应有 1 个物品、1 个方块和 2 个状态。将下列文件合入测试环境，在控制台执行 `give 玩家名 nightfall:tile 3`。放置方块，右键切换外观，再重启检查状态。

| 在 `nightfall/target/twinstar/nightfall/` 中 | 安装位置 |
| --- | --- |
| `client/mods/nightfall.jar` | 每位玩家的 Fabric 实例 `mods/` |
| `server/plugins/ts_nightfall.dll` 和同名 `.json` | 服务端 `plugins/` |
| `world/datapacks/nightfall/` | 实际世界目录中的 `datapacks/nightfall/` |

修改作者项目只需重建和更新自己的文件。安装组合变化后完整重启，先在世界副本核对。

## 按开发任务查资料

| 你要实现的功能 | 从哪里开始 |
| --- | --- |
| 新建工程，或接入现有 Fabric 模组和 Pumpkin 插件 | [项目结构、依赖、协议与存储版本](kit/README.md) · [接入现有工程](kit/README.md#接入已有工程) |
| 自定义物品、食物、耐久和合成返还 | [物品默认组件](kit/DEFAULTS.md) · [物品栈、精确配方和附魔](kit/STACKS.md) |
| 方块外观、朝向、亮度、硬度和碰撞 | [状态及物理](kit/BLOCKS.md) · [可编译的方块工程](kit/block/) |
| 带库存的机器、玩家和漏斗的槽位权限、界面 | [四槽示例、存档、菜单与预测](kit/STATE.md) |
| 放置、邻居更新、随机刻、计划刻、自然生成 | [更新时机](kit/STATE.md#何时运行逻辑) · [新区块生成](kit/STATE.md#在新区块生成时写入) |
| 独立实体、生物、状态效果、向观察者发消息 | [注册、追踪与公开数据](kit/ENTITIES.md) |
| 自定义双向协议、按钮请求和特效 | [频道与编解码](kit/CHANNELS.md) · [原生监听](kit/template/server/src/lib.rs) · [可选共享订阅](kit/routed/lib.rs) |
| 合装、升级、备份、检查旧世界 | [兼容检查](kit/README.md#对照已有世界) · [分装客户端与服务端](kit/README.md#多份作品一起分发) |
| 控制回调负担，避免影响实体并行 | [事件选择与诊断](kit/PERFORMANCE.md) · [实测范围](docs/VALIDATION.md) |

想先做物品和网络，可用 `new aurora ..\aurora` 生成[原生通信示例](kit/template/)，或加 `--routed` 改用共享订阅。两种方式都由作者定义消息。由服务器核实玩家、手持物、距离和操作条件，再改变世界。

## 谁负责什么

| 组件 | 职责 |
| --- | --- |
| [Pumpkin-TwinStar 分支](https://github.com/BaiLingzako/Pumpkin-TwinStar) | 在世界加载前接入共享类型，让区块、背包、容器和存档能使用它们。版本由 [pumpkin.rev](pumpkin.rev) 固定 |
| [原生插件 twinstar.dll](native/) | 核对安装组合与连接声明，为选择共享订阅的插件分发消息 |
| [Fabric 前置 twinstar.jar](client/) | 接入客户端注册表，发现作者提供的工厂，在进入世界前完成协商 |
| 作者项目 | 定义模型与渲染、GUI、交互、AI、配方和业务数据。仍可直接使用 [Pumpkin 原生接口](https://github.com/BaiLingzako/Pumpkin-TwinStar/blob/37e0e370761944851eb99a4a6ae0b8a0b1ee5e4c/crates/pumpkin-plugin-api/wit/plugin.wit)和 Fabric API |

## 适用范围

- 参加游戏的玩家需要安装对应的客户端内容。原版 Pumpkin 无法单独承担这里的共享注册，现成 Java 服务端模组也无法直接放进 Pumpkin 运行。
- 开发预览阶段不承诺跨版本兼容。升级可能需要重编作者项目或新建世界。世界用完整键名识别类型。数字编号会随安装组合变化。当前支持兼容追加，移除旧作者、改名或改变存储格式前需要单独迁移。请保留完整世界和作者数据备份。
- 原版炉具执行动态配方、增量授予配方后的显示顺序，以及部分原生事件的串行行为仍有限制。请先查看[验证记录](docs/VALIDATION.md)，用独立世界试用。只加载可信来源的原生插件。

## 项目与许可

[Pumpkin 上游](https://github.com/Pumpkin-MC/Pumpkin)及其[分支许可证](https://github.com/BaiLingzako/Pumpkin-TwinStar/blob/37e0e370761944851eb99a4a6ae0b8a0b1ee5e4c/LICENSE)随服务端代码保留。SDK 中上游组件附各自许可。双子星自有代码、文档和标志采用 [MIT 许可证](LICENSE)。
