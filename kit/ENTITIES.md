# 独立实体和观察范围

## 按键名注册有持续时间的状态效果

在 `twinstar.json` 顶层加入 `effects`。例如 `"effects":{"nightfall:starlight":{"category":"beneficial","color":4899970}}`。可用类别为 `beneficial`、`harmful`、`neutral`。颜色使用 0 到 16777215 的 RGB 整数。26.4.1 有 41 个内建效果，宿主的 8 位编号还可容纳 215 个。作者只保存完整键名，编号在安装组合变化后可能改变。已有世界需要保留登记过的效果键。翻译键把路径中的斜杠换成点号，事件也会使用这个名称。同一模块内的 `a/b` 与 `a.b` 不能同时注册。

客户端可在语言文件里提供 `effect.nightfall.starlight` 和 `assets/nightfall/textures/mob_effect/starlight.png` 图标。默认前置提供一个有计时的 `MobEffect`。需要自己的客户端子类时，在 Fabric 的 `twinstar:effects` 入口实现 `dev.twinstar.api.EffectFactory`，返回符合声明的非瞬时实例。

```rust
if let Some(living) = player.as_entity().as_living() {
    let key = "nightfall:starlight";
    let changed = living.set_effect_by_key(key.to_owned(), Some((600, 0, false, false, true))).await;
    let active = living.get_effect_by_key(key);
}
```

五个参数依次为剩余游戏刻、等级偏移、环境标志、粒子和图标。持续时间为正数或 -1，等级偏移 0 对应 I。添加时沿用原版合并规则，返回值只表示当前生效的效果是否变化。持续更久的低等级效果可能返回 false，仍会在高等级效果结束后接续。清除用 `living.set_effect_by_key(key.to_owned(), None).await`。按完整键名枚举可用 `living.get_active_effect_keys()`，旧的枚举接口只认识原版类型。

计时和状态同步由南瓜负责。具体行为由作者根据事件和状态自行实现。这个声明不自动赋予属性修饰、周期伤害或治疗。

## 共享声明

在 `twinstar.json` 顶层加入 `entities` 数组。每个条目分配一个独立的 Java 实体类型。服务器实现移动、伤害等已有逻辑，作者控制生成、展示、目标和交互。

```json
{
  "key":"nightfall:visitor",
  "width":0.6,"height":1.2,"eye_height":1.0,
  "living":true,"mob":true,
  "tracking_range":5,"update_interval":3
}
```

宽高均在 1/256 到 64 之间，眼高在 0 到身高之间，默认是身高的 0.85 倍。追踪距离 1 到 32，更新间隔 1 到 1200，默认值如上。`living` 与 `mob` 默认为 false。普通实体、具有生命属性的实体，以及支持南瓜 Mob 接口的生物是三种持久身份。`mob` 要求 `living` 同时为 true。自定义生物没有作者未配置的特殊寻路目标、驯服或繁殖规则。

## Fabric 模组

在 `fabric.mod.json` 的 `entrypoints` 设置 `"twinstar:entities":["example.Entities"]`。实现 `dev.twinstar.api.EntityFactory`。工厂为当前作者的每一个键调用一次。使用 `spec.builder` 统一尺寸、追踪与类别，具体类由调用方指定。生命实体须向 Fabric API 注册默认属性。给每个类型提供自己的渲染器。

```java
public EntityType<?> create(ResourceKey<EntityType<?>> key, EntitySpec spec) {
    EntityType<Visitor> type = spec.<Visitor>builder(Visitor::new).build(key);
    FabricDefaultAttributeRegistry.register(type, Mob.createMobAttributes());
    return type;
}
```

`Visitor` 可以继承 `Mob` 并实现 `EntityState.Receiver`。为每个实例保留单独的 `private final EntityState state = new EntityState(this::decode);`，用 `public EntityState twinStarState() { return state; }` 返回。实现 `void decode(byte[] body)` 解码作者自己的公开状态。未收到快照时也要能渲染。不要把玩家名或数值编号当作持久身份。

## 原生插件

- `w.spawn_entity_by_key(key, pos, None, yaw, pitch).await` 按完整键生成。由服务器分配 UUID。自行传入 UUID 时确保唯一。返回空值时停止后续操作。
- `entity.get_type_key()` 提供完整键。扩展类型需要用完整键区分。同一 UUID 可在未来重新载入。不要跨卸载保留旧资源句柄。`as_living()` 与 `as_mob()` 等转换以实际类型为准，具体签名参见 [WIT](https://github.com/BaiLingzako/Pumpkin-TwinStar/blob/37e0e370761944851eb99a4a6ae0b8a0b1ee5e4c/crates/pumpkin-plugin-api/wit/plugin.wit)。
- `entity.set_tracking_data(&bytes)` 覆盖扩展实体的一份完整公开快照，最多 32767 字节。仅在变更时发送。晚进入观察范围的客户端也能拿到当前版本。繁忙、已移除、非扩展实体或超限时可返回 false。`entity.get_tracking_data()` 读取当前版本的内容。额外的私有数据可使用原生的命名空间存储。
- 短暂效果可用 `entity.send_tracking_payload(channel, &bytes)` 或已加载区块的 `chunk.send_tracking_payload(channel, &bytes)`。走原版观察列表，成功返回不保证有人收到。没有历史重放。用自有命名空间和 `BytesChannel.register` 或标准 Fabric API 接收，详见[通信](CHANNELS.md)。平台内部保留 `twinstar:entity_state`。
