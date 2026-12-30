package dev.twinstar.core;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.twinstar.api.BlockPhysics;
import dev.twinstar.api.BlockPhysics.Cuboid;
import dev.twinstar.api.BlockPhysics.Form;
import dev.twinstar.api.BlockPhysics.Geometry;
import dev.twinstar.api.BlockSpec;
import net.minecraft.world.level.block.state.BlockBehaviour;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static dev.twinstar.core.Catalog.require;
import static dev.twinstar.core.Catalog.string;

final class PhysicsReader {
    private static final Geometry FULL = new Geometry(List.of(new Cuboid(0, 0, 0, 16, 16, 16)));
    private final Map<List<Cuboid>, Geometry> shapes = new HashMap<>();
    private final List<Rule> variants = new ArrayList<>();
    private float hardness = .6f, resistance = .6f, friction = .6f, speed = 1, jump = 1;
    private float bounceRestitution, fallDistanceReduction;
    private boolean requiresTool, transparent, replaceable;
    private BlockPhysics.Fluid fluid = BlockPhysics.Fluid.EMPTY;
    private final Rule base;

    PhysicsReader(JsonReader in) throws IOException {
        base = read(in, true);
    }

    private static float scalar(JsonReader in) throws IOException {
        require(in.peek() == JsonToken.NUMBER, "Expected numeric block parameter");
        return Float.parseFloat(in.nextString());
    }

    private static int integer(JsonReader in, int max) throws IOException {
        require(in.peek() == JsonToken.NUMBER, "Expected nonnegative integer");
        String s = in.nextString();
        require(s.matches("0|[1-9][0-9]?") && Integer.parseInt(s) <= max, "Invalid block integer " + s);
        return Integer.parseInt(s);
    }

    private Geometry geometry(JsonReader in) throws IOException {
        var boxes = new ArrayList<Cuboid>();
        in.beginArray();
        while (in.hasNext()) {
            in.beginArray();
            boxes.add(new Cuboid(integer(in, 16), integer(in, 16), integer(in, 16),
                    integer(in, 16), integer(in, 16), integer(in, 16)));
            in.endArray();
        }
        in.endArray();
        return shapes.computeIfAbsent(boxes, Geometry::new);
    }

    private record Rule(Map<String,String> when, Integer light, Boolean randomTicks, Geometry collision, Geometry outline) {}

    private Rule read(JsonReader in, boolean top) throws IOException {
        var seen = new HashSet<String>();
        var when = new HashMap<String,String>();
        Integer light = top ? Integer.valueOf(0) : null;
        Boolean randomTicks = top ? Boolean.FALSE : null;
        Geometry collision = top ? FULL : null;
        Geometry outline = null;
        in.beginObject();
        while (in.hasNext()) {
            String field = in.nextName();
            require(seen.add(field), "Duplicate physics field " + field);
            switch (field) {
                case "light" -> light = integer(in, 15);
                case "random_ticks" -> randomTicks = in.nextBoolean();
                case "collision" -> collision = geometry(in);
                case "outline" -> outline = geometry(in);
                case "when" -> {
                    require(!top, "Only variants may have conditions");
                    in.beginObject();
                    while (in.hasNext()) {
                        String name = in.nextName();
                        require(when.putIfAbsent(name, string(in)) == null, "Duplicate variant condition " + name);
                    }
                    in.endObject();
                }
                default -> {
                    require(top, "Unexpected variant field " + field);
                    switch (field) {
                        case "hardness" -> hardness = scalar(in);
                        case "resistance" -> resistance = scalar(in);
                        case "friction" -> friction = scalar(in);
                        case "speed" -> speed = scalar(in);
                        case "jump" -> jump = scalar(in);
                        case "bounce_restitution" -> bounceRestitution = scalar(in);
                        case "fall_distance_reduction" -> fallDistanceReduction = scalar(in);
                        case "requires_tool" -> requiresTool = in.nextBoolean();
                        case "transparent" -> transparent = in.nextBoolean();
                        case "replaceable" -> replaceable = in.nextBoolean();
                        case "fluid" -> fluid = switch (string(in)) {
                            case "empty" -> BlockPhysics.Fluid.EMPTY;
                            case "water" -> BlockPhysics.Fluid.WATER;
                            case "waterlogged" -> BlockPhysics.Fluid.WATERLOGGED;
                            default -> throw new IllegalArgumentException("Invalid block fluid");
                        };
                        case "variants" -> {
                            in.beginArray();
                            while (in.hasNext()) variants.add(read(in, false));
                            in.endArray();
                        }
                        default -> throw new IllegalArgumentException("Unknown physics field " + field);
                    }
                }
            }
        }
        in.endObject();
        require(top || !when.isEmpty() && seen.size() > 1, "Expected a condition and at least one change");
        return new Rule(when, light, randomTicks, collision, outline);
    }

    BlockPhysics compile(BlockSpec spec) {
        if (fluid == BlockPhysics.Fluid.WATERLOGGED) {
            require(spec.properties().stream().anyMatch(a -> a.name().equals("waterlogged")
                            && a.values().equals(List.of("true", "false")) && a.defaultValue().equals("false")),
                    "Expected waterlogged with values true, false and default false");
        }
        int n = spec.count();
        var lights = new int[n];
        var randomTicks = new boolean[n];
        var collision = new Geometry[n];
        var outline = new Geometry[n];
        Arrays.fill(lights, base.light);
        Arrays.fill(randomTicks, base.randomTicks);
        Arrays.fill(collision, base.collision);
        Arrays.fill(outline, base.outline);
        var slots = new int[n];
        for (Rule rule : variants) {
            slots[0] = 0;
            int length = 1;
            int matched = 0;
            for (var axis : spec.properties()) {
                int radix = axis.values().size();
                String value = rule.when.get(axis.name());
                if (value == null) {
                    for (int i = length - 1; i >= 0; i--) {
                        int next = slots[i] * radix;
                        for (int j = 0; j < radix; j++) slots[i * radix + j] = next + j;
                    }
                    length *= radix;
                } else {
                    int digit = axis.values().indexOf(value);
                    require(digit >= 0, "Invalid variant value " + value + " for " + axis.name());
                    for (int i = 0; i < length; i++) slots[i] = slots[i] * radix + digit;
                    matched++;
                }
            }
            require(matched == rule.when.size(), "Unknown variant property");
            for (int i = 0; i < length; i++) {
                int offset = slots[i];
                if (rule.light != null) lights[offset] = rule.light;
                if (rule.randomTicks != null) randomTicks[offset] = rule.randomTicks;
                if (rule.collision != null) collision[offset] = rule.collision;
                if (rule.outline != null) outline[offset] = rule.outline;
            }
        }
        var forms = new ArrayList<Form>(n);
        for (int i = 0; i < n; i++) {
            forms.add(new Form(lights[i], collision[i], outline[i] == null ? collision[i] : outline[i], randomTicks[i]));
        }
        return new BlockPhysics(hardness, resistance, friction, speed, jump, bounceRestitution,
                fallDistanceReduction, requiresTool, transparent, replaceable, fluid, forms);
    }

    static void apply(BlockBehaviour.Properties properties, BlockPhysics physics) {
        if (physics == null) return;
        properties.strength(physics.hardness(), physics.resistance()).friction(physics.friction())
                .speedFactor(physics.speed()).jumpFactor(physics.jump())
                .bounceRestitution(physics.bounceRestitution()).fallDistanceReduction(physics.fallDistanceReduction())
                .lightLevel(s -> physics.form(s).light());
        if (physics.requiresTool()) properties.requiresCorrectToolForDrops();
        if (physics.transparent()) properties.noOcclusion();
        if (physics.replaceable()) properties.replaceable();
    }
}
