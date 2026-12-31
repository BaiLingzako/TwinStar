# 让作者发放的具体物品带上组件

共享清单让两边认识同一种物品。物品栈还能单独持有一份组件数据，南瓜叫它 `patch`。同一个键下，两件物品可以有不同耐久、附魔、作者记录。数据写在物品本身，玩家间转交无需依赖上一个持有人的 UUID。

直接使用南瓜 `ItemStack` 的接口即可。如果需要批量创建相同初始数据，或者担心字段存不回去，可以选择 `twinstar::StackTemplate`。它只在作者调用时执行。没有后台监听、轮询、随玩家进服批量补写或客户端专用协议。

## 用原生 NBT 类型创建模板

在清单中声明 `{"key":"slate:token","stack":1}`，正常提供物品资源。以下函数可以直接放进作者插件。示例数字和标签使用当前固定版 Pumpkin 的格式。

```rust
use pumpkin_plugin_api::{
    Result,
    persistent_data::{int_tree, long_tree, string_tree},
};
use twinstar::{StackTemplate, nbt::{compound, list}};

async fn token() -> Result<StackTemplate> {
    let details = compound([
        ("weights", list([int_tree(3), int_tree(6)])?),
        ("edition", long_tree(901)),
    ])?;
    StackTemplate::from_components("slate:token", [
        ("minecraft:rarity", string_tree("rare")),
        ("minecraft:max_damage", int_tree(192)),
        ("minecraft:damage", int_tree(7)),
        ("minecraft:enchantable", compound([("value", int_tree(9))])?),
        ("minecraft:custom_data", compound([("slate", details)])?),
    ]).await
}
```

在 `on_load` 里调用一次 `let template = token().await?;`，把它作为字段交给自己的处理器。需要生成物品时使用 `let item = self.template.create(1).await?;`。这会返回一个独立的 Pumpkin `ItemStack`。修改这份物品不会修改模板。用原生背包接口发放时要处理剩余物品，避免直接覆盖已有物品的槽位。模板持有本插件的宿主句柄，应随插件释放，不要跨动态库传递或将句柄写入存档。

| 入口 | 会检查什么 |
| --- | --- |
| `nbt::compound`、`nbt::list` | 合并上游 `NbtTree` 并重新计算引用，拒绝重复字段、混合列表类型、越界引用和过多节点 |
| `StackTemplate::from_components` | 校验扩展键与堆叠上限，交给宿主读入，再和宿主导出的持久化 NBT 逐项比对。忽略复合标签的字段顺序，保留数值类型和列表顺序 |
| `StackTemplate::capture(&stack).await` | 从已有栈取一份独立样本，经过宿主保存和重读，再让南瓜比较物品和组件。已被上游 setter 忽略的输入无法事后发现 |
| `template.create(count).await` | 在样本允许的数量范围内调用南瓜 `with_count`，不再解析 NBT |

上游 WIT 的 `get_components` 只列出栈上追加的组件。`set_component` 接受 Pumpkin 协议编码的字节，遇到无法解码的数据可能直接忽略。上面的模板改走持久化 NBT 路径，适合需要严格检查的配置。组件被正常化、补字段或省去默认值也会造成严格比对失败。可用 `to_nbt` 查看宿主实际格式，或自行构造并用 `capture` 保存宿主已经接受的内容。

## 数据包配方书

进服或重载后，客户端按完整配方表展示原版和数据包配方。普通有序、无序合成可在容得下全部材料的网格操作。只在玩家真正取走结果时结算。不要把客户端看到的顺序号保存为配方键。上游的单条 `/recipe give` 和知识之书可能重排动态条目，导致点击时选中别的配方。需要稳定对应时使用完整下发。

数据包里的熔炼条目可以出现在书中。固定版本的原版炉具只执行内建配方，不能据此判断新条目可用。下方的精确合成也不会自动出现在配方书中。

## 按物品与组件匹配无序合成

在插件启用阶段，向 `ctx.get_server().register_stack_recipe(inputs, output).await?` 传入 1 到 9 组 `(ItemStack, Option<ItemStack>)`。每组第一项是匹配单个格子的样本，第二项指定留在该格的物品。两者数量均为 1。没有指定时沿用材料的普通合成余物。产物可以堆叠到自身上限。

```rust
let tool = ItemStack::new("minecraft:iron_axe", 1);
tool.set_damage(1).await;
let worn = ItemStack::new("minecraft:iron_axe", 1);
worn.set_damage(2).await;
ctx.get_server().register_stack_recipe(
    vec![(tool, Some(worn)), (ItemStack::new("minecraft:clay_ball", 1), None)],
    ItemStack::new("slate:token", 1),
).await?;
```

格子顺序和堆叠数量不影响匹配。物品与组件必须完全一致，多出一件不同的附魔也会使样本失配。上例只接受磨损值为 1 的斧头。注册时复制样本，拒绝无法保存的物品、重复输入以及返还物和全部材料完全相同的配方。每次批量移取或丢弃最多执行 255 次，防止多条配方交替返还同一批材料。表在启动后固定，合成时无需回调插件。此接口不向客户端配方书添加条目。避免与已有配方使用相同原料，原版匹配优先。

## 原版附魔台

`enchantable` 决定附魔能力。是否进入某种附魔的候选集，还要看物品标签。在作者工程的 `datapack/` 中提供有效的 `pack.mcmeta`，并在下面三个文件中各放入同一段 JSON。保持 `replace` 为 false，以保留其他作者和原版的成员。

- `data/minecraft/tags/item/enchantable/sharp_weapon.json`
- `data/minecraft/tags/item/enchantable/melee_weapon.json`
- `data/minecraft/tags/item/enchantable/durability.json`

```json
{"replace":false,"values":["slate:token"]}
```

选择适合你作品的标签。在此版本中，锋利检查 `sharp_weapon` 和 `melee_weapon`。`durability` 让物品参与相应的耐久类候选。安装数据包后重启，使用插件从模板创建的那一件物品。玩家自己在原版附魔台放入物品与青金石并选择。实测出现过锋利 I，选项受附魔种子等因素影响。示例没有提供武器攻击属性或额外战斗效果。

## 使用边界

- 上面设置的是某一件物品的数据。`/give`、创造栏和普通配方不会调用你的模板。需要让此类型的每件物品都从同一份初始值开始时，在清单中声明[类型默认组件](DEFAULTS.md)。
- 此版本的 Pumpkin 在载入普通数据包配方时只保留结果的物品键和数量。普通 WIT 配方也会丢弃结果栈组件。需要保留具体物品时可用上面的无序合成注册。`ts.py check` 会提示识别到的配方 `result.components`。警告不改变配方。
- 具体组件仍依赖 Pumpkin 的读写、同步和行为实现。模板通过不保证客户端可以解释任意数据，也不保证游戏逻辑完整。只从可信配置创建模板，玩家发来的数据仍由作者校验。
