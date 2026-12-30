package mod.@PACKAGE@;

import dev.twinstar.api.BlockFactory;
import dev.twinstar.api.BlockSpec;
import dev.twinstar.api.StateBlock;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;

public final class Tiles implements BlockFactory {
    @Override
    public Block create(ResourceKey<Block> key, BlockBehaviour.Properties defaults, BlockSpec spec) {
        return new StateBlock(defaults, spec);
    }
}
