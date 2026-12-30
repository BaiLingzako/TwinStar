package dev.twinstar.core;

import dev.twinstar.api.MenuFactory;
import dev.twinstar.api.MenuSpec;
import net.fabricmc.fabric.api.menu.v1.ExtendedMenuType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;

import static dev.twinstar.core.Catalog.require;

final class MenuTable {
    static void register(FabricLoader loader, Catalog catalog) {
        var factories = catalog.factories(loader, "twinstar:menus", MenuFactory.class);
        for (var spec : catalog.menus()) {
            var name = Identifier.parse(spec.key());
            require(!BuiltInRegistries.MENU.containsKey(name), "Duplicate menu " + name);
            var factory = factories.get(name.getNamespace());
            require(factory != null, "Missing twinstar:menus factory for " + name);
            var key = ResourceKey.create(Registries.MENU, name);
            var type = factory.create(key, spec);
            require(type != null && !(type instanceof ExtendedMenuType<?, ?>),
                    "Menu must accept the vanilla open packet for " + name);
            Registry.register(BuiltInRegistries.MENU, key, type);
        }
    }

    static String inspect(Catalog catalog) {
        if (catalog.menus().isEmpty()) return null;
        var registry = BuiltInRegistries.MENU;
        var data = new StringBuilder();
        for (var spec : catalog.menus()) {
            var name = Identifier.parse(spec.key());
            var type = registry.getValue(name);
            require(type != null && name.equals(registry.getKey(type)), "Missing menu " + name);
            append(data, registry.getId(type), spec);
        }
        return Handshake.hash(data);
    }

    static void append(StringBuilder data, int id, MenuSpec spec) {
        data.append("M ").append(id).append(' ').append(spec.key()).append(' ').append(spec.slots()).append('\n');
    }
}
