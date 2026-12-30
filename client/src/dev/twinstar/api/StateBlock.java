package dev.twinstar.api;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED;

/** Ordered properties with optional per-state geometry. */
public class StateBlock extends Block {
    private final List<Choice> choices;
    private final Map<BlockState, BlockPhysics.Form> forms;
    private final boolean transparent;
    private final BlockPhysics.Fluid fluid;

    public static class Waterlogged extends StateBlock implements SimpleWaterloggedBlock {
        public Waterlogged(BlockBehaviour.Properties defaults, BlockSpec spec) {
            super(defaults, spec);
        }
    }

    public StateBlock(BlockBehaviour.Properties defaults, BlockSpec spec) {
        // Block builds its state definition inside its constructor.
        var mode = spec.physics() == null ? BlockPhysics.Fluid.EMPTY : spec.physics().fluid();
        this.fluid = mode;
        this.choices = spec.properties().stream()
                .filter(a -> mode != BlockPhysics.Fluid.WATERLOGGED || !a.name().equals(WATERLOGGED.getName()))
                .map(Choice::new).toList();
        super(defaults);
        BlockState initial = getStateDefinition().any();
        for (var choice : choices) initial = initial.setValue(choice, choice.initial);
        if (fluid == BlockPhysics.Fluid.WATERLOGGED) initial = initial.setValue(WATERLOGGED, false);
        registerDefaultState(initial);
        var physics = spec.physics();
        transparent = physics != null && physics.transparent();
        if (physics == null) {
            forms = null;
        } else {
            var states = getStateDefinition().getPossibleStates();
            forms = new IdentityHashMap<>(states.size());
            for (int i = 0; i < states.size(); i++) forms.put(states.get(i), physics.states().get(i));
        }
    }

    @Override
    protected FluidState getFluidState(BlockState state) {
        return fluid == BlockPhysics.Fluid.WATER
                || fluid == BlockPhysics.Fluid.WATERLOGGED && state.getValue(WATERLOGGED)
                ? Fluids.WATER.getSource() : super.getFluidState(state);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        var state = super.getStateForPlacement(context);
        if (state == null || fluid != BlockPhysics.Fluid.WATERLOGGED) return state;
        boolean water = context.getLevel().getFluidState(context.getClickedPos()).is(Fluids.WATER);
        return state.setValue(WATERLOGGED, water);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return forms == null ? super.getShape(state, level, pos, context) : forms.get(state).outline().shape();
    }

    @Override
    protected boolean isRandomlyTicking(BlockState state) {
        return forms == null ? super.isRandomlyTicking(state) : forms.get(state).randomTicks();
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return forms == null ? super.getCollisionShape(state, level, pos, context) : forms.get(state).collision().shape();
    }

    @Override
    protected VoxelShape getOcclusionShape(BlockState state) {
        if (forms == null) return super.getOcclusionShape(state);
        return !transparent && forms.get(state).opaque() ? Shapes.block() : Shapes.empty();
    }

    @Override
    protected boolean propagatesSkylightDown(BlockState state) {
        return state.getFluidState().isEmpty() && (transparent || super.propagatesSkylightDown(state));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        for (var choice : choices) builder.add(choice);
        if (fluid == BlockPhysics.Fluid.WATERLOGGED) builder.add(WATERLOGGED);
    }

    private static final class Choice extends Property<String> {
        private final String initial;
        private final List<String> values;
        private final Map<String, Integer> indices;

        Choice(BlockSpec.Axis axis) {
            super(axis.name(), String.class);
            values = axis.values();
            indices = new HashMap<>();
            for (int i = 0; i < values.size(); i++) indices.put(values.get(i), i);
            initial = values.get(indices.get(axis.defaultValue()));
        }

        @Override
        public boolean equals(Object other) {
            return this == other || other instanceof Choice c && super.equals(c) && values.equals(c.values);
        }

        @Override public int generateHashCode() { return 31 * super.generateHashCode() + values.hashCode(); }
        @Override public List<String> getPossibleValues() { return values; }
        @Override public String getName(String value) { return value; }
        @Override public int getInternalIndex(String value) { return indices.getOrDefault(value, -1); }

        @Override
        public Optional<String> getValue(String name) {
            return Optional.ofNullable(indices.get(name)).map(values::get);
        }
    }
}
