package dev.twinstar.api;

import java.util.Objects;
import java.util.function.Consumer;

/** One instance per client entity, accessed on the client thread. */
public final class EntityState {
    public interface Receiver {
        EntityState twinStarState();
    }

    private final Consumer<byte[]> decode;
    private long revision;

    public EntityState(Consumer<byte[]> decode) {
        this.decode = Objects.requireNonNull(decode);
    }

    public long revision() {
        return revision;
    }

    public void accept(long version, byte[] data) {
        if (version <= revision) return;
        decode.accept(data);
        revision = version;
    }
}
