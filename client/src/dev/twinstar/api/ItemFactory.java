package dev.twinstar.api;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;

/** Optional "twinstar:items" Fabric entrypoint. Return an unregistered item for your own key. */
@FunctionalInterface
public interface ItemFactory {
    Item create(ResourceKey<Item> key, Item.Properties defaults);
}
