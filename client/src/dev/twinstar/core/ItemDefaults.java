package dev.twinstar.core;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;

import java.util.HashMap;
import java.util.Map;

final class ItemDefaults {
    private final Map<Identifier, DataComponentMap> values = new HashMap<>();

    void apply(Identifier key, Item.Properties props, Catalog.Entry entry) {
        if (entry.components().isEmpty()) return;
        var parser = TagParser.create(NbtOps.INSTANCE);
        var expected = DataComponentMap.builder();
        entry.components().forEach((id, raw) -> {
            var type = BuiltInRegistries.DATA_COMPONENT_TYPE.getValue(Identifier.parse(id));
            Catalog.require(type != null && !type.isTransient() && type != DataComponents.ITEM_MODEL
                    && type != DataComponents.ITEM_NAME && type != DataComponents.MAX_STACK_SIZE,
                    "Unknown or reserved component " + id + " for " + key);
            try {
                bind(type, parser.parseFully(raw), props, expected);
            } catch (CommandSyntaxException | RuntimeException e) {
                throw new IllegalArgumentException("Invalid component " + id + " for " + key, e);
            }
        });
        values.put(key, expected.build());
    }

    private static <T> void bind(DataComponentType<T> type, Tag input, Item.Properties props,
                                 DataComponentMap.Builder expected) {
        var codec = type.codec();
        var ops = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY)
                .createSerializationContext(NbtOps.INSTANCE);
        var value = codec.parse(ops, input.copy()).getOrThrow();
        var encoded = codec.encodeStart(ops, value).getOrThrow();
        Catalog.require(encoded.equals(input), "Component changed during codec round trip");
        props.component(type, value);
        expected.set(type, value);
    }

    DataComponentMap get(Identifier key) {
        return values.getOrDefault(key, DataComponentMap.EMPTY);
    }
}
