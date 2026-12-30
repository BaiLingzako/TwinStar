package dev.twinstar.core;

import dev.twinstar.api.ItemFactory;
import dev.twinstar.mixin.RegistryKeyBinding;
import dev.twinstar.api.BlockFactory;
import dev.twinstar.api.BlockSpec;
import dev.twinstar.api.BlockPhysics;
import dev.twinstar.api.StateBlock;
import dev.twinstar.api.StateEntityBlock;
import dev.twinstar.api.SyncedBlockEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.Items;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStackTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** A client-only mod with a main entrypoint so item registration precedes registry freeze. */
public final class TwinStar implements ModInitializer {
    private static Map<String, Integer> unboundDefaults;
    private static final ItemDefaults DEFAULTS = new ItemDefaults();

    record Hello(long nonce) implements CustomPacketPayload {
        static final Type<Hello> TYPE = new Type<>(Identifier.parse("twinstar:hello"));
        static final StreamCodec<FriendlyByteBuf, Hello> CODEC = StreamCodec.of(
                (out, value) -> out.writeByte(1).writeLong(value.nonce()), in -> new Hello(Handshake.readHello(in)));

        @Override public Type<Hello> type() { return TYPE; }
    }

    record Reply(long nonce, byte[] report) implements CustomPacketPayload {
        static final Type<Reply> TYPE = new Type<>(Identifier.parse("twinstar:reply"));
        static final StreamCodec<FriendlyByteBuf, Reply> CODEC = StreamCodec.of(
                (out, value) -> out.writeByte(1).writeLong(value.nonce()).writeBytes(value.report()),
                in -> {
                    if (in.readUnsignedByte() != 1) throw new IllegalArgumentException("Invalid TwinStar version");
                    return new Reply(in.readLong(), Handshake.readReport(in));
                });

        @Override public Type<Reply> type() { return TYPE; }
    }

    private static void registerBlock(Identifier name, BlockSpec spec, BlockFactory factory) {
        Catalog.require(!BuiltInRegistries.BLOCK.containsKey(name), "Duplicate block " + name);
        var blockKey = ResourceKey.create(Registries.BLOCK, name);
        var defaults = BlockBehaviour.Properties.ofFullCopy(Blocks.CLAY).setId(blockKey);
        PhysicsReader.apply(defaults, spec.physics());
        boolean waterlogging = spec.physics() != null && spec.physics().fluid() == BlockPhysics.Fluid.WATERLOGGED;
        Block block;
        if (factory != null) {
            block = factory.create(blockKey, defaults, spec);
        } else if (waterlogging) {
            block = spec.entity() ? new StateEntityBlock.Waterlogged(defaults, spec)
                    : new StateBlock.Waterlogged(defaults, spec);
        } else {
            block = spec.entity() ? new StateEntityBlock(defaults, spec) : new StateBlock(defaults, spec);
        }
        Catalog.require(!waterlogging || block instanceof net.minecraft.world.level.block.SimpleWaterloggedBlock,
                "Expected SimpleWaterloggedBlock for " + name);
        Catalog.require(block != null, "Block factory returned null for " + name);
        Registry.register(BuiltInRegistries.BLOCK, blockKey, block);
        if (spec.entity()) {
            Catalog.require(block instanceof net.minecraft.world.level.block.EntityBlock,
                    "Expected EntityBlock for " + name);
            var typeKey = ResourceKey.create(Registries.BLOCK_ENTITY_TYPE, name);
            Catalog.require(!BuiltInRegistries.BLOCK_ENTITY_TYPE.containsKey(name),
                    "Duplicate block entity " + name);
            var type = factory == null ? SyncedBlockEntity.typeFor(block)
                    : factory.createBlockEntityType(typeKey, block);
            Catalog.require(type != null && type.isValid(block.defaultBlockState()),
                    "Invalid block entity type for " + name);
            Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, typeKey, type);
        }
    }

    @Override
    public void onInitialize() {
        var loader = FabricLoader.getInstance();
        Catalog catalog = Catalog.discover(loader.getAllMods());
        var creation = catalog.creationOrder();
        var factories = catalog.factories(loader, "twinstar:items", ItemFactory.class);
        var blockFactories = catalog.factories(loader, "twinstar:blocks", BlockFactory.class);
        for (var entry : catalog.blocks()) {
            var name = Identifier.parse(entry.key());
            registerBlock(name, entry.block(), blockFactories.get(name.getNamespace()));
        }
        EffectTable.register(loader, catalog);
        EntityTable.register(loader, catalog);
        MenuTable.register(loader, catalog);

        var prepared = new HashMap<String, Item>();
        int next = 0;
        for (var entry : creation) {
            var name = Identifier.parse(entry.key());
            Catalog.require(!BuiltInRegistries.ITEM.containsKey(name), "Duplicate item " + name);
            var key = ResourceKey.create(Registries.ITEM, name);
            var props = new Item.Properties().setId(key).stacksTo(entry.stack());
            DEFAULTS.apply(name, props, entry);
            ItemStackTemplate remainder = null;
            String target = entry.craftRemainder();
            if (target != null) {
                var value = target.startsWith("minecraft:")
                        ? BuiltInRegistries.ITEM.getValue(Identifier.parse(target)) : prepared.get(target);
                Catalog.require(value != null && value != Items.AIR, "Unknown crafting remainder " + target);
                if (!value.builtInRegistryHolder().isBound()) {
                    // ItemStackTemplate checks the key before later IDs can be published.
                    var targetKey = ResourceKey.create(Registries.ITEM, Identifier.parse(target));
                    ((RegistryKeyBinding) (Object) value.builtInRegistryHolder()).twinstar$bindKey(targetKey);
                }
                remainder = new ItemStackTemplate(value);
                props.craftRemainder(remainder);
            }
            Item item;
            if (entry.block() != null) {
                var factory = blockFactories.get(name.getNamespace());
                var block = BuiltInRegistries.BLOCK.getValue(name);
                props.useBlockDescriptionPrefix();
                item = factory == null ? new BlockItem(block, props) : factory.createItem(key, props, block);
            } else {
                var factory = factories.get(name.getNamespace());
                item = factory == null ? new Item(props) : factory.create(key, props);
                Catalog.require(!(item instanceof BlockItem), "Expected an ordinary item " + name);
            }
            Catalog.require(item != null, "Factory returned null for " + name);
            Catalog.require(Objects.equals(item.getCraftingRemainder(), remainder),
                    "Factory changed crafting remainder for " + name);
            prepared.put(entry.key(), item);
            // References can point forward. Only publish the ready prefix in wire ID order.
            while (next < catalog.items().size()) {
                String ready = catalog.items().get(next).key();
                Item built = prepared.get(ready);
                if (built == null) break;
                Registry.register(BuiltInRegistries.ITEM, Identifier.parse(ready), built);
                next++;
            }
        }
        if (!catalog.entities().isEmpty()) TrackedState.register();
        PayloadTypeRegistry.clientboundConfiguration().register(Hello.TYPE, Hello.CODEC);
        PayloadTypeRegistry.serverboundConfiguration().register(Reply.TYPE, Reply.CODEC);
        Set<String> owned = catalog.items().stream().map(Catalog.Entry::key).collect(Collectors.toUnmodifiableSet());
        Thread mainThread = Thread.currentThread();
        boolean registered = ClientConfigurationNetworking.registerGlobalReceiver(Hello.TYPE, (hello, context) -> {
            // Keep this connection's sender even if the client reconnects before the task runs.
            var sender = context.responseSender();
            Runnable task = () -> {
                try {
                    sender.sendPacket(new Reply(hello.nonce(), Handshake.report(catalog, readRegistry(owned), BlockTable.inspect(catalog))));
                } catch (IllegalArgumentException | IllegalStateException ex) {
                    sender.disconnect(Component.literal("TwinStar: " + ex.getMessage()));
                }
            };
            if (Thread.currentThread() == mainThread) task.run();
            else context.client().execute(task);
        });
        if (!registered) throw new IllegalStateException("twinstar:hello is already in use");
    }

    static List<Handshake.Row> readRegistry(Set<String> owned) {
        var registry = BuiltInRegistries.ITEM;
        int size = registry.size();
        var rows = new ArrayList<Handshake.Row>(size);
        for (int id = 0; id < size; id++) {
            var holder = registry.get(id).orElse(null);
            if (holder == null) throw new IllegalStateException("Missing item registry entry " + id);
            Item item = holder.value();
            var identifier = registry.getKey(item);
            if (registry.getId(item) != id || identifier == null) {
                throw new IllegalStateException("Inconsistent item registry entry " + id);
            }
            String key = identifier.toString();
            int stack = 0;
            if (owned.contains(key)) {
                if (holder.areComponentsBound()) {
                    stack = verifyDefaults(identifier, holder.components(), Items.BRICK.components());
                } else {
                    if (unboundDefaults == null) unboundDefaults = pendingStackSizes(owned);
                    Integer value = unboundDefaults.get(key);
                    if (value == null) throw new IllegalStateException("Missing components for " + key);
                    stack = value;
                }
            }
            rows.add(new Handshake.Row(id, key, stack));
        }
        return rows;
    }

    private static int verifyDefaults(Identifier id, DataComponentMap actual, DataComponentMap base) {
        var declared = DEFAULTS.get(id);
        Catalog.require(actual != null && base != null && actual.keySet().containsAll(base.keySet())
                        && actual.keySet().containsAll(declared.keySet()), "Missing default components for " + id);
        for (var t : actual.keySet()) {
            if (t == DataComponents.MAX_STACK_SIZE) continue;
            Object expected = declared.has(t) ? declared.get(t) : base.get(t);
            if (t == DataComponents.ITEM_MODEL) expected = id;
            if (t == DataComponents.ITEM_NAME) {
                String kind = BuiltInRegistries.ITEM.get(id).orElseThrow().value() instanceof BlockItem
                        ? "block" : "item";
                expected = Component.translatable(net.minecraft.util.Util.makeDescriptionId(kind, id));
            }
            Catalog.require(Objects.equals(actual.get(t), expected), "Unexpected default " + t + " for " + id);
        }
        return actual.getOrDefault(DataComponents.MAX_STACK_SIZE, 1);
    }

    private static Map<String, Integer> pendingStackSizes(Set<String> owned) {
        var selected = new HashMap<String, DataComponentMap>();
        var provider = VanillaRegistries.createWorldLookup();
        for (var group : BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(provider)) {
            if (group.key().equals(Registries.ITEM)) {
                group.forEach((holder, components) -> {
                    var key = holder.key().identifier().toString();
                    if (key.equals("minecraft:brick") || owned.contains(key)) selected.put(key, components);
                });
            }
        }
        var sizes = new HashMap<String, Integer>();
        var base = selected.get("minecraft:brick");
        for (String key : owned) {
            sizes.put(key, verifyDefaults(Identifier.parse(key), selected.get(key), base));
        }
        return Map.copyOf(sizes);
    }
}
