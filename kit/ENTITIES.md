# 独立实体和观察范围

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
- `entity.get_type_key()` 提供完整键。扩展类型需要用完整键区分。同一 UUID 可在未来重新载入。不要跨卸载保留旧资源句柄。`as_living()` 与 `as_mob()` 等转换以实际类型为准，具体签名参见 [WIT](https://github.com/BaiLingzako/Pumpkin-TwinStar/blob/6286c1691fe39e5dc15ee6332644356675367e47/crates/pumpkin-plugin-api/wit/plugin.wit)。
- `entity.set_tracking_data(&bytes)` 覆盖扩展实体的一份完整公开快照，最多 32767 字节。仅在变更时发送。晚进入观察范围的客户端也能拿到当前版本。繁忙、已移除、非扩展实体或超限时可返回 false。`entity.get_tracking_data()` 读取当前版本的内容。额外的私有数据可使用原生的命名空间存储。
- 短暂效果可用 `entity.send_tracking_payload(channel, &bytes)` 或已加载区块的 `chunk.send_tracking_payload(channel, &bytes)`。走原版观察列表，成功返回不保证有人收到。没有历史重放。用自有命名空间和 `BytesChannel.register` 或标准 Fabric API 接收，详见[通信](CHANNELS.md)。平台内部保留 `twinstar:entity_state`。
