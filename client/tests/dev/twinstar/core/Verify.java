package dev.twinstar.core;

import com.google.gson.JsonParser;
import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemUseAnimation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;

public final class Verify {
    private static void fail(Runnable r) {
        try {
            r.run();
            throw new AssertionError("Expected a rejection");
        } catch (IllegalArgumentException expected) {
            assert !expected.getMessage().isEmpty();
        }
    }

    private static Catalog.Source source(String id, String body) throws IOException {
        var path = Files.createTempFile(Path.of("."), "test-", ".json");
        Files.writeString(path, body);
        return new Catalog.Source(id, path);
    }

    private static void codec(byte[] json) {
        var out = new FriendlyByteBuf(Unpooled.buffer());
        try {
            long nonce = 0xff01aa2200450321L;
            var request = new TwinStar.Hello(nonce);
            TwinStar.Hello.CODEC.encode(out, request);
            assert out.readableBytes() == 9;
            assert TwinStar.Hello.CODEC.decode(out).equals(request);
            TwinStar.Reply.CODEC.encode(out, new TwinStar.Reply(nonce, json));
            assert out.readableBytes() == json.length + 9;
            var response = TwinStar.Reply.CODEC.decode(out);
            assert response.nonce() == nonce && java.util.Arrays.equals(response.report(), json);
            assert !out.isReadable();
            out.writeByte(1).writeLong(32).writeByte(0);
            fail(() -> TwinStar.Hello.CODEC.decode(out));
            out.clear().writeZero(30001);
            fail(() -> Handshake.readReport(out));
            out.clear().writeInt(39).writeLong(13).writeLong(101).writeLong(3).writeByte(0xfe);
            var frame = TrackedState.read(out);
            assert frame.id() == 39 && frame.uuid().equals(new java.util.UUID(13, 101));
            var seen = new ArrayList<Byte>();
            var state = new dev.twinstar.api.EntityState(data -> seen.add(data[0]));
            state.accept(frame.revision(), frame.data());
            state.accept(2, new byte[] {1});
            state.accept(3, new byte[] {2});
            assert state.revision() == 3 && seen.equals(List.of((byte) 0xfe));
            out.clear().writeZero(27);
            fail(() -> TrackedState.read(out));
            out.clear().writeZero(28 + 32768);
            fail(() -> TrackedState.read(out));
        } finally {
            out.release();
        }
    }

    private static void componentDefaults() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var defaults = new ItemDefaults();
        var key = Identifier.parse("alpha:meal");
        var entry = new Catalog.Entry(key.toString(), 64, null, Map.of(
                "minecraft:food", "{nutrition:5,saturation:3.2f}",
                "minecraft:consumable", "{consume_seconds:1.25f}"), null);
        defaults.apply(key, new Item.Properties(), entry);
        var food = defaults.get(key).get(DataComponents.FOOD);
        assert food != null && food.nutrition() == 5 && food.saturation() == 3.2f && !food.canAlwaysEat();
        var use = defaults.get(key).get(DataComponents.CONSUMABLE);
        assert use != null && use.consumeTicks() == 25 && use.animation() == ItemUseAnimation.EAT;
        assert use.hasConsumeParticles() && use.onConsumeEffects().isEmpty();

        var drink = Identifier.parse("alpha:drink");
        defaults.apply(drink, new Item.Properties(),
                new Catalog.Entry(drink.toString(), 1, null, Map.of("minecraft:consumable",
                        "{animation:drink,sound:\"minecraft:entity.generic.drink\",has_consume_particles:0b}"), null));
        var consumed = defaults.get(drink).get(DataComponents.CONSUMABLE);
        assert consumed != null && consumed.animation() == ItemUseAnimation.DRINK && !consumed.hasConsumeParticles();
        fail(() -> defaults.apply(drink, new Item.Properties(),
                new Catalog.Entry(drink.toString(), 1, null,
                        Map.of("minecraft:consumable", "{sound:\"alpha:missing\"}"), null)));

        var tool = Identifier.parse("alpha:tool");
        defaults.apply(tool, new Item.Properties(),
                new Catalog.Entry(tool.toString(), 1, null, Map.of(
                        "minecraft:repairable", "{items:\"minecraft:flint\"}",
                        "minecraft:tool", "{rules:[],can_destroy_blocks_in_creative:0b}",
                        "minecraft:weapon", "{}"), null));
        var properties = defaults.get(tool);
        assert properties.get(DataComponents.REPAIRABLE) != null;
        assert !properties.get(DataComponents.TOOL).canDestroyBlocksInCreative();
        assert properties.get(DataComponents.WEAPON).itemDamagePerAttack() == 1;

        var plain = Identifier.parse("alpha:plain");
        defaults.apply(plain, new Item.Properties(),
                new Catalog.Entry(plain.toString(), 64, null, Map.of("minecraft:consumable", "{}"), null));
        assert defaults.get(plain).get(DataComponents.CONSUMABLE).consumeTicks() == 32;
        for (var invalid : List.of(
                Map.of("minecraft:food", "{nutrition:5,saturation:3.2f,can_always_eat:0b}"),
                Map.of("minecraft:consumable", "{consume_seconds:1.6f,animation:eat}"))) {
            fail(() -> new ItemDefaults().apply(key, new Item.Properties(),
                    new Catalog.Entry(key.toString(), 64, null, invalid, null)));
        }
    }

    public static void main(String[] args) throws Exception {
        String a = """
            {"format":1,"id":"alpha","wire":2,"storage":1,"requires":[],
            "items":[{"key":"alpha:x","stack":16}]}
            """;
        var first = source("alpha", a);
        var second = source("beta", """
            {"id":"beta","storage":2,"format":1,"wire":3,
            "requires":[{"id":"alpha","wire":2}],"items":[{"key":"beta:x","stack":64}]}
            """);
        Catalog c = Catalog.collect(List.of(second, first));
        assert c.items().getFirst().key().equals("alpha:x");
        fail(() -> Catalog.collect(List.of(second)));
        fail(() -> Catalog.collect(List.of(first, first)));
        for (String bad : List.of(a + "x", a.replace("16", "65"), a.replace("16", "0"),
                a.replace("16","16.0"), a.replace("alpha:x","beta:x"),
                a.replace(":x",":one/../x"), a.replace("2,", "2,\"wire\":2,"),
                a.replace("[]","[{\"id\":\"alpha\",\"wire\":2}]"))) {
            var malformed = source("alpha", bad);
            fail(() -> Catalog.collect(List.of(malformed)));
        }
        String menus = a.replace("\"items\":", """
                "menus":{"alpha:zz":256,"alpha:custom/work":7},"items":
                """);
        var types = Catalog.collect(List.of(source("alpha", menus))).menus();
        assert types.size() == 2 && types.getLast().slots() == 256;
        String effects = a.replace("\"items\":", """
                "effects":{"alpha:speed":{"category":"beneficial","color":16777215},
                "alpha:dim":{"category":"neutral","color":0}},"items":
                """);
        var states = Catalog.collect(List.of(source("alpha", effects))).effects();
        assert states.size() == 2 && states.getFirst().key().equals("alpha:dim");
        var effectRows = new StringBuilder();
        EffectTable.append(effectRows, 41, states.getFirst());
        assert effectRows.toString().equals("E 41 alpha:dim neutral 0\n");
        fail(() -> EffectTable.append(effectRows, 256, states.getLast()));
        for (var bad : List.of(effects.replace("16777215", "16777216"), effects.replace("16777215", "-1"),
                effects.replace("neutral", "positive"), effects.replace("alpha:dim", "alpha:speed"),
                effects.replace("alpha:dim", "alpha:a.b").replace("alpha:speed", "alpha:a/b"),
                effects.replace("alpha:dim", "other:dim"))) {
            var malformed = source("alpha", bad);
            fail(() -> Catalog.collect(List.of(malformed)));
        }
        var menuRows = new StringBuilder();
        MenuTable.append(menuRows, 26, types.getFirst());
        assert menuRows.toString().equals("M 26 alpha:custom/work 7\n");
        for (var bad : List.of(menus.replace("256", "257"), menus.replace("256", "0"),
                menus.replace("alpha:zz", "beta:zz"), menus.replace("alpha:zz", "alpha:custom/work"))) {
            var malformed = source("alpha", bad);
            fail(() -> Catalog.collect(List.of(malformed)));
        }
        String typed = a.replace("\"items\":", """
                "entities":[{"key":"alpha:x","width":0.7,"height":1.25,"living":true},
                            {"key":"alpha:dot","width":0.5,"height":0.5,"eye_height":0.2}],
                "items":
                """);
        var actors = Catalog.collect(List.of(source("alpha", typed))).entities();
        assert actors.size() == 2 && actors.getFirst().key().equals("alpha:dot");
        assert !actors.getFirst().living() && actors.getFirst().eyeHeight() == .2f;
        assert actors.getLast().living() && actors.getLast().eyeHeight() == 1.25f * .85f;
        String mobile = typed.replace("\"living\":true", "\"living\":true,\"mob\":true");
        var mob = Catalog.collect(List.of(source("alpha", mobile))).entities().getLast();
        assert mob.living() && mob.mob() && !actors.getLast().mob();
        var identity = new StringBuilder();
        EntityTable.append(identity, 1, mob);
        assert identity.toString().endsWith(" 2 5 3\n");
        for (var invalid : List.of(mobile.replace("\"living\":true,", ""),
                typed.replace("alpha:dot", "alpha:x"), typed.replace("0.2", "0.6"),
                typed.replace("0.7", "0"), typed.replace("alpha:dot", "other:dot"),
                typed.replace("\"living\"", "\"width\""))) {
            var malformed = source("alpha", invalid);
            fail(() -> Catalog.collect(List.of(malformed)));
        }
        String cube = a.replace("16}", """
                16,"block":{"properties":[
                  {"name":"tone","values":["red","yellow","blue"],"default":"blue"},
                  {"name":"frame","values":["on","off"],"default":"off"}]}}
                """);
        String independent = """
                "blocks":{"alpha:zone":{"properties":[],"entity":true},"alpha:surface":{"properties":[]}},
                "items":
                """;
        var mixed = Catalog.collect(List.of(source("alpha", cube.replace("\"items\":", independent))));
        assert mixed.items().size() == 1 && mixed.blocks().size() == 3;
        assert mixed.blocks().getFirst().key().equals("alpha:surface") && !mixed.blocks().getFirst().paired();
        assert mixed.blocks().get(1).key().equals("alpha:x") && mixed.blocks().get(1).paired();
        assert mixed.blocks().getLast().block().entity();
        var separate = a.replace("\"items\":", independent.replace("alpha:surface", "alpha:x"));
        var namesakes = Catalog.collect(List.of(source("alpha", separate)));
        assert namesakes.items().getFirst().block() == null && !namesakes.blocks().getFirst().paired();
        for (var bad : List.of(independent.replace("alpha:surface", "alpha:x"),
                independent.replace("alpha:zone", "alpha:surface"), independent.replace("alpha:zone", "beta:zone"))) {
            var malformed = source("alpha", cube.replace("\"items\":", bad));
            fail(() -> Catalog.collect(List.of(malformed)));
        }
        var spec = mixed.items().getFirst().block();
        assert spec.count() == 6 && spec.properties().getFirst().name().equals("frame");
        assert spec.properties().getLast().values().equals(List.of("red","yellow","blue"));
        var physical = cube.replace("\"properties\":", """
                "physics":{"hardness":2.5,"resistance":4,"requires_tool":true,
                "bounce_restitution":0.5,"fall_distance_reduction":0.875,
                "random_ticks":true,"variants":[{"when":{"frame":"on"},"light":12},
                            {"when":{"tone":"blue"},"random_ticks":false},
                            {"when":{"tone":"blue"},"collision":[[0,0,0,16,8,16]]}]},
                "properties":
                """);
        var dataBlock = physical.replace("\"physics\":", "\"entity\":true,\"physics\":");
        var attached = Catalog.collect(List.of(source("alpha", dataBlock))).items().getFirst().block();
        assert attached.entity() && !spec.entity();
        var storage = dataBlock.replace("\"entity\":true", "\"entity\":true,\"slots\":27");
        var container = Catalog.collect(List.of(source("alpha", storage))).blocks().getFirst().block();
        assert container.slots() == 27 && attached.slots() == 0;
        String guarded = storage.replace("\"slots\":27", """
                "slot_access":[
                    {"slots":[6],"insert":[],"extract":[]},
                    {"slots":[5,0],"insert":["player","up"],"extract":["player"]},
                    {"slots":[7],"insert":[],"extract":["down","player"]}],"slots":27""");
        var limits = Catalog.collect(List.of(source("alpha", guarded))).blocks().getFirst().block();
        assert limits.slotAccess().keySet().stream().toList().equals(List.of(0, 5, 6, 7));
        assert limits.access(1).mayPlace() && limits.access(1).mayPickup();
        assert limits.access(0).insert() == 66 && !limits.access(6).mayPickup();
        assert limits.access(7).extract() == 65 && !limits.access(7).mayPlace();
        for (String bad : List.of(guarded.replace("[5,0]", "[5,6]"), guarded.replace("[7]", "[27]"),
                guarded.replace("[7]", "[]"), guarded.replace("\"up\"", "\"player\""),
                guarded.replace("\"down\"", "\"bad\""), guarded.replace("\"slots\":27", "\"slots\":1"))) {
            var malformed = source("alpha", bad);
            fail(() -> Catalog.collect(List.of(malformed)));
        }
        for (var bad : List.of(storage.replace("\"slots\":27", "\"slots\":0"),
                storage.replace("\"slots\":27", "\"slots\":257"),
                storage.replace("\"entity\":true", "\"entity\":false"),
                storage.replace("\"slots\":27", "\"slots\":1,\"slots\":27"))) {
            var malformed = source("alpha", bad);
            fail(() -> Catalog.collect(List.of(malformed)));
        }
        String activated = guarded.replace("\"slots\":27", "\"slots\":27,\"wake_on\":[\"inventory\",\"place\"]");
        assert Catalog.collect(List.of(source("alpha", activated))).blocks().getFirst().block().wakeMask() == 5;
        for (String bad : List.of(activated.replace("\"place\"", "\"inventory\""),
                activated.replace("\"place\"", "\"bad\""), dataBlock.replace("\"entity\":true",
                        "\"entity\":true,\"wake_on\":[\"inventory\"]"))) {
            var malformed = source("alpha", bad);
            fail(() -> Catalog.collect(List.of(malformed)));
        }
        var flooded = cube.replace("frame", "waterlogged").replace("\"on\"", "\"true\"").replace("\"off\"", "\"false\"")
                .replace("\"properties\":", "\"physics\":{\"fluid\":\"waterlogged\"},\"properties\":");
        var stream = Catalog.collect(List.of(source("alpha", flooded))).blocks().getFirst().block();
        assert stream.physics().fluid() == dev.twinstar.api.BlockPhysics.Fluid.WATERLOGGED;
        for (String bad : List.of(flooded.replace("false", "no"), flooded.replace("waterlogged", "lava"),
                flooded.replace("\"waterlogged\",\"values\"", "\"visual\",\"values\""))) {
            var malformed = source("alpha", bad);
            fail(() -> Catalog.collect(List.of(malformed)));
        }
        var material = attached.physics();
        assert material.bounceRestitution() == .5f && material.fallDistanceReduction() == .875f;
        assert material.hardness() == 2.5f && material.resistance() == 4f && material.requiresTool();
        assert material.states().get(2).light() == 12 && material.states().get(5).light() == 0;
        for (int i = 0; i < 6; i++) assert material.states().get(i).randomTicks() == (i % 3 != 2);
        assert material.states().get(1).opaque() && !material.states().get(2).opaque();
        assert material.states().get(2).outline().boxes().getFirst().maxY() == 8;
        for (String invalid : List.of(physical.replace("16,8,16", "16,0,16"),
                physical.replace("0.875", "-1"), physical.replace("0.5", "1.1"),
                physical.replace("\"light\":12", "\"light\":16"),
                physical.replace("\"random_ticks\":true", "\"random_ticks\":42"),
                physical.replace("\"tone\":\"blue\"", "\"tone\":\"pink\""))) {
            var malformed = source("alpha", invalid);
            fail(() -> Catalog.collect(List.of(malformed)));
        }
        for (String bad : List.of(cube.replace("frame", "tone"), cube.replace("frame", "_p"),
                cube.replace("yellow", "red"), cube.replace("yellow", "0/"),
                cube.replace("\"off\"}", "\"x\"}"), cube.replace("\"values\"", "\"v\""),
                cube.replace("properties", "props"), a.replace("16}", "16,\"block\":null}"))) {
            var malformed = source("alpha", bad);
            fail(() -> Catalog.collect(List.of(malformed)));
        }
        var rows = new ArrayList<Handshake.Row>();
        for (String key : List.of("minecraft:air", "minecraft:x", "minecraft:brick", "alpha:x", "beta:x")) {
            rows.add(new Handshake.Row(rows.size(), key, key.startsWith("alpha:") ? 16 : 64));
        }
        var full = Handshake.report(c, rows, "blocks");
        codec(full);
        String linked = a.replace("16}", """
                16,"craft_remainder":"minecraft:brick"}""");
        var modified = Catalog.collect(List.of(source("alpha", linked), second));
        assert !java.util.Arrays.equals(full, Handshake.report(modified, rows, "blocks"));
        String chain = linked.replace("minecraft:brick", "alpha:z").replace("}]}", """
                },{"key":"alpha:z","stack":8,"craft_remainder":"minecraft:bucket"}]}""");
        var dependent = source("beta", """
            {"id":"beta","storage":2,"format":1,"wire":3,
            "requires":[{"id":"alpha","wire":2}],
            "items":[{"key":"beta:y","stack":64,"craft_remainder":"alpha:x"}]}
            """);
        var ordered = Catalog.collect(List.of(dependent, source("alpha", chain)));
        assert ordered.items().getFirst().key().equals("alpha:x");
        assert ordered.creationOrder().stream().map(Catalog.Entry::key).toList()
                .equals(List.of("alpha:z", "alpha:x", "beta:y"));
        for (var bad : List.of("minecraft:air", "minecraft:../x", "beta:x", "x", "alpha:x", "alpha:no")) {
            var malformed = source("alpha", linked.replace("minecraft:brick", bad));
            fail(() -> Catalog.collect(List.of(malformed, second)).creationOrder());
        }
        var cyclic = source("alpha", chain.replace("minecraft:bucket", "alpha:x"));
        fail(() -> Catalog.collect(List.of(cyclic)).creationOrder());
        String variant = a.replace("16}", """
                16,"components":{"minecraft:rarity":"rare","minecraft:enchantable":"{value:9}"}}""");
        String reordered = a.replace("16}", """
                16,"components":{"minecraft:enchantable":"{value:9}","minecraft:rarity":"rare"}}""");
        var v1 = Catalog.collect(List.of(source("alpha", variant), second));
        var v2 = Catalog.collect(List.of(second, source("alpha", reordered)));
        var c1 = Handshake.report(v1, rows, "blocks");
        assert !java.util.Arrays.equals(full, c1);
        assert java.util.Arrays.equals(c1, Handshake.report(v2, rows, "blocks"));
        for (var bad : List.of(variant.replace("rarity","enchantable"),
                variant.replace("\"rare\"", "false"), variant.replace("minecraft:", "else:"))) {
            var source = source("alpha", bad);
            fail(() -> Catalog.collect(List.of(source)));
        }
        System.out.println("FULL " + new String(full, UTF_8));
        var ok = rows.get(3);
        rows.set(3, new Handshake.Row(3, "alpha:x", 64));
        fail(() -> Handshake.report(c, rows, "blocks"));
        rows.set(3, ok);

        var many = new ArrayList<Catalog.Entry>();
        for (int i = 0; i < 2000; i++) {
            String key = "bulk:unit/n" + (10000 + i);
            many.add(new Catalog.Entry(key, 32, null, java.util.Map.of(), null));
            rows.add(new Handshake.Row(rows.size(), key, 32));
        }
        var manyPacks = new ArrayList<>(c.packs());
        manyPacks.add(new Catalog.Pack("bulk", 4, List.of(), many, List.of(), List.of(), List.of(), List.of()));
        var report = Handshake.report(new Catalog(manyPacks, many, List.of(), List.of(), List.of(), List.of()), rows, "blocks");
        var json = JsonParser.parseString(new String(report, UTF_8)).getAsJsonObject();
        assert json.get("blocks").getAsString().equals("blocks");
        assert json.get("summary").getAsString().length() == 64;
        assert !json.has("modules") && json.has("offers");
        codec(report);
        System.out.println("COMPACT " + new String(report, UTF_8));
        System.out.println("PASS descriptors, block products, raw IDs, stack sizes, nonce, 2002-item compact report");
        componentDefaults();
        System.out.println("PASS item component defaults");
    }
}
