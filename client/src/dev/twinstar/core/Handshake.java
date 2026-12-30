package dev.twinstar.core;

import com.google.gson.Gson;
import net.minecraft.network.FriendlyByteBuf;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;

import static dev.twinstar.core.Catalog.require;
import static java.nio.charset.StandardCharsets.UTF_8;

final class Handshake {
    private static final Gson JSON = new Gson();
    private static final int LIMIT = 30_000;
    record Row(int id, String key, int stack) {}
    private record Module(String id, int wire, List<List<Object>> items) {}
    private record Report(int api, String registry, String blocks, String entities, String menus, List<Module> modules) {}
    private record Compact(int api, String registry, String blocks, String entities, String menus, String summary, List<List<Object>> offers) {}

    static long readHello(FriendlyByteBuf in) {
        require(in.readableBytes() == 9 && in.readUnsignedByte() == 1, "Incompatible TwinStar server");
        return in.readLong();
    }

    static byte[] readReport(FriendlyByteBuf in) {
        require(in.isReadable() && in.readableBytes() <= LIMIT, "Invalid report length");
        var report = new byte[in.readableBytes()];
        in.readBytes(report);
        return report;
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new AssertionError(ex);
        }
    }

    static String hash(StringBuilder bytes) {
        return HexFormat.of().formatHex(sha256().digest(bytes.toString().getBytes(UTF_8)));
    }

    static byte[] report(Catalog catalog, List<Row> rows, String blocks) {
        var table = new StringBuilder();
        var byKey = new HashMap<String, Row>();
        for (int n = 0; n < rows.size(); n++) {
            var row = rows.get(n);
            require(row.id() == n && byKey.put(row.key(), row) == null, "Bad item registry at " + n);
            table.append(n).append(' ').append(row.key()).append('\n');
        }
        for (var entry : catalog.items()) {
            entry.components().forEach((name, value) -> table.append("D ").append(entry.key()).append(' ')
                    .append(name).append(' ').append(value.getBytes(UTF_8).length)
                    .append(':').append(value).append('\n'));
        }
        for (var entry : catalog.items()) {
            if (entry.craftRemainder() != null) {
                table.append("R ").append(entry.key()).append(' ').append(entry.craftRemainder()).append('\n');
            }
        }
        EffectTable.inspect(table, catalog);
        String registry = hash(table);
        String entities = EntityTable.inspect(catalog);
        String menus = MenuTable.inspect(catalog);
        var summary = new StringBuilder("TwinStar/1\n");
        var modules = new ArrayList<Module>();
        var offers = new ArrayList<List<Object>>();
        for (var pack : catalog.packs()) {
            var items = new ArrayList<List<Object>>();
            summary.append("M ").append(pack.id()).append(' ').append(pack.wire()).append('\n');
            offers.add(List.of(pack.id(), pack.wire()));
            for (var def : pack.items()) {
                var row = byKey.get(def.key());
                require(row != null, "Missing registered item " + def.key());
                require(row.stack() == def.stack(), "Item stack limit differs from manifest " + def.key());
                summary.append("I ").append(row.key()).append(' ').append(row.id()).append(' ')
                        .append(row.stack()).append('\n');
                items.add(List.of(row.key(), row.id(), row.stack()));
            }
            modules.add(new Module(pack.id(), pack.wire(), items));
        }
        byte[] full = JSON.toJson(new Report(2, registry, blocks, entities, menus, modules)).getBytes(UTF_8);
        if (full.length <= LIMIT) return full;
        String digest = hash(summary);
        byte[] compact = JSON.toJson(new Compact(2, registry, blocks, entities, menus, digest, offers)).getBytes(UTF_8);
        if (compact.length <= LIMIT) return compact;
        return JSON.toJson(new Compact(2, registry, blocks, entities, menus, digest, null)).getBytes(UTF_8);
    }
}
