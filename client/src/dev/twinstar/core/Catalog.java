package dev.twinstar.core;

import com.google.gson.Strictness;
import dev.twinstar.api.BlockSpec;
import dev.twinstar.api.EffectSpec;
import dev.twinstar.api.EntitySpec;
import net.minecraft.world.effect.MobEffectCategory;
import dev.twinstar.api.MenuSpec;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Immutable after discovery. Item order is ASCII order of the whole key, including ':'. */
record Catalog(List<Pack> packs, List<Entry> items, List<BlockEntry> blocks,
               List<EntitySpec> entities, List<MenuSpec> menus, List<EffectSpec> effects) {
    static final int MAX_BYTES = 1 << 20;
    private static final Set<String> RESERVED = Set.of("minecraft", "pumpkin", "twinstar", "fabric", "fabricloader", "java");

    record Source(String modId, Path manifest) {}
    record Pack(String id, int wire, List<Dependency> requires, List<Entry> items,
                List<BlockEntry> blocks, List<EntitySpec> entities, List<MenuSpec> menus, List<EffectSpec> effects) {}
    record BlockEntry(String key, BlockSpec block, boolean paired) {}
    record Dependency(String id, int wire) {}
    record Entry(String key, int stack, BlockSpec block, Map<String, String> components,
                 String craftRemainder) {}

    static Catalog discover(Iterable<? extends ModContainer> mods) {
        var sources = new ArrayList<Source>();
        for (var mod : mods) {
            mod.findPath("twinstar.json").ifPresent(path ->
                    sources.add(new Source(mod.getMetadata().getId(), path)));
        }
        return collect(sources);
    }

    <T> Map<String, T> factories(FabricLoader loader, String point, Class<T> type) {
        var result = new TreeMap<String, T>();
        for (var entry : loader.getEntrypointContainers(point, type)) {
            String owner = entry.getProvider().getMetadata().getId();
            require(packs.stream().anyMatch(p -> p.id().equals(owner)), "Missing twinstar.json for " + owner);
            require(result.putIfAbsent(owner, entry.getEntrypoint()) == null, "Duplicate " + point + " for " + owner);
        }
        return result;
    }

    List<Entry> creationOrder() {
        if (items.stream().noneMatch(e -> e.craftRemainder() != null)) return items;
        var byKey = new java.util.HashMap<String, Entry>();
        for (var entry : items) byKey.put(entry.key(), entry);
        var result = new ArrayList<Entry>(items.size());
        var done = new java.util.HashSet<String>();
        var active = new java.util.HashSet<String>();
        var pending = new java.util.ArrayDeque<Entry>();
        for (var start : items) {
            Entry entry = start;
            while (!done.contains(entry.key())) {
                require(active.add(entry.key()), "Circular crafting remainder at " + entry.key());
                pending.push(entry);
                String target = entry.craftRemainder();
                if (target == null || target.startsWith("minecraft:")) break;
                entry = byKey.get(target);
                require(entry != null, "Unknown crafting remainder " + target);
            }
            while (!pending.isEmpty()) {
                var next = pending.pop();
                active.remove(next.key());
                done.add(next.key());
                result.add(next);
            }
        }
        return result;
    }

    static Catalog collect(List<Source> sources) {
        var packs = new TreeMap<String, Pack>();
        var items = new TreeMap<String, Entry>();
        var blocks = new TreeMap<String, BlockEntry>();
        var entities = new TreeMap<String, EntitySpec>();
        var menus = new TreeMap<String, MenuSpec>();
        var effects = new TreeMap<String, EffectSpec>();
        var effectNames = new HashSet<String>();
        for (Source source : sources) {
            Pack pack;
            try (var stream = Files.newInputStream(source.manifest())) {
                byte[] bytes = stream.readNBytes(MAX_BYTES + 1);
                require(bytes.length <= MAX_BYTES, "twinstar.json exceeds 1048576 bytes");
                String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
                pack = parse(source.modId(), json);
            } catch (IOException | RuntimeException ex) {
                throw new IllegalArgumentException("Bad twinstar.json from " + source.modId()
                        + ": " + ex.getMessage(), ex);
            }
            require(packs.putIfAbsent(pack.id(), pack) == null, "Duplicate module " + pack.id());
            for (var effect : pack.effects()) {
                require(effects.putIfAbsent(effect.key(), effect) == null, "Duplicate effect " + effect.key());
                require(effectNames.add(effect.key().replace('/', '.')),
                        "Duplicate effect translation key for " + effect.key());
            }
            for (var menu : pack.menus()) {
                require(menus.putIfAbsent(menu.key(), menu) == null, "Duplicate menu " + menu.key());
            }
            for (var entity : pack.entities()) {
                require(entities.putIfAbsent(entity.key(), entity) == null, "Duplicate entity " + entity.key());
            }
            for (var block : pack.blocks()) {
                require(blocks.putIfAbsent(block.key(), block) == null, "Duplicate block " + block.key());
            }
            for (Entry item : pack.items()) {
                String target = item.craftRemainder();
                if (target != null) {
                    String owner = target.split(":", 2)[0];
                    require(validKey(owner, target) && !target.equals("minecraft:air")
                            && (owner.equals("minecraft") || owner.equals(pack.id())
                            || pack.requires().stream().anyMatch(d -> owner.equals(d.id()))),
                            "Invalid crafting remainder " + item.key() + " -> " + target);
                }
                require(items.putIfAbsent(item.key(), item) == null, "Duplicate item " + item.key());
            }
        }
        int room = BlockSpec.MAX_STATES;
        for (var block : blocks.values()) {
            room -= block.block().count();
            require(room >= 0, "Block state capacity exceeded at " + block.key());
        }
        var ready = new java.util.HashSet<String>();
        while (ready.size() < packs.size()) {
            int mark = ready.size();
            for (var pack : packs.values()) {
                if (ready.contains(pack.id())) continue;
                boolean waiting = false;
                for (var dep : pack.requires()) {
                    var provider = packs.get(dep.id());
                    require(provider != null && provider.wire() == dep.wire(),
                            pack.id() + " requires " + dep.id() + " wire " + dep.wire());
                    waiting |= !ready.contains(dep.id());
                }
                if (!waiting) ready.add(pack.id());
            }
            require(mark < ready.size(), "Circular TwinStar dependencies");
        }
        return new Catalog(List.copyOf(packs.values()), List.copyOf(items.values()),
                List.copyOf(blocks.values()), List.copyOf(entities.values()), List.copyOf(menus.values()),
                List.copyOf(effects.values()));
    }

    private static Pack parse(String owner, String json) throws IOException {
        String id = null;
        int wire = 0, format = 0, storage = 0;
        List<Dependency> requires = null;
        List<Entry> items = null;
        List<BlockEntry> blocks = null;
        List<EntitySpec> entities = null;
        List<MenuSpec> menus = null;
        List<EffectSpec> effects = null;
        try (var in = reader(json)) {
            in.beginObject();
            while (in.hasNext()) {
                String name = in.nextName();
                switch (name) {
                    case "id" -> {
                        require(id == null, "Duplicate id");
                        id = string(in);
                    }
                    case "format" -> {
                        require(format == 0, "Duplicate format");
                        format = positive(in, 1);
                    }
                    case "storage" -> {
                        require(storage == 0, "Duplicate storage");
                        storage = positive(in, 65535);
                    }
                    case "requires" -> {
                        require(requires == null, "Duplicate requires");
                        requires = dependencies(in);
                    }
                    case "wire" -> {
                        require(wire == 0, "Duplicate wire");
                        wire = positive(in, 65535);
                    }
                    case "blocks" -> {
                        require(blocks == null, "Duplicate blocks");
                        blocks = new ArrayList<>();
                        in.beginObject();
                        while (in.hasNext()) {
                            String key = in.nextName();
                            require(validKey(owner, key), "Invalid block key " + key);
                            blocks.add(new BlockEntry(key, block(in), false));
                        }
                        in.endObject();
                    }
                    case "menus" -> {
                        require(menus == null, "Duplicate menus");
                        menus = new ArrayList<>();
                        in.beginObject();
                        while (in.hasNext()) {
                            String key = in.nextName();
                            require(validKey(owner, key), "Invalid menu key " + key);
                            menus.add(new MenuSpec(key, positive(in, 256)));
                        }
                        in.endObject();
                    }
                    case "effects" -> {
                        require(effects == null, "Duplicate effects");
                        effects = new ArrayList<>();
                        in.beginObject();
                        while (in.hasNext()) effects.add(effect(owner, in));
                        in.endObject();
                    }
                    case "entities" -> {
                        require(entities == null, "Duplicate entities");
                        entities = new ArrayList<>();
                        in.beginArray();
                        while (in.hasNext()) entities.add(entity(owner, in));
                        in.endArray();
                    }
                    case "items" -> {
                        require(items == null, "Duplicate items");
                        items = new ArrayList<>();
                        in.beginArray();
                        while (in.hasNext()) items.add(item(owner, in));
                        in.endArray();
                    }
                    default -> throw new IllegalArgumentException("Unknown field " + name);
                }
            }
            in.endObject();
            require(in.peek() == JsonToken.END_DOCUMENT, "Trailing data");
        }
        require(owner.equals(id) && id.matches("[a-z][a-z0-9_-]{1,55}") && !RESERVED.contains(id),
                "Invalid or mismatched module id " + id);
        require(format == 1 && wire > 0 && storage > 0 && requires != null && items != null,
                "Missing module fields");
        items.sort(Comparator.comparing(Entry::key));
        if (blocks == null) blocks = new ArrayList<>();
        for (var item : items) {
            if (item.block() != null) blocks.add(new BlockEntry(item.key(), item.block(), true));
        }
        return new Pack(id, wire, requires, List.copyOf(items), List.copyOf(blocks),
                entities == null ? List.of() : List.copyOf(entities),
                menus == null ? List.of() : List.copyOf(menus),
                effects == null ? List.of() : List.copyOf(effects));
    }

    private static List<Dependency> dependencies(JsonReader in) throws IOException {
        var out = new ArrayList<Dependency>();
        var seen = new java.util.HashSet<String>();
        in.beginArray();
        while (in.hasNext()) {
            in.beginObject();
            String id = null;
            int wire = 0;
            while (in.hasNext()) {
                switch (in.nextName()) {
                    case "id" -> {
                        require(id == null, "Duplicate dependency id");
                        id = string(in);
                    }
                    case "wire" -> {
                        require(wire == 0, "Duplicate dependency wire");
                        wire = positive(in, 65535);
                    }
                    default -> throw new IllegalArgumentException("Unknown dependency field");
                }
            }
            in.endObject();
            require(id != null && wire > 0 && seen.add(id), "Invalid or duplicate dependency");
            out.add(new Dependency(id, wire));
        }
        in.endArray();
        return List.copyOf(out);
    }

    private static Entry item(String owner, JsonReader in) throws IOException {
        String key = null;
        int stack = 0;
        BlockSpec block = null;
        String remainder = null;
        Map<String, String> components = null;
        in.beginObject();
        while (in.hasNext()) {
            String name = in.nextName();
            switch (name) {
                case "key" -> {
                    require(key == null, "Duplicate key");
                    key = string(in);
                }
                case "stack" -> {
                    require(stack == 0, "Duplicate stack");
                    stack = positive(in, 64);
                }
                case "craft_remainder" -> {
                    require(remainder == null, "Duplicate craft_remainder");
                    remainder = string(in);
                }
                case "components" -> {
                    require(components == null, "Duplicate components");
                    var entries = new TreeMap<String, String>();
                    in.beginObject();
                    while (in.hasNext()) {
                        String type = in.nextName();
                        String raw = string(in);
                        require(type.matches("minecraft:[a-z0-9_]+") && !raw.isBlank(),
                                "Expected a vanilla component key and SNBT value");
                        require(entries.putIfAbsent(type, raw) == null, "Duplicate component " + type);
                    }
                    in.endObject();
                    components = java.util.Collections.unmodifiableSortedMap(entries);
                }
                case "block" -> {
                    require(block == null, "Duplicate block");
                    block = block(in);
                }
                default -> throw new IllegalArgumentException("Unknown item field " + name);
            }
        }
        in.endObject();
        require(stack != 0 && validKey(owner, key),
                "Invalid item or stack " + key);
        return new Entry(key, stack, block, components == null ? Map.of() : components, remainder);
    }

    private static boolean validKey(String owner, String key) {
        return key != null && key.length() <= 160 && key.startsWith(owner + ":")
                && java.util.Arrays.stream(key.substring(owner.length() + 1).split("/", -1))
                .allMatch(p -> p.matches("[a-z0-9_.-]+") && !p.equals(".") && !p.equals(".."));
    }

    private static float dimension(JsonReader in) throws IOException {
        require(in.peek() == JsonToken.NUMBER, "Expected number at " + in.getPath());
        return Float.parseFloat(in.nextString());
    }

    private static EffectSpec effect(String owner, JsonReader in) throws IOException {
        String key = in.nextName();
        require(validKey(owner, key), "Invalid effect key " + key);
        MobEffectCategory category = null;
        int color = -1;
        in.beginObject();
        while (in.hasNext()) {
            switch (in.nextName()) {
                case "color" -> {
                    require(color < 0 && in.peek() == JsonToken.NUMBER, "Expected one color for " + key);
                    String raw = in.nextString();
                    require(raw.matches("0|[1-9][0-9]{0,7}"), "Expected RGB integer for " + key);
                    color = Integer.parseInt(raw);
                }
                case "category" -> {
                    require(category == null, "Duplicate category for " + key);
                    category = switch (string(in)) {
                        case "beneficial" -> MobEffectCategory.BENEFICIAL;
                        case "neutral" -> MobEffectCategory.NEUTRAL;
                        case "harmful" -> MobEffectCategory.HARMFUL;
                        default -> throw new IllegalArgumentException("Invalid effect category for " + key);
                    };
                }
                default -> throw new IllegalArgumentException("Unknown effect field for " + key);
            }
        }
        in.endObject();
        require(category != null && color >= 0 && color <= 0xffffff, "Invalid effect " + key);
        return new EffectSpec(key, category, color);
    }

    private static EntitySpec entity(String owner, JsonReader in) throws IOException {
        String key = null;
        float width = 0, height = 0;
        Float eye = null;
        int range = 5, interval = 3;
        boolean living = false, mob = false;
        var fields = new java.util.HashSet<String>();
        in.beginObject();
        while (in.hasNext()) {
            String field = in.nextName();
            require(fields.add(field), "Duplicate entity field " + field);
            switch (field) {
                case "key" -> key = string(in);
                case "width" -> width = dimension(in);
                case "height" -> height = dimension(in);
                case "eye_height" -> eye = dimension(in);
                case "living" -> living = in.nextBoolean();
                case "mob" -> mob = in.nextBoolean();
                case "tracking_range" -> range = positive(in, 32);
                case "update_interval" -> interval = positive(in, 1200);
                default -> throw new IllegalArgumentException("Unknown entity field " + field);
            }
        }
        in.endObject();
        require(validKey(owner, key), "Invalid entity key " + key);
        return new EntitySpec(key, width, height, eye == null ? .85f * height : eye, living, range, interval, mob);
    }

    private static BlockSpec block(JsonReader in) throws IOException {
        in.beginObject();
        PhysicsReader physics = null;
        Boolean entity = null;
        int slots = 0;
        Map<Integer, BlockSpec.Access> access = null;
        Set<BlockSpec.Wake> wake = null;
        List<BlockSpec.Axis> axes = null;
        while (in.hasNext()) {
            switch (in.nextName()) {
                case "properties" -> {
                    require(axes == null, "Duplicate block properties");
                    axes = axes(in);
                }
                case "wake_on" -> {
                    require(wake == null, "Duplicate wake_on");
                    wake = java.util.EnumSet.noneOf(BlockSpec.Wake.class);
                    in.beginArray();
                    while (in.hasNext()) {
                        var trigger = switch (string(in)) {
                            case "place" -> BlockSpec.Wake.PLACE;
                            case "neighbor" -> BlockSpec.Wake.NEIGHBOR;
                            case "inventory" -> BlockSpec.Wake.INVENTORY;
                            default -> throw new IllegalArgumentException("Unknown wake trigger");
                        };
                        require(wake.add(trigger), "Duplicate wake trigger");
                    }
                    in.endArray();
                }
                case "slot_access" -> {
                    require(access == null, "Duplicate slot_access");
                    access = slotAccess(in);
                }
                case "slots" -> {
                    require(slots == 0, "Duplicate slot count");
                    slots = positive(in, 256);
                }
                case "entity" -> {
                    require(entity == null && in.peek() == JsonToken.BOOLEAN, "Expected one entity flag");
                    entity = in.nextBoolean();
                }
                case "physics" -> {
                    require(physics == null, "Duplicate block physics");
                    physics = new PhysicsReader(in);
                }
                default -> throw new IllegalArgumentException("Unknown block field");
            }
        }
        in.endObject();
        require(axes != null, "Expected block.properties");
        var spec = new BlockSpec(axes);
        return new BlockSpec(spec.properties(), physics == null ? null : physics.compile(spec), Boolean.TRUE.equals(entity), slots,
                access == null ? Map.of() : access, wake == null ? Set.of() : wake);
    }

    private static int ports(JsonReader in) throws IOException {
        int bits = 0;
        in.beginArray();
        while (in.hasNext()) {
            int bit = switch (string(in)) {
                case "down" -> 1;
                case "up" -> 2;
                case "north" -> 4;
                case "south" -> 8;
                case "west" -> 16;
                case "east" -> 32;
                case "player" -> BlockSpec.Access.PLAYER;
                default -> throw new IllegalArgumentException("Unknown slot access port");
            };
            require((bits & bit) == 0, "Duplicate slot access port");
            bits |= bit;
        }
        in.endArray();
        return bits;
    }

    private static Map<Integer, BlockSpec.Access> slotAccess(JsonReader in) throws IOException {
        var result = new TreeMap<Integer, BlockSpec.Access>();
        in.beginArray();
        while (in.hasNext()) {
            var slots = new ArrayList<Integer>();
            int insert = -1, extract = -1;
            in.beginObject();
            while (in.hasNext()) {
                switch (in.nextName()) {
                    case "slots" -> {
                        require(slots.isEmpty(), "Duplicate access slots");
                        in.beginArray();
                        while (in.hasNext()) {
                            require(in.peek() == JsonToken.NUMBER && slots.size() < 256, "Expected slot number");
                            var raw = in.nextString();
                            require(raw.matches("0|[1-9][0-9]{0,2}") && Integer.parseInt(raw) < 256,
                                    "Invalid slot index");
                            slots.add(Integer.valueOf(raw));
                        }
                        require(!slots.isEmpty(), "Empty slot access group");
                        in.endArray();
                    }
                    case "insert" -> {
                        require(insert < 0, "Duplicate insert list");
                        insert = ports(in);
                    }
                    case "extract" -> {
                        require(extract < 0, "Duplicate extract list");
                        extract = ports(in);
                    }
                    default -> throw new IllegalArgumentException("Unknown slot access field");
                }
            }
            in.endObject();
            require(!slots.isEmpty() && insert >= 0 && extract >= 0, "Incomplete slot access group");
            var rule = new BlockSpec.Access(insert, extract);
            for (var slot : slots) require(result.putIfAbsent(slot, rule) == null, "Duplicate slot access index");
        }
        in.endArray();
        return result;
    }

    private static List<BlockSpec.Axis> axes(JsonReader in) throws IOException {
        var axes = new ArrayList<BlockSpec.Axis>();
        in.beginArray();
        while (in.hasNext()) {
            in.beginObject();
            String name = null;
            String initial = null;
            ArrayList<String> values = null;
            while (in.hasNext()) {
                switch (in.nextName()) {
                    case "name" -> {
                        require(name == null, "Duplicate property name");
                        name = string(in);
                    }
                    case "values" -> {
                        require(values == null, "Duplicate property values");
                        values = new ArrayList<>();
                        in.beginArray();
                        while (in.hasNext()) values.add(string(in));
                        in.endArray();
                    }
                    case "default" -> {
                        require(initial == null, "Duplicate default");
                        initial = string(in);
                    }
                    default -> throw new IllegalArgumentException("Unknown block property field");
                }
            }
            in.endObject();
            axes.add(new BlockSpec.Axis(name, values, initial));
        }
        in.endArray();
        return axes;
    }

    static JsonReader reader(String text) {
        var in = new JsonReader(new StringReader(text));
        in.setStrictness(Strictness.STRICT);
        return in;
    }

    static String string(JsonReader in) throws IOException {
        require(in.peek() == JsonToken.STRING, "Expected string at " + in.getPath());
        return in.nextString();
    }

    static int positive(JsonReader in, int max) throws IOException {
        require(in.peek() == JsonToken.NUMBER, "Expected integer at " + in.getPath());
        String value = in.nextString();
        require(value.matches("[1-9][0-9]{0,4}") && Integer.parseInt(value) <= max,
                "Expected integer from 1 to " + max + " at " + in.getPreviousPath());
        return Integer.parseInt(value);
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }
}
