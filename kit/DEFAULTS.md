# 作者声明的物品默认组件

当物品通过命令、配方、插件等不同路径创建时，共同的初始值应放在类型上。作者在 `twinstar.json` 的某个物品条目中填写可选的 `components`。不需要给每种创建方式注册处理器。此能力要求支持默认组件的 0.3 分支和 Fabric 前置，配套使用同一版本的三件运行文件。

| 需要保留的信息 | 放在哪里 |
| --- | --- |
| 两边都认识的物品键和最大堆叠 | `key` 和 `stack` |
| 这个类型的物品从任何普通创建路径获得的共同初始值 | `components` |
| 只有玩家手中这一件的磨损、附魔、作者记录 | Pumpkin `ItemStack` 及其组件补丁，参见[实例与模板](STACKS.md) |
| 模型资源、操作、反馈和行为 | 你的 Fabric 模组、数据包和南瓜插件 |

## 合成材料留下的物品

在物品条目声明 `{"key":"cobalt:charge","stack":16,"craft_remainder":"cobalt:case"}`。普通合成每消耗一件材料，按游戏的合成余物规则返还一件指定物品。目标可用原版物品、本模组物品或已在 `requires` 声明的模组物品，须写完整键，不能用空气或形成循环引用。这里不设置食用、饮用后的返还物，那由 `minecraft:use_remainder` 等使用逻辑决定。

## 声明一件可损耗的物品

以 `ts.py new cobalt ../cobalt` 的输出为例，保留模板的资源文件，将根目录的 `twinstar.json` 改成下面的内容。在 `client/resources/fabric.mod.json` 的 `depends` 中将 `twinstar` 改为 `">=0.3.0"`，并在现有作品升级协议时相应调整 `wire`。

```json
{
  "format": 1,
  "id": "cobalt",
  "wire": 1,
  "storage": 1,
  "requires": [],
  "items": [
    {
      "key": "cobalt:token",
      "stack": 1,
      "components": {
        "minecraft:rarity": "rare",
        "minecraft:max_damage": "192",
        "minecraft:damage": "0",
        "minecraft:enchantable": "{value:9}",
        "minecraft:custom_data": "{cobalt:{label:\"晨星\",weights:[3,6]}}"
      }
    }
  ]
}
```

每个值都是一个 **JSON 字符串，里面只放一个 SNBT 值**。例如 `"192"` 解码为 NBT 整数，`"rare"` 解码为字符串，`"{value:9}"` 解码为复合标签。要区分 NBT 的整数、浮点数、字节和长整数，应使用 SNBT 本身的类型后缀。外层用标准 JSON 转义。组件名使用完整的 `minecraft:` 键。最大堆叠、物品模型和基础名称由注册过程负责，不能再次覆盖 `minecraft:max_stack_size`、`minecraft:item_model` 和 `minecraft:item_name`。有 `minecraft:max_damage` 时 `stack` 应为 1。

在 SDK 目录执行 `python -X utf8 -I -B ts.py build ../cobalt`，将产物安装到新世界。`/give @s cobalt:token` 和 `twinstar::stack("cobalt:token", 1).await?` 取得同一个类型的默认组件。自定义客户端物品类时保留工厂收到的 `Item.Properties`。客户端会核对真正绑定后的组件，额外覆盖或丢弃声明会被拒绝。

## 配方结果和标签

普通配方在 `result` 填 `{"id":"cobalt:token","count":1}` 即可。无需在配方里重复设置默认组件。若要参与原版附魔候选，在作者数据包里把该物品键加入合适的原版物品标签。可参考[原版附魔台](STACKS.md#原版附魔台)，把里面的 `slate:token` 换成 `cobalt:token`。组件和标签不能自动提供自定义攻击、使用动作或特效。

## 数据归谁保存

世界在第一次接受类型时记录声明。每个物品栈通常只需保存完整键、数量和相对默认值的修改。以后载入时按键查找类型，再把已保存的改动应用到默认值上。因此把最大耐久从 192 改成 256 会改变旧物品的含义。

- 兼容性按物品完整键、组件键和 SNBT 原文检查。外层 JSON 的字段顺序和缩进无关。SNBT 字符串内部的空格、数字写法或复合标签字段顺序变化都会被视为修改。两端应安装同一份构建生成的配套文件。
- 现有世界不允许给旧键补加、替换或去掉默认组件。改 `wire` 不能改变旧物含义。需要新的默认值时可以添加新键，同时保留旧声明与读取逻辑。批量迁移旧物需要单独设计。不要编辑世界记录绕过检查。
- 物品 `get_components` 列举的是实例补丁。全新物品可以返回空列表，同时 `get_max_damage` 返回 192。查看实际值应使用对应的南瓜查询接口。写入实例补丁会覆盖同一组件的默认值，尤其要注意保留已有的 `custom_data` 字段。

## 组件支持范围

只适用于双端已有的持久化组件。服务器用南瓜原生 SNBT 和组件读取器，客户端用 Minecraft 内建注册表上下文和对应组件的编解码器，双方都检查重新编码的结果。`ts.py check` 只做清单形状与配套文件检查。数据规范化造成字段增减、类型不符、需要动态注册表上下文的值，或者某一端缺少实现，都可能失败。先在新世界检查启动日志与客户端注册结果。

食物示例为 `"minecraft:food":"{nutrition:5,saturation:3.2f}"` 和 `"minecraft:consumable":"{consume_seconds:1.25f}"`。沿用默认进食时长时，后一个值写 `"{}"`。省略默认动画、粒子与空效果列表等由客户端编码器自动省略的字段。

在上述物品的 `components` 中还可以加入 `"minecraft:use_remainder":"{id:\"minecraft:bowl\"}"` 指定剩余容器。需要让堆肥桶识别材料时可用 `"minecraft:compostable":"{layers:\"minecraft:compostable/always_add_one\"}"`。使用效果的结算时点见[作者手册](README.md#服务端)。

工具示例为 `"minecraft:tool":"{rules:[],can_destroy_blocks_in_creative:0b}"` 和 `"minecraft:repairable":"{items:\"minecraft:flint\"}"`。在工具规则和修复材料里引用单个原版类型时可以直接使用完整的资源名。这里在物品注册前解析，不能引用尚未注册的作者类型。

一项组件能通过编解码，不代表南瓜已实现该物品的全部游戏行为。这个声明也不会把某个原版物品的类、配方、标签或事件复制给你的物品。
