# 方块更新、持久数据和菜单

普通状态和模型见[方块](BLOCKS.md)。以下调用均来自[随附的 Native WIT](https://github.com/BaiLingzako/Pumpkin-TwinStar/blob/37e0e370761944851eb99a4a6ae0b8a0b1ee5e4c/crates/pumpkin-plugin-api/wit/plugin.wit)。Rust 使用下划线。客户端入口由 Fabric 发现。

## 一个有四个槽位的方块

```json
{
  "format":1,"id":"nightfall","wire":1,"storage":1,"requires":[],
  "items":[{
    "key":"nightfall:bench","stack":16,
    "block":{
      "properties":[],"entity":true,"slots":4,
      "wake_on":["place","inventory","neighbor"],
      "slot_access":[
        {"slots":[0,1],"insert":["up","player"],"extract":["player"]},
        {"slots":[2],"insert":[],"extract":[]},
        {"slots":[3],"insert":[],"extract":["down","player"]}
      ]
    }
  }],
  "menus":{"nightfall:work":4}
}
```

去掉 `menus` 就能只提供库存。不需要库存的方块实体可以省略 `slots`、`slot_access` 和 `inventory` 触发。没有方块实体的方块也能接收放置、邻居和计划更新。只有在需要存放数据时才加 `entity`。

- `slots` 是 1 到 256 的整数，槽号从 0 开始。每组列出至少一个槽号，不可重复。放入和取出分别声明。方向指**容器被访问的面**，可写 `up`、`down`、`north`、`south`、`west`、`east`，另有 `player` 表示菜单操作。未列出规则的槽允许所有方式，空方向数组表示不允许。上例中玩家能取第 0、1、3 号槽，顶部只能输入，底部只能拿第 3 号槽。
- 该规则约束玩家菜单及遵循南瓜有向库存接口的自动化。原生插件拥有直接读写能力。规则只判断槽位、访问方和方向。判断输入物品、匹配配方、完成条件、产量、退回和副作用由作者实现。
- 每个槽都是真实库存。即使不能拿取，里面的物品也可能参与比较器输出并在拆除时散落。虚拟预览请用自己的界面绘制。用 `sync` 或[频道](CHANNELS.md)传显示值，避免用额外的一份物品表示图标。

## 何时运行逻辑

在 `on_load` 用 `pumpkin_plugin_api::scheduler::schedule_repeating_task(1, 1, |server| async move { ... })` 安排有工作预算的任务。遍历 `server.get_all_worlds()` 得到每个 `w`。同一作者同一世界的消费者共享队列，每条只交付一次。

| 入口 | 语义 |
| --- | --- |
| `w.take_block_ticks(false, 64)` | 领取计划更新和 `wake_on` 通知。返回 `Vec<(BlockPos, u16)>`，第二项是领取时的状态 |
| `w.take_block_ticks(true, 64)` | 首次调用开启本作者在这个世界的随机采样。只处理 `random_ticks` 为真的状态。样本允许丢弃 |
| `w.schedule_block_tick(pos, expected, delay)` | 仅为已加载且符合预期的自有类型安排 1 到 255 个游戏刻后的更新。返回是否有计划挂起。同类型同位置已有计划时保留原到期时间 |
| `w.get_world_age()` | 当前世界年龄。长时间任务在 `data` 中保存目标时间，按剩余时间安排下一次更新 |

两种队列每次各最多检查 1024 条。无效记录会被过滤，空返回不代表再无积压。`wake_on` 通过相同的计划更新通知下一次检查，可能合并。已排期时不会提前。不要依据通知次数结算，用真实库存和持久状态决定下一步。同一位置和类型的更新在领取前合并，包括已到期还没领取的情况。要继续倒计时，先领取再安排下一次。在线存档、正常停服和卸载都按原生计划刻保存未交付的更新。已经领取的更新由作者负责完成或重新安排。旧存档中非空的库存启用 `inventory` 时，重新载入会要求复查。

种植可以用 `random_ticks` 和普通属性组合。检查土壤、光照、空间和当前状态后用 `w.set_block_state_if(pos, old, next, flags).await` 写入。新土壤允许原版作物生存与生长时，核对 `data/minecraft/tags/block/supports_crops.json` 和 `grows_crops.json`。用 `{"replace":false,"values":["nightfall:soil"]}` 加入自有土壤。让新作物维持原版耕地时用 `maintains_farmland`。单纯声明标签不会实现浇水、施肥、成熟或收获。

## 在新区块生成时写入

可以在原生插件里使用 Pumpkin 的世界生成扩展。对指定维度执行 `w.add_worldgen_worker(10, bytes, Vec::new(), OverlayPhases::FEATURES).await?`。其中 `bytes` 是独立 WebAssembly 模块的 `Vec<u8>`，`OverlayPhases` 在 `pumpkin_plugin_api::host::world`。模块随插件提供。普通地形仍由已有生成器处理，随后按优先级运行扩展。超平坦世界不支持这种覆盖，已有区块也不会重新生成。

- [上游 Rust 接口](https://github.com/BaiLingzako/Pumpkin-TwinStar/blob/37e0e370761944851eb99a4a6ae0b8a0b1ee5e4c/crates/pumpkin-worldgen-api/src/lib.rs)及 [C ABI](https://github.com/BaiLingzako/Pumpkin-TwinStar/blob/37e0e370761944851eb99a4a6ae0b8a0b1ee5e4c/crates/pumpkin-worldgen-api/include/pumpkin_worldgen.h) 随 SDK 提供。在本地也可用 Cargo 构建依赖 `wat = "=1.264.0"` 编译自己写的 WAT。使用 WAT 时导出 `memory` 和 `wg_generate_phase(i32)`。导入模块名为 `pumpkin`，FEATURES 对应 4。
- 按全名调用 `get_default_block_state`，或用 `resolve_block_state` 并传入 `"axis=y,visible=true"` 形式的属性。C ABI 的查询失败值为 -1，检查后再写。使用 `set_block_state_id` 时 X/Z 取本区块内的 0–15，Y 取世界高度。无物品方块同样可用。带库存方块会创建空的方块实体。
- 生成线程上只使用生成接口。放置分布可以从种子、区块坐标和群系推算。已有世界需补充内容时，可以在已加载区块使用普通世界入口，并用 `chunk.has_custom_data` / `set_custom_data` 记录作者自己的处理进度。拒绝写入和重复处理要自行考虑。

## NBT 和并发

`w.get_block_entity_nbt(pos)` 读取 Java 版未压缩、无根名 NBT 字节。`w.set_block_entity_nbt(pos, &bytes)` 是同步调用，返回 `Result<(), String>`。先确认区块已加载、物件仍匹配。在普通项目的 `server/Cargo.toml` 里可选用随附的上游库，其许可证见 [optional/LICENSE](https://github.com/BaiLingzako/Pumpkin-TwinStar/blob/37e0e370761944851eb99a4a6ae0b8a0b1ee5e4c/LICENSE)。示例假设 SDK 目录名为 `kit`，作者工程与它并列。

```toml
pumpkin-nbt = { path = "../../kit/optional/crates/pumpkin-nbt" }
```

```rust
use pumpkin_nbt::{Nbt, NbtCompound, deserializer::NbtReadHelperJava};
use std::io::Cursor;

let bytes = w.get_block_entity_nbt(pos).ok_or("gone")?;
let mut input = NbtReadHelperJava::new(Cursor::new(bytes.as_slice()));
let tag = Nbt::read_unnamed(&mut input)?.root_tag;
if tag.get_string("id") != Some("nightfall:bench") {
    return Err("wrong block".into());
}
let mut change = NbtCompound::new();
change.put_string("id", "nightfall:bench".to_owned());
for key in ["revision", "inventory_revision"] {
    change.put_long(key, tag.get_long(key).ok_or("missing version")?);
}
let mut data = tag.get_compound("data").cloned().unwrap_or_default();
data.put_long("due", w.get_world_age() + 30);
change.put_compound("data", data);
let encoded = Nbt::from(change).try_write_unnamed()?;
w.set_block_entity_nbt(pos, &encoded)?;
```

| 字段 | 意义 |
| --- | --- |
| `id` | 必填，同名的完整方块实体键。坐标由调用参数提供 |
| `data` | 服务端私有 compound。放计时、标记和作者自定义数据 |
| `sync` | 客户端公开 compound。跟随区块发送，更新时只向观察者同步。禁止放私密数据 |
| `revision` | Long，携带时会检查方块实体快照。用于防止旧状态覆盖更新或另一次放置 |
| `inventory_revision` | Long，独立跟踪物品变动，即使物品取出后又放回。写 `Items` 时必须提供。只改计时也可用来要求库存没变 |
| `Items` | 完整槽位快照，NBT 列表的每项有 `Slot` 字节、`id` 字符串、`count` 整数及可选 `components`。高槽号以 `slot as u8 as i8` 写入。省略空槽。空列表清空库存 |

至少提供 `data`、`sync`、`Items` 之一。每个传入的字段整体替换，省略字段保留。在一次写入内同时检查两个版本和所有槽位。遇到忙、版本变化、方块已拆除等错误，重读并重新判断。不要原样重放过期请求。一次写入的范围限于这一个方块实体。玩家背包、多个方块和外部文件没有共同事务。只针对一个槽位的普通访问可用 `w.get_block_container(pos)` 后取 `.get_inventory()`。多次 `set_item` 之间允许出现其他操作。最后一个玩家离开视野不等于区块卸载。拆除或卸载后，旧库存句柄会失效，下一次访问重新按坐标获取。

Fabric 默认的 `StateEntityBlock` 与 `SyncedBlockEntity` 会注册同名的方块实体类型。用 `snapshot()` 得到公开部分的副本，用 `changes()` 检查是否有更新。自定义实现时，在 `BlockFactory` 返回实现 `EntityBlock` 的方块并按需覆盖 `createBlockEntityType`。渲染器、动画与临时消息处理都属于作者模组。

### 放置时带入公开数据

玩家用物品放置已登记的扩展方块实体时，物品组件 `minecraft:block_entity_data` 可以携带初始的 `sync`。例如 `{id:"example:display",sync:{color:3}}`。使用方块实体的完整键，保持与所放方块同名。放置成功时公开值随方块一起写入。新实例的私有 `data` 和库存从空开始，版本由服务端生成。拆除时要保留哪些字段由作者决定。

公开值可能随复制物品再次出现。按来源校验类型、范围和数量，不能用它证明所有权或授权发奖。延迟任务只存在内存里。需要跨重启处理的状态应随方块保存，恢复时检查版本，并在同一次方块实体写入中清除已处理的标记。

## 菜单与预测

`w.open_block_container(pos, player.as_entity(), title, columns).await` 可以打开原版网格。5 格用 5 列，9 格可用 3 或 9 列，18、27、36、45、54 格用 9 列。其他尺寸用自定义菜单。返回 `Option<u8>`，成功时是当前窗口编号。

让 `fabric.mod.json` 的 `entrypoints` 包含 `"twinstar:menus":["example.Menus"]`。该类实现 `dev.twinstar.api.MenuFactory`，给每个 `MenuSpec` 构造普通 `MenuType`，按清单的槽数创建菜单。构造器由 Fabric API 开放。用 `ts.py build` 或已配置 Fabric API 的 Loom 编译。不要重复注册菜单类型。

```java
public MenuType<?> create(ResourceKey<MenuType<?>> key, MenuSpec spec) {
    return new MenuType<WorkMenu>((id, player) -> new WorkMenu(
        BuiltInRegistries.MENU.getValue(Identifier.parse(spec.key())),
        id, player, spec.slots()), FeatureFlags.VANILLA_SET);
}
```

- `WorkMenu extends AbstractContainerMenu`，构造器接收 `MenuType<?>`、`int`、`Inventory` 和 `int`。调用 `super(type, id)`，用 `new SimpleContainer(count)` 按序建立容器的 0 到 count−1 号槽，再调用 `addStandardInventorySlots(player, x, y)` 追加 27 个背包槽与 9 个快捷栏槽。自定义 `Slot` 时可从 `BlockFactory.create` 收到的 `BlockSpec` 查询 `access(i).mayPlace()`、`mayPickup()`。取放、Shift 移动及快捷键预测应与服务器一致。
- 在 Fabric 客户端初始化时向 `BuiltInClientRegistries.MENU_SCREEN` 注册同键的 `MenuScreens.ScreenConstructor<WorkMenu, WorkScreen>`。画面继承 `AbstractContainerScreen<WorkMenu>`。服务端发送标准开窗包。额外参数走自己的频道，不能要求 `ExtendedMenuType` 的附加数据。
- 原生插件调用 `w.open_block_menu(pos, player.as_entity(), TextComponent::text("Work"), "nightfall:work".into()).await`。调用方必须拥有菜单键，槽数必须等于该方块的实际库存。涉及按钮或槽位的请求，服务端以 `w.get_open_block_menu(player.as_entity())` 校验当前 `(key, pos, screen_id)`，再检查权限、输入、库存版本和业务条件。空返回时放弃本次操作。
