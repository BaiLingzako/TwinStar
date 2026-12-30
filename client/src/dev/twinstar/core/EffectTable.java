package dev.twinstar.core;

import dev.twinstar.api.EffectFactory;
import dev.twinstar.api.EffectSpec;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.effect.MobEffect;

import java.util.Locale;

import static dev.twinstar.core.Catalog.require;

final class EffectTable {
    static void register(FabricLoader loader, Catalog catalog) {
        if (catalog.effects().isEmpty()) return;
        var factories = catalog.factories(loader, "twinstar:effects", EffectFactory.class);
        var registry = BuiltInRegistries.MOB_EFFECT;
        for (var spec : catalog.effects()) {
            var id = Identifier.parse(spec.key());
            require(!registry.containsKey(id), "Duplicate effect " + id);
            var factory = factories.get(id.getNamespace());
            var key = ResourceKey.create(Registries.MOB_EFFECT, id);
            MobEffect effect = factory == null ? new MobEffect(spec.category(), spec.color()) {}
                    : factory.create(key, spec);
            require(effect != null && !effect.isInstantaneous() && effect.getCategory() == spec.category()
                    && effect.getColor() == spec.color(), "Mismatched effect " + id);
            Registry.register(registry, key, effect);
        }
    }

    static void inspect(StringBuilder table, Catalog catalog) {
        if (catalog.effects().isEmpty()) return;
        var registry = BuiltInRegistries.MOB_EFFECT;
        for (var spec : catalog.effects()) {
            var key = Identifier.parse(spec.key());
            var effect = registry.getValue(key);
            require(effect != null && key.equals(registry.getKey(effect)), "Missing effect " + key);
            append(table, registry.getId(effect), spec);
        }
    }

    static void append(StringBuilder table, int id, EffectSpec spec) {
        require(id >= 0 && id <= 255, "Effect ID out of range for " + spec.key());
        table.append("E ").append(id).append(' ').append(spec.key()).append(' ')
                .append(spec.category().name().toLowerCase(Locale.ROOT)).append(' ')
                .append(spec.color()).append('\n');
    }
}
