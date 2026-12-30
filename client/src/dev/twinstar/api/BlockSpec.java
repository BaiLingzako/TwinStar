package dev.twinstar.api;

import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** A finite state space with ordered string values. */
public record BlockSpec(List<Axis> properties, BlockPhysics physics, boolean entity, int slots,
                        Map<Integer, Access> slotAccess, Set<Wake> wakeOn) {
    public enum Wake { PLACE, NEIGHBOR, INVENTORY }

    public int wakeMask() {
        return (wakeOn.contains(Wake.PLACE) ? 1 : 0)
                | (wakeOn.contains(Wake.NEIGHBOR) ? 2 : 0)
                | (wakeOn.contains(Wake.INVENTORY) ? 4 : 0);
    }

    public record Access(int insert, int extract) {
        public static final int PLAYER = 64;
        public static final Access OPEN = new Access(127, 127);

        public Access {
            if ((insert | extract) < 0 || (insert | extract) > 127) {
                throw new IllegalArgumentException("Invalid slot access mask");
            }
        }

        public boolean mayPlace() { return (insert & PLAYER) != 0; }
        public boolean mayPickup() { return (extract & PLAYER) != 0; }
    }

    public Access access(int slot) {
        if (slot < 0 || slot >= slots) throw new IndexOutOfBoundsException(slot);
        return slotAccess.getOrDefault(slot, Access.OPEN);
    }

    public BlockSpec(List<Axis> properties, BlockPhysics physics, boolean entity, int slots) {
        this(properties, physics, entity, slots, Map.of(), Set.of());
    }

    public BlockSpec(List<Axis> properties, BlockPhysics physics, boolean entity) {
        this(properties, physics, entity, 0);
    }

    public BlockSpec(List<Axis> properties) {
        this(properties, null, false);
    }

    public BlockSpec(List<Axis> properties, BlockPhysics physics) {
        this(properties, physics, false);
    }

    public static final int MAX_STATES = 65535 - 37840;

    public record Axis(String name, List<String> values, String defaultValue) {
        private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]{0,63}");
        private static final Pattern VALUE = Pattern.compile("[a-z0-9_]{1,64}");

        public Axis {
            if (name == null || !NAME.matcher(name).matches() || values == null || values.size() < 2
                    || values.size() > MAX_STATES || defaultValue == null
                    || !values.contains(defaultValue) || new HashSet<>(values).size() != values.size()
                    || values.stream().anyMatch(v -> !VALUE.matcher(v).matches())) {
                throw new IllegalArgumentException("Invalid property or default for " + name);
            }
            values = List.copyOf(values);
        }
    }

    public BlockSpec {
        if (slots < 0 || slots > 256 || (slots > 0 && !entity)) {
            throw new IllegalArgumentException("Inventory needs a block entity and 1..256 slots");
        }
        wakeOn = Set.copyOf(wakeOn);
        if (slots == 0 && wakeOn.contains(Wake.INVENTORY)) {
            throw new IllegalArgumentException("Inventory wake requires slots");
        }
        var permissions = new TreeMap<Integer, Access>();
        slotAccess.forEach((index, access) -> {
            if (index < 0 || index >= slots || access == null) {
                throw new IllegalArgumentException("Invalid inventory slot " + index);
            }
            if (!access.equals(Access.OPEN)) permissions.put(index, access);
        });
        slotAccess = permissions.isEmpty() ? Map.of() : Collections.unmodifiableMap(permissions);
        properties = properties.stream().sorted(Comparator.comparing(Axis::name)).toList();
        int count = 1;
        String last = null;
        for (Axis p : properties) {
            if (p.name().equals(last)) throw new IllegalArgumentException("Duplicate property " + last);
            if (p.values().size() > MAX_STATES / count) {
                throw new IllegalArgumentException("Too many states at " + p.name());
            }
            count *= p.values().size();
            last = p.name();
        }
        if (physics != null && physics.states().size() != count) {
            throw new IllegalArgumentException("Physics and properties disagree");
        }
    }

    public int count() {
        int n = 1;
        for (var p : properties) n *= p.values().size();
        return n;
    }
}
