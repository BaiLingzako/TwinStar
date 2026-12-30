package dev.twinstar.api;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;

public record EntitySpec(String key, float width, float height, float eyeHeight, boolean living,
                         int trackingRange, int updateInterval, boolean mob) {
    public EntitySpec(String key, float width, float height, float eyeHeight, boolean living,
                      int trackingRange, int updateInterval) {
        this(key, width, height, eyeHeight, living, trackingRange, updateInterval, false);
    }

    public EntitySpec {
        if (mob && !living) throw new IllegalArgumentException("Mob requires a living entity " + key);
        if (!(width >= 1f / 256 && width <= 64 && height >= 1f / 256 && height <= 64
                && eyeHeight >= 0 && eyeHeight <= height
                && trackingRange >= 1 && trackingRange <= 32 && updateInterval >= 1 && updateInterval <= 1200)) {
            throw new IllegalArgumentException("Invalid dimensions or tracking settings for " + key);
        }
    }

    public <T extends Entity> EntityType.Builder<T> builder(EntityType.EntityFactory<T> factory) {
        return EntityType.Builder.<T>of((type, level) -> {
            T entity = factory.create(type, level);
            if (entity == null || entity.getType() != type || (entity instanceof LivingEntity) != living
                    || (mob && !(entity instanceof Mob))) {
                throw new IllegalStateException("Entity factory mismatch for " + key);
            }
            return entity;
        }, MobCategory.MISC).sized(width, height).eyeHeight(eyeHeight)
                .clientTrackingRange(trackingRange).updateInterval(updateInterval);
    }
}
