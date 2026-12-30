package dev.twinstar.api;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;

@FunctionalInterface
public interface EntityFactory {
    EntityType<?> create(ResourceKey<EntityType<?>> key, EntitySpec spec);
}
