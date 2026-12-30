package dev.twinstar.core;

import dev.twinstar.api.EntityFactory;
import dev.twinstar.api.EntitySpec;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;

import static dev.twinstar.core.Catalog.require;

final class EntityTable {
    static void register(FabricLoader loader, Catalog catalog) {
        var factories = catalog.factories(loader, "twinstar:entities", EntityFactory.class);
        for (var spec : catalog.entities()) {
            var name = Identifier.parse(spec.key());
            require(!BuiltInRegistries.ENTITY_TYPE.containsKey(name), "Duplicate entity " + name);
            var factory = factories.get(name.getNamespace());
            require(factory != null, "Missing twinstar:entities factory for " + name);
            var key = ResourceKey.create(Registries.ENTITY_TYPE, name);
            var type = factory.create(key, spec);
            require(type != null && type.getCategory() == MobCategory.MISC && type.canSerialize()
                    && type.canSummon() && type.trackDeltas(), "Incompatible entity type for " + name);
            Registry.register(BuiltInRegistries.ENTITY_TYPE, key, type);
        }
    }

    static String inspect(Catalog catalog) {
        if (catalog.entities().isEmpty()) return null;
        var registry = BuiltInRegistries.ENTITY_TYPE;
        var data = new StringBuilder();
        for (var spec : catalog.entities()) {
            var name = Identifier.parse(spec.key());
            var type = registry.getValue(name);
            require(type != null && name.equals(registry.getKey(type)), "Missing entity " + name);
            require(DefaultAttributes.hasSupplier(type) == spec.living(), "Living attributes differ for " + name);
            require(type.getWidth() == spec.width() && type.getHeight() == spec.height()
                    && type.getDimensions().eyeHeight() == spec.eyeHeight()
                    && type.clientTrackingRange() == spec.trackingRange()
                    && type.updateInterval() == spec.updateInterval(), "Entity definition differs for " + name);
            append(data, registry.getId(type), spec);
        }
        return Handshake.hash(data);
    }

    static void append(StringBuilder data, int id, EntitySpec spec) {
        data.append("T ").append(id).append(' ').append(spec.key()).append(' ')
                .append(Integer.toUnsignedString(Float.floatToIntBits(spec.width()))).append(' ')
                .append(Integer.toUnsignedString(Float.floatToIntBits(spec.height()))).append(' ')
                .append(Integer.toUnsignedString(Float.floatToIntBits(spec.eyeHeight()))).append(' ')
                .append(spec.mob() ? 2 : spec.living() ? 1 : 0).append(' ').append(spec.trackingRange()).append(' ')
                .append(spec.updateInterval()).append('\n');
    }
}
