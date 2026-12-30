package dev.twinstar.core;

import dev.twinstar.api.BlockPhysics;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SupportType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.IdentityHashMap;

import static dev.twinstar.core.Catalog.require;
import static java.nio.charset.StandardCharsets.UTF_8;

final class BlockTable {
    private static <T extends Comparable<T>> String value(BlockState state, Property<T> p) {
        return p.getName(state.getValue(p));
    }

    private static <T extends Comparable<T>> boolean sameValues(Property<T> property, java.util.List<String> names) {
        var values = property.getPossibleValues();
        if (values.size() != names.size()) return false;
        for (int i = 0; i < names.size(); i++) {
            T value = values.get(i);
            if (!names.get(i).equals(property.getName(value)) || property.getInternalIndex(value) != i) return false;
        }
        return true;
    }

    private static boolean fullCube(BlockState state, boolean entity) {
        var level = EmptyBlockGetter.INSTANCE;
        var pos = BlockPos.ZERO;
        var ref = Blocks.CLAY.defaultBlockState();
        return !state.isAir() && !state.canBeReplaced() && state.canOcclude() && state.isSolidRender()
                && !state.hasOffsetFunction() && state.hasBlockEntity() == entity && !state.isRandomlyTicking()
                && state.getFluidState().isEmpty() && state.getLightEmission() == 0 && !state.isSignalSource()
                && state.getLightDampening() == ref.getLightDampening() && !state.propagatesSkylightDown()
                && !state.requiresCorrectToolForDrops() && state.getDestroySpeed(level, pos) == ref.getDestroySpeed(level, pos)
                && state.isCollisionShapeFullBlock(level, pos) && Block.isShapeFullBlock(state.getShape(level, pos));
    }

    private static int check(Catalog.BlockEntry row, Block block, Identifier id) {
        var item = block.asItem();
        if (row.paired()) {
            require(item instanceof BlockItem bi && bi.getBlock() == block && Block.byItem(item) == block
                            && id.equals(BuiltInRegistries.ITEM.getKey(item)), "Invalid BlockItem mapping for " + id);
        } else {
            require(item == net.minecraft.world.item.Items.AIR, "Unexpected BlockItem mapping for " + id);
        }
        var spec = row.block();
        var initial = block.defaultBlockState();
        var definition = block.getStateDefinition();
        require(definition.getPossibleStates().size() == spec.count()
                        && initial.getProperties().size() == spec.properties().size(),
                "State count differs for " + id);
        for (var axis : spec.properties()) {
            var property = definition.getProperty(axis.name());
            require(property != null && sameValues(property, axis.values()),
                    "Property values differ for " + id + " " + axis.name());
            require(value(initial, property).equals(axis.defaultValue()),
                    "Default state differs for " + id + " " + axis.name());
        }
        var profile = spec.physics();
        if (profile == null) {
            require(block.getExplosionResistance() == Blocks.CLAY.getExplosionResistance()
                            && block.getFriction() == Blocks.CLAY.getFriction()
                            && block.getJumpFactor() == Blocks.CLAY.getJumpFactor()
                            && block.getSpeedFactor() == Blocks.CLAY.getSpeedFactor()
                            && definition.getPossibleStates().stream().allMatch(s -> fullCube(s, spec.entity())),
                    "Block physics outside the supported full-cube profile for " + id);
        } else {
            require(block.getExplosionResistance() == profile.resistance() && block.getFriction() == profile.friction()
                            && block.getJumpFactor() == profile.jump() && block.getSpeedFactor() == profile.speed()
                            && block.getBounceRestitution() == profile.bounceRestitution()
                            && block.getFallDistanceReduction() == profile.fallDistanceReduction(),
                    "Physical parameters differ for " + id);
        }
        return BuiltInRegistries.ITEM.getId(item);
    }

    private static void material(StringBuilder text, BlockPhysics physics) {
        text.append(" P");
        for (float metric : new float[] { physics.hardness(), physics.resistance(),
                physics.friction(), physics.speed(), physics.jump() }) {
            text.append(' ').append(Integer.toUnsignedString(Float.floatToRawIntBits(metric)));
        }
        if (physics.bounceRestitution() != 0 || physics.fallDistanceReduction() != 0) {
            text.append(" F ").append(Integer.toUnsignedString(Float.floatToRawIntBits(physics.bounceRestitution())))
                    .append(' ').append(Integer.toUnsignedString(Float.floatToRawIntBits(physics.fallDistanceReduction())));
        }
        if (physics.replaceable()) text.append(" X");
        if (physics.fluid() == BlockPhysics.Fluid.WATERLOGGED) text.append(" U 2");
        if (physics.fluid() == BlockPhysics.Fluid.WATER) text.append(" U 1");
        text.append(physics.requiresTool() ? " 1" : " 0").append(physics.transparent() ? " 1" : " 0");
    }

    private static String digestShape(BlockPhysics.Geometry geometry) {
        var digest = Handshake.sha256();
        for (var box : geometry.boxes()) {
            for (int v : new int[] {box.x(), box.y(), box.z(), box.maxX(), box.maxY(), box.maxZ()}) {
                digest.update((byte) v);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void verifyForm(StringBuilder text, BlockState state, BlockPhysics profile,
                                   int index, boolean entity, IdentityHashMap<BlockPhysics.Geometry, String> digests) {
        var level = EmptyBlockGetter.INSTANCE;
        var pos = BlockPos.ZERO;
        var expected = profile.states().get(index);
        boolean water = profile.fluid() == BlockPhysics.Fluid.WATER
                || profile.fluid() == BlockPhysics.Fluid.WATERLOGGED
                && state.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED);
        boolean skylight = !water && (profile.transparent() || !expected.outline().full());
        boolean opaque = !profile.transparent() && expected.opaque();
        require(!state.isAir() && state.canBeReplaced() == profile.replaceable() && !state.hasOffsetFunction()
                        && state.hasBlockEntity() == entity && state.isRandomlyTicking() == expected.randomTicks()
                        && (water ? state.getFluidState() == net.minecraft.world.level.material.Fluids.WATER.getSource()
                                 : state.getFluidState().isEmpty())
                        && !state.isSignalSource()
                        && state.canOcclude() == !profile.transparent() && state.isSolidRender() == opaque
                        && state.getLightEmission() == expected.light() && state.propagatesSkylightDown() == skylight
                        && state.getLightDampening() == (opaque ? 15 : skylight ? 0 : 1)
                        && state.getDestroySpeed(level, pos) == profile.hardness()
                        && state.requiresCorrectToolForDrops() == profile.requiresTool()
                        && !Shapes.joinIsNotEmpty(state.getCollisionShape(level, pos),
                                expected.collision().shape(), BooleanOp.NOT_SAME)
                        && !Shapes.joinIsNotEmpty(state.getShape(level, pos),
                                expected.outline().shape(), BooleanOp.NOT_SAME),
                "Configured physics differ for " + state);
        int sides = 0;
        for (Direction face : Direction.values()) {
            if (state.isFaceSturdy(level, pos, face)) sides |= 1 << face.ordinal();
        }
        if (state.isFaceSturdy(level, pos, Direction.DOWN, SupportType.CENTER)) sides |= 64;
        if (state.isFaceSturdy(level, pos, Direction.UP, SupportType.CENTER)) sides |= 128;
        text.append(" L ").append(state.getLightEmission()).append(' ').append(state.getLightDampening())
                .append(' ').append(sides)
                .append(' ').append(digests.computeIfAbsent(expected.collision(), BlockTable::digestShape))
                .append(' ').append(digests.computeIfAbsent(expected.outline(), BlockTable::digestShape));
        if (state.isRandomlyTicking()) text.append(" R");
    }

    static String inspect(Catalog catalog) {
        var blocks = BuiltInRegistries.BLOCK;
        var states = Block.BLOCK_STATE_REGISTRY;
        var definitions = new HashMap<String, Catalog.BlockEntry>();
        for (var row : catalog.blocks()) definitions.put(row.key(), row);
        var digest = Handshake.sha256();
        var text = new StringBuilder(32768);
        var digests = new IdentityHashMap<BlockPhysics.Geometry, String>();
        int next = 0;
        for (int raw = 0; raw < blocks.size(); raw++) {
            Block block = blocks.get(raw).orElseThrow().value();
            var key = blocks.getKey(block);
            require(key != null && blocks.getId(block) == raw, "Invalid block " + raw);
            var initial = block.defaultBlockState();
            int first = states.getId(initial);
            require(first >= 0 && states.byId(first) == initial, "Missing default " + key);
            text.append("B ").append(raw).append(' ').append(key).append(' ').append(first);
            var declared = definitions.remove(key.toString());
            if (declared != null) text.append(' ').append(check(declared, block, key));
            boolean entity = declared != null && declared.block().entity();
            if (entity) {
                var types = BuiltInRegistries.BLOCK_ENTITY_TYPE;
                var type = types.getValue(key);
                require(type != null && types.getId(type) >= 0 && key.equals(types.getKey(type))
                                && block.getStateDefinition().getPossibleStates().stream().allMatch(type::isValid),
                        "Invalid entity binding for " + key);
                text.append(" E ").append(types.getId(type));
                int slots = declared.block().slots();
                require(block.getStateDefinition().getPossibleStates().stream()
                                .allMatch(s -> s.hasAnalogOutputSignal() == (slots > 0)),
                        "Analog output differs for " + key);
                if (slots > 0) {
                    text.append(" I ").append(slots);
                    declared.block().slotAccess().forEach((index, rule) -> text.append(" A ")
                            .append(index).append(' ').append(rule.insert()).append(' ').append(rule.extract()));
                }
            }
            if (declared != null && declared.block().wakeMask() != 0) {
                text.append(" W ").append(declared.block().wakeMask());
            }
            var physical = declared == null ? null : declared.block().physics();
            if (physical != null) material(text, physical);
            int offset = 0;
            text.append('\n');
            var properties = new ArrayList<>(initial.getProperties());
            properties.sort(Comparator.comparing(Property::getName));
            for (var state : block.getStateDefinition().getPossibleStates()) {
                int id = states.getId(state);
                if (id != next++ || states.byId(id) != state || state.getBlock() != block) {
                    throw new IllegalStateException("Invalid state numbering for " + key);
                }
                text.append("S ").append(id);
                for (var p : properties) {
                    text.append(' ').append(p.getName()).append('=').append(value(state, p));
                }
                if (physical != null) verifyForm(text, state, physical, offset++, entity, digests);
                text.append('\n');
                if (text.length() >= 32768) {
                    digest.update(text.toString().getBytes(UTF_8));
                    text.setLength(0);
                }
            }
        }
        require(definitions.isEmpty() && next == states.size(), "Incomplete block state registry");
        return HexFormat.of().formatHex(digest.digest(text.toString().getBytes(UTF_8)));
    }
}
