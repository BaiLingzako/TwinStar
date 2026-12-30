package dev.twinstar.api;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Objects;

public class StateEntityBlock extends StateBlock implements EntityBlock {
    private final boolean container;

    public static class Waterlogged extends StateEntityBlock implements SimpleWaterloggedBlock {
        public Waterlogged(BlockBehaviour.Properties defaults, BlockSpec spec) {
            super(defaults, spec);
        }
    }

    public StateEntityBlock(BlockBehaviour.Properties defaults, BlockSpec spec) {
        super(defaults, spec);
        container = spec.slots() > 0;
    }

    @Override
    protected boolean hasAnalogOutputSignal(BlockState state) {
        return container;
    }

    static BlockEntityType<?> type(BlockState state) {
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return Objects.requireNonNull(BuiltInRegistries.BLOCK_ENTITY_TYPE.getValue(id), "Missing block entity " + id);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return type(state).create(pos, state);
    }
}
