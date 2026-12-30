package dev.twinstar.mixin;

import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Holder.Reference.class)
public interface RegistryKeyBinding {
    @Invoker("bindKey")
    void twinstar$bindKey(ResourceKey<?> key);
}
