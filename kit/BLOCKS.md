# 给自己的 Fabric 模组和南瓜插件加一个方块

使用同一版本的运行三件套和 SDK。实心立方体与离散属性从 0.2 起提供。先按[作者手册](README.md)准备开发环境。宿主在第一次读世界前注册物品、方块和状态。前置按相同顺序在 Fabric 中注册。作者可以任选游戏事件、客户端入口和自己的 Play 协议。

## 从一个可以玩的工程开始

在 SDK 目录执行以下两条命令。请使用尚未创建的目标目录。

```powershell
python -X utf8 -I -B .\ts.py new nightfall ..\nightfall --block
python -X utf8 -I -B .\ts.py build ..\nightfall
```

打开 `../nightfall/target/twinstar/nightfall/`。把 `client/mods` 和 `server/plugins` 合入运行包两侧。把 `world/datapacks/nightfall` 放到 `server/twinstar-world/datapacks/nightfall`。使用其他世界名时相应调整。启动后在控制台执行 `give 玩家名 nightfall:tile 3`。放置晨昏砖，直接右键切换两个外观，潜行时交给正常放置流程。用生存模式挖掘会掉落这块砖。示例的掉落表没有要求保留颜色。

改动一份作者工程后，重新构建和替换该作者的文件即可。更新清单前先核对旧世界约束。平台三件套没有写入这个例子的名字、外观或交互步骤。

## 共享声明

下面是 `twinstar.json` 的一条 `items` 元素。每个写有 `block` 的物品条目注册一个完整资源键相同的方块和一个 BlockItem。它们在各自的注册表分配独立编号。只想要普通物品时省略整个 `block` 字段。

```json
{
  "key": "nightfall:tile",
  "stack": 32,
  "block": {
    "properties": [
      {"name": "side", "values": ["dawn", "dusk"], "default": "dusk"}
    ]
  }
}
```

- `"properties":[]` 表示单状态。多个属性得到所有取值组合。两个值乘三个值就是六个状态。属性按名字升序排列，单个属性的值按声明顺序排列。名字满足 `[a-z][a-z0-9_]{0,63}`，值是满足 `[a-z0-9_]{1,64}` 的字符串，每个属性至少两个不重复的值。默认值必须属于值域。
- 同一安装中最多追加 27,695 个状态。上游占 37,840 个，65535 留作越界值。达到表示上限不代表客户端有足够内存加载所有模型。把颜色、朝向等有限选择用作状态。玩家名、计时、物品清单等由作者另行存储。
- 数字编号只能在当前启动中使用。持久化用完整键和属性名值对。给已有世界加包或加键时旧数字可能改变。现有声明的类型、堆叠、属性、取值顺序和默认值必须保留。重排属性的书写顺序不改变语义。改动旧定义、删除类型和数据迁移尚未支持。
- 模块顶层还可声明 `"blocks":{"nightfall:sprout":{"properties":[]}}`。这些方块没有绑定物品，需要作者自行处理放置和掉落。禁止与同名 `items[].block` 重复登记。生长阶段、朝向等状态由作者更新。放置默认使用默认值，可用 `minecraft:block_state` 保存某件物品的覆盖值。
- [方块实体、菜单和更新](STATE.md) 使用同一份方块声明。`entity` 和 `slots` 一经写入世界的注册记录就不要再改。修改客户端和服务端行为约定时同步提升 `wire`。

命令和结构模板也使用这些名称。例如 `/setblock ~ ~ ~ nightfall:tile[side=dawn]`。`/execute if block ~ ~ ~ nightfall:tile[side=dawn]` 只比较明确写出的属性。结构 NBT 的调色板使用 `Name` 和 `Properties`，属性值用字符串。未声明的属性和值会使载入失败。

## 形状与物理

`physics` 写在方块定义内，省略时采用普通黏土的完整立方体。下面的例子可以放在 `blocks` 下作为一个无物品方块的值。

```json
{
  "properties":[{"name":"age","values":["0","1","2"],"default":"0"}],
  "physics":{
    "hardness":0,"resistance":0,"transparent":true,
    "collision":[],"outline":[[2,0,2,14,4,14]],"random_ticks":true,
    "variants":[
      {"when":{"age":"1"},"outline":[[1,0,1,15,9,15]]},
      {"when":{"age":"2"},"outline":[[0,0,0,16,14,16]],"random_ticks":false}
    ]
  },
  "wake_on":["neighbor"]
}
```

- 一个盒子的六个整数依次为最小 x、y、z 和最大 x、y、z，范围 0 到 16，三条边长度均须大于零。多个盒子取并集。`collision` 是碰撞形状。`outline` 是选中形状，省略时跟随该状态的碰撞形状，最终不能为空。无碰撞时单独写选中形状。模型由 Fabric 资源控制。
- `light` 为 0 到 15 的整数。`random_ticks` 为布尔值。`variants` 只覆盖这两项及两种形状。`when` 是非空的属性子集，全部相等才匹配。按数组顺序逐字段覆盖，没写的字段保留。`transparent` 关闭遮挡，`requires_tool` 声明需要合适工具。具体工具与挖掘等级还需数据包标签。
- `hardness` 允许 -1 或非负数，`resistance` 非负。`friction` 为正，`speed` 与 `jump` 非负。`bounce_restitution` 与 `fall_distance_reduction` 取 0 到 1。均为有限数值，整类方块共享。交互、声音、方块支撑规则及行为取决于对应游戏实现和作者逻辑。

- `replaceable` 为布尔值，允许新方块替换当前状态。默认为 false。
- `fluid` 默认 `"empty"`。固定水源用 `"water"`。可装水、取水用 `"waterlogged"` 并在 `properties` 中声明 `{"name":"waterlogged","values":["true","false"],"default":"false"}`。有这个名字的普通属性不会自动启用流体。生存条件、可放置的位置、浸水后的业务规则仍由作者决定。

## 客户端

`client/resources` 下是正常的 Fabric 资源。参考 [blockstates/tile.json](block/client/resources/assets/@ID@/blockstates/tile.json) 和 [items/tile.json](block/client/resources/assets/@ID@/items/tile.json)。示例借用游戏自带模型，作者可以提供自己的模型、纹理、语言和渲染代码。物品模型可与放置后的模型不同。方块物品沿用 `block.nightfall.tile` 作为默认译名。为每个合法状态提供匹配的变体或 multipart 定义。

默认实现 `dev.twinstar.api.StateBlock` 通常用 `Property<String>` 实现属性。启用 `fluid: "waterlogged"` 时，含水属性使用原版 `BlockStateProperties.WATERLOGGED`。自定义工厂可以继承 `StateBlock.Waterlogged` 或 `StateEntityBlock.Waterlogged`，也可以自行实现 `SimpleWaterloggedBlock` 并满足同样的形状和流体约定。可在游戏事件中通过 `BuiltInRegistries.BLOCK.getValue(Identifier.parse("nightfall:tile"))` 取对象。方块、状态、物品均可经正常的游戏注册表查到。清单里的键不要在自己的初始化代码中重复注册。

[示例工厂](block/client/src/Tiles.java)可以删除，同时去掉 `fabric.mod.json` 中的 `twinstar:blocks` 入口即可使用相同的默认实现。希望提供自己的类时保留该入口，实现 `dev.twinstar.api.BlockFactory`。可继承 StateBlock 或直接返回满足声明的 Block 子类。默认参数里已设置完整键。还可重写 `createItem` 返回绑定该块的 BlockItem 子类。普通物品仍使用 `twinstar:items`。其他 `client` 入口、Fabric 事件和独立的网络频道可照常使用。

## 服务器

见[可以直接编译的作者代码](block/server/src/lib.rs)和[本版 WIT](https://github.com/BaiLingzako/Pumpkin-TwinStar/blob/37e0e370761944851eb99a4a6ae0b8a0b1ee5e4c/crates/pumpkin-plugin-api/wit/plugin.wit)。示例仅依赖南瓜的 Native WIT API，不需要编写自定义游戏包。平台为安装组合做一次注册和进服协商，之后逻辑由插件执行。

| 调用 | 语义 |
| --- | --- |
| `world::get_block_by_name("nightfall:tile")` | 取得方块定义，包括 `id`、`item_id`、`default_state_id` 和 `state_ids`。扩展键包含命名空间 |
| `world::resolve_block_state(key, &[("side".into(), "dawn".into())])` | 得到当前运行时编号。扩展块省略的属性取默认值，非法的键值或重复属性返回 `None` |
| `world::get_block_properties(raw)` | 读回字符串键值对。无属性和未知编号都可返回空列表，可先用 `world::get_block_from_state_id(raw)` 确认身份 |
| `player.get_world().get_block_state_id(pos)` | 查询服务器该位置的状态快照 |
| `world.set_block_state_if(pos, old, next, flags).await` | 本分支在 Native WIT 中增加的单格条件写入。仅在当前状态仍为 old 且确实写入不同值后返回 true |

在 `on_load` 解析固定的状态，游戏事件里尽早按完整键和事件种类筛选。可用 `PlayerInteractEvent` 处理普通右键，也可以使用自己的消息触发。消息中传来的玩家、坐标、权限、物品和动作都需要服务器核验。`Hand::Right` 在这个版本的交互中对应主手。处理两只手时避免一次输入执行两遍。阻塞事件内取消默认动作需要把事件写回。示例明确处理了 `event.set` 的结果。

**一次右键可能带来两次主手事件。** 在 26.4.1 上，按一次右键可能先发 `use_item_on`，再用同一只手发 `use_item`，最后尝试副手。南瓜处理后一条主手消息时也会做射线检测，命中方块后同样派发 `RightClickBlock`。仅判断主手仍可能重复写入。

需要逐次执行的操作由作者选一条路径提交。在 Fabric 端明确处理自己接管的动作，避免客户端继续尝试其他用法。若使用作者频道，服务端只在该频道提交这次变化，并校验可达性、手中物品及当前状态。需要重试时可携带请求编号，对重复请求复用已有结果。固定时间内忽略全部点击会丢失相邻的合法输入。

对正常游戏内修改使用世界入口。常用标志是 `BlockFlags::NOTIFY_NEIGHBORS | BlockFlags::NOTIFY_LISTENERS`。底层区块修改没有等价的世界通知、邻居和光照语义。不要跨区块卸载长期持有旧句柄。条件写入失败时重新读取或放弃操作。它只比较一个位置此刻的状态编号，不能识别先挖掉又放回同样状态的情况，也不能一起提交背包、其他坐标或外部文件。

## 掉落和存储

在工程的 `datapack/` 里提供完整数据包，含 `pack.mcmeta` 和 `data/<命名空间>/loot_table/blocks/<路径>.json`。打包器将目录放入构建产物的 `world/datapacks/<作者名>/`。两端都注册方块不等于自动有掉落。需要掉落时由作者提供规则。安装或更新数据包后停服重启，检查加载日志。数据包不参与客户端模型校验。

游戏版本和数据格式必须与固定版相符。例如希望蓝色方块被挖后保留属性，可让掉落项检查 `minecraft:block_state_property`，再用 `minecraft:copy_state`。这是固定版 Pumpkin 在 `entries` 中可读取的一个例子。对应的方块应声明 `frame` 与 `tone` 两个属性，并提供指定取值。示例的晨昏砖只有一个 `side` 属性，使用前需相应改写。

```json
{
  "type": "minecraft:item",
  "name": "mosaic:tile",
  "condition": {
    "type": "minecraft:block_state_property",
    "block": "mosaic:tile",
    "properties": {"frame": "off", "tone": "blue"}
  },
  "modifier": {
    "type": "minecraft:copy_state",
    "block": "mosaic:tile",
    "properties": ["frame", "tone"]
  }
}
```

没有匹配时这项不掉物品。匹配后状态放在物品的 `minecraft:block_state` 组件里。带不同属性的物品可能无法合堆。重新放置时会用这些属性解析当前安装的编号。

当前对外只支持 Java 版与 PUMP 世界。请先开新测试世界。用 `stop` 正常停服备份整个目录，保留作者自己的数据。平台只维护可共享的类型和存档要求。任意模组私有文件、跨区块操作和崩溃时多个文件的一致性仍需单独设计。
