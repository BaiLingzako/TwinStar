package dev.twinstar.api;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;

/** Static physical properties and the resolved forms in registry order. */
public record BlockPhysics(float hardness, float resistance, float friction, float speed, float jump,
                           float bounceRestitution, float fallDistanceReduction,
                           boolean requiresTool, boolean transparent, boolean replaceable,
                           Fluid fluid, List<Form> states) {
    public enum Fluid { EMPTY, WATER, WATERLOGGED }

    public BlockPhysics(float hardness, float resistance, float friction, float speed, float jump,
                        float bounceRestitution, float fallDistanceReduction,
                        boolean requiresTool, boolean transparent, List<Form> states) {
        this(hardness, resistance, friction, speed, jump, bounceRestitution, fallDistanceReduction,
                requiresTool, transparent, false, Fluid.EMPTY, states);
    }

    public BlockPhysics(float hardness, float resistance, float friction, float speed, float jump,
                        boolean requiresTool, boolean transparent, List<Form> states) {
        this(hardness, resistance, friction, speed, jump, 0, 0, requiresTool, transparent, states);
    }

    public BlockPhysics {
        if (!Float.isFinite(hardness) || hardness < 0 && hardness != -1
                || !Float.isFinite(resistance) || resistance < 0
                || !Float.isFinite(friction) || friction <= 0
                || !Float.isFinite(speed) || speed < 0 || !Float.isFinite(jump) || jump < 0
                || !(bounceRestitution >= 0 && bounceRestitution <= 1)
                || !(fallDistanceReduction >= 0 && fallDistanceReduction <= 1)) {
            throw new IllegalArgumentException("Invalid block physics");
        }
        java.util.Objects.requireNonNull(fluid);
        states = List.copyOf(states);
    }

    public record Cuboid(int x, int y, int z, int maxX, int maxY, int maxZ) {
        public Cuboid {
            if (x < 0 || y < 0 || z < 0 || maxX > 16 || maxY > 16 || maxZ > 16
                    || x >= maxX || y >= maxY || z >= maxZ) {
                throw new IllegalArgumentException("Expected a positive box inside a block");
            }
        }
    }

    public static final class Geometry {
        private final List<Cuboid> boxes;
        private final VoxelShape shape;
        private final boolean full;

        public Geometry(List<Cuboid> boxes) {
            this.boxes = List.copyOf(boxes);
            VoxelShape combined = Shapes.empty();
            for (var b : this.boxes) {
                var part = Shapes.box(b.x / 16.0, b.y / 16.0, b.z / 16.0,
                        b.maxX / 16.0, b.maxY / 16.0, b.maxZ / 16.0);
                combined = Shapes.or(combined, part);
            }
            full = !Shapes.joinIsNotEmpty(Shapes.block(), combined, BooleanOp.NOT_SAME);
            shape = full ? Shapes.block() : combined;
        }

        public List<Cuboid> boxes() { return boxes; }
        public VoxelShape shape() { return shape; }
        public boolean full() { return full; }
    }

    public record Form(int light, Geometry collision, Geometry outline, boolean randomTicks) {
        public Form(int light, Geometry collision, Geometry outline) {
            this(light, collision, outline, false);
        }

        public Form {
            if (light < 0 || light > 15 || collision == null || outline == null || outline.boxes().isEmpty()) {
                throw new IllegalArgumentException("Invalid light level or block geometry");
            }
        }

        public boolean opaque() {
            return collision.full && outline.full;
        }
    }

    private static <T extends Comparable<T>> int index(BlockState state, Property<T> property) {
        return property.getInternalIndex(state.getValue(property));
    }

    public Form form(BlockState state) {
        int ordinal = 0;
        for (var property : state.getProperties()) {
            ordinal = ordinal * property.getPossibleValues().size() + index(state, property);
        }
        return states.get(ordinal);
    }
}
