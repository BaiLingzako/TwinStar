package dev.twinstar.api;

import net.minecraft.world.effect.MobEffectCategory;

public record EffectSpec(String key, MobEffectCategory category, int color) {}
