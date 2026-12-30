package dev.twinstar.api;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;

import java.util.Set;

/** Client view of the public compound sent by the server. */
public class SyncedBlockEntity extends BlockEntity {
    private CompoundTag snapshot = new CompoundTag();
    private long changes;

    public SyncedBlockEntity(BlockPos pos, BlockState state) {
        super(StateEntityBlock.type(state), pos, state);
    }

    public static BlockEntityType<SyncedBlockEntity> typeFor(Block block) {
        return new BlockEntityType<>(SyncedBlockEntity::new, Set.of(block));
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        snapshot = input.read("sync", CompoundTag.CODEC).orElseGet(CompoundTag::new);
        changes++;
    }

    public final long changes() { return changes; }
    public final CompoundTag snapshot() { return snapshot.copy(); }
}
