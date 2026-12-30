package dev.twinstar.api;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.effect.MobEffect;

@FunctionalInterface
public interface EffectFactory {
    MobEffect create(ResourceKey<MobEffect> key, EffectSpec spec);
}
