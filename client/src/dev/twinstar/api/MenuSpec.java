package dev.twinstar.api;

public record MenuSpec(String key, int slots) {
    public MenuSpec {
        if (slots < 1 || slots > 256) throw new IllegalArgumentException("Invalid slot count for " + key);
    }
}
