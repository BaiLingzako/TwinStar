package dev.twinstar.api;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;

/** Optional Fabric entrypoint "twinstar:blocks". The platform registers the returned objects. */
public interface BlockFactory {
    Block create(ResourceKey<Block> key, BlockBehaviour.Properties defaults, BlockSpec spec);

    default BlockEntityType<?> createBlockEntityType(ResourceKey<BlockEntityType<?>> key, Block block) {
        return SyncedBlockEntity.typeFor(block);
    }

    default BlockItem createItem(ResourceKey<Item> key, Item.Properties defaults, Block block) {
        return new BlockItem(block, defaults);
    }
}
