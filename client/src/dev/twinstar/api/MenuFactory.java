package dev.twinstar.api;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.inventory.MenuType;

@FunctionalInterface
public interface MenuFactory {
    /** Vanilla open packet. Append the 27 main and 9 hotbar slots after the declared inventory slots. */
    MenuType<?> create(ResourceKey<MenuType<?>> key, MenuSpec spec);
}
