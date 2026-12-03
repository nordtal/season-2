package eu.nordtal.season.steward.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import org.jspecify.annotations.Nullable;

/**
 * Decodes safe display metadata from Paper's {@code ItemStack#serializeAsBytes} payload.
 * Malformed or empty payloads return {@link Metadata#EMPTY} rather than failing the read.
 */
final class ItemNbt {

    private static final int END = 0;
    private static final int BYTE = 1;
    private static final int SHORT = 2;
    private static final int INT = 3;
    private static final int LONG = 4;
    private static final int FLOAT = 5;
    private static final int DOUBLE = 6;
    private static final int BYTE_ARRAY = 7;
    private static final int STRING = 8;
    private static final int LIST = 9;
    private static final int COMPOUND = 10;
    private static final int INT_ARRAY = 11;
    private static final int LONG_ARRAY = 12;
    private static final int MAX_DEPTH = 64;
    private static final int MAX_BYTES = 256 * 1024;
    private static final int MAX_LIST = 4096;

    private ItemNbt() {}

    /** Display metadata extracted from one item stack's NBT payload. */
    record Metadata(
            @Nullable String displayName,
            List<Inventories.Enchantment> enchantments,
            List<String> lore,
            @Nullable Integer damage,
            @Nullable Integer maxDamage,
            @Nullable List<Inventories.ContainedStack> contents) {

        static final Metadata EMPTY = new Metadata(null, List.of(), List.of(), null, null, null);
    }

    /** Extracts display metadata from {@code data}, returning {@link Metadata#EMPTY} when unreadable. */
    static Metadata decode(final byte[] data) {
        if (data.length < 3) {
            return Metadata.EMPTY;
        }
        try {
            final byte[] raw = isGzip(data) ? gunzip(data) : data;
            final Map<String, Object> root = readRoot(raw);
            return extract(root);
        } catch (final IOException | RuntimeException ignored) {
            return Metadata.EMPTY;
        }
    }

    private static boolean isGzip(final byte[] data) {
        return (data[0] & 0xFF) == 0x1F && (data[1] & 0xFF) == 0x8B;
    }

    private static byte[] gunzip(final byte[] data) throws IOException {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(data))) {
            final byte[] out = in.readNBytes(MAX_BYTES + 1);
            if (out.length > MAX_BYTES) {
                throw new IOException("item NBT exceeds limit");
            }
            return out;
        }
    }

    private static Map<String, Object> readRoot(final byte[] raw) throws IOException {
        final DataInputStream in = new DataInputStream(new ByteArrayInputStream(raw));
        if (in.readUnsignedByte() != COMPOUND) {
            throw new IOException("root is not a compound");
        }
        in.readUTF();
        return readCompound(in, 0);
    }

    private static Map<String, Object> readCompound(final DataInputStream in, final int depth) throws IOException {
        final Map<String, Object> map = new LinkedHashMap<>();
        while (true) {
            final int type = in.readUnsignedByte();
            if (type == END) {
                return map;
            }
            final String name = in.readUTF();
            map.put(name, readValue(in, type, depth + 1));
        }
    }

    private static Object readValue(final DataInputStream in, final int type, final int depth) throws IOException {
        if (depth > MAX_DEPTH) {
            throw new IOException("NBT depth limit exceeded");
        }
        return switch (type) {
            case BYTE -> in.readByte();
            case SHORT -> in.readShort();
            case INT -> in.readInt();
            case LONG -> in.readLong();
            case FLOAT -> in.readFloat();
            case DOUBLE -> in.readDouble();
            case BYTE_ARRAY -> skipBytes(in, readLength(in, 1));
            case STRING -> in.readUTF();
            case LIST -> readList(in, depth);
            case COMPOUND -> readCompound(in, depth);
            case INT_ARRAY -> skipBytes(in, readLength(in, 4) * 4);
            case LONG_ARRAY -> skipBytes(in, readLength(in, 8) * 8);
            default -> throw new IOException("unknown NBT tag " + type);
        };
    }

    private static List<Object> readList(final DataInputStream in, final int depth) throws IOException {
        final int elementType = in.readUnsignedByte();
        final int size = in.readInt();
        if (size < 0 || size > MAX_LIST) {
            throw new IOException("NBT list size out of bounds: " + size);
        }
        final List<Object> list = new ArrayList<>(Math.min(size, 64));
        for (int i = 0; i < size; i++) {
            list.add(readValue(in, elementType, depth + 1));
        }
        return list;
    }

    private static int readLength(final DataInputStream in, final int unit) throws IOException {
        final int count = in.readInt();
        if (count < 0 || (long) count * unit > MAX_BYTES) {
            throw new IOException("NBT array length out of bounds: " + count);
        }
        return count;
    }

    private static byte[] skipBytes(final DataInputStream in, final int bytes) throws IOException {
        in.skipNBytes(bytes);
        return new byte[0];
    }

    private static Metadata extract(final Map<String, Object> root) {
        final Map<String, Object> components = asMap(root.get("components"));
        final Map<String, Object> tag = asMap(root.get("tag"));
        final @Nullable String displayName = extractDisplayName(components, tag);
        final List<Inventories.Enchantment> enchantments = extractEnchantments(components, tag);
        final List<String> lore = extractLore(components, tag);
        final @Nullable Integer damage = extractInt(components, "minecraft:damage", tag, "Damage");
        final @Nullable Integer maxDamage = asInt(components.get("minecraft:max_damage"));
        return new Metadata(displayName, enchantments, lore, damage, maxDamage, contents(components, tag));
    }

    private static @Nullable String extractDisplayName(
            final Map<String, Object> components, final Map<String, Object> tag) {
        final @Nullable String custom = textOf(components.get("minecraft:custom_name"));
        if (custom != null) {
            return custom;
        }
        final @Nullable String itemName = textOf(components.get("minecraft:item_name"));
        if (itemName != null) {
            return itemName;
        }
        final Map<String, Object> display = asMap(tag.get("display"));
        return textOf(display.get("Name"));
    }

    private static List<Inventories.Enchantment> extractEnchantments(
            final Map<String, Object> components, final Map<String, Object> tag) {
        final Map<String, Integer> levels = new LinkedHashMap<>();
        collectComponentEnchantments(components.get("minecraft:enchantments"), levels);
        collectComponentEnchantments(components.get("minecraft:stored_enchantments"), levels);
        collectLegacyEnchantments(tag.get("Enchantments"), levels);
        collectLegacyEnchantments(tag.get("StoredEnchantments"), levels);
        return levels.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.naturalOrder()))
                .map(entry -> new Inventories.Enchantment(entry.getKey(), entry.getValue()))
                .toList();
    }

    private static void collectComponentEnchantments(final @Nullable Object raw, final Map<String, Integer> out) {
        final Map<String, Object> map = asMap(raw);
        if (map.isEmpty()) {
            return;
        }
        final Map<String, Object> source = map.containsKey("levels") ? asMap(map.get("levels")) : map;
        source.forEach((key, value) -> {
            final @Nullable Integer level = asInt(value);
            if (level != null && level > 0) {
                out.put(key, level);
            }
        });
    }

    private static void collectLegacyEnchantments(final @Nullable Object raw, final Map<String, Integer> out) {
        if (!(raw instanceof List<?> list)) {
            return;
        }
        for (final Object entry : list) {
            final Map<String, Object> map = asMap(entry);
            final @Nullable String id = map.get("id") instanceof String s ? s : null;
            final @Nullable Integer level = asInt(map.get("lvl"));
            if (id != null && level != null && level > 0) {
                out.put(id, level);
            }
        }
    }

    private static List<String> extractLore(final Map<String, Object> components, final Map<String, Object> tag) {
        final Object raw = components.containsKey("minecraft:lore")
                ? components.get("minecraft:lore")
                : asMap(tag.get("display")).get("Lore");
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        final List<String> lines = new ArrayList<>();
        for (final Object entry : list) {
            final @Nullable String line = textOf(entry);
            if (line != null) {
                lines.add(line);
            }
        }
        return List.copyOf(lines);
    }

    private static @Nullable List<Inventories.ContainedStack> contents(
            final Map<String, Object> components, final Map<String, Object> tag) {
        if (components.get("minecraft:container") instanceof List<?> container) {
            return contained(container);
        }
        if (components.get("minecraft:bundle_contents") instanceof List<?> bundle) {
            return contained(bundle);
        }
        final Map<String, Object> blockEntity = asMap(tag.get("BlockEntityTag"));
        if (blockEntity.get("Items") instanceof List<?> items) {
            return contained(items);
        }
        return null;
    }

    private static List<Inventories.ContainedStack> contained(final List<?> items) {
        final List<Inventories.ContainedStack> stacks = new ArrayList<>();
        for (final Object value : items) {
            final Map<String, Object> entry = asMap(value);
            final Map<String, Object> item = entry.containsKey("item") ? asMap(entry.get("item")) : entry;
            final Integer count = asInt(item.getOrDefault("count", item.get("Count")));
            if (item.get("id") instanceof String id && (count == null || count > 0) && !"minecraft:air".equals(id)) {
                final Map<String, Object> components = asMap(item.get("components"));
                final Map<String, Object> tag = asMap(item.get("tag"));
                stacks.add(new Inventories.ContainedStack(
                        id, count == null ? 1 : count, extractDisplayName(components, tag), contents(components, tag)));
            }
        }
        return List.copyOf(stacks);
    }

    private static @Nullable Integer extractInt(
            final Map<String, Object> components,
            final String componentKey,
            final Map<String, Object> tag,
            final String tagKey) {
        final @Nullable Integer fromComponent = asInt(components.get(componentKey));
        return fromComponent != null ? fromComponent : asInt(tag.get(tagKey));
    }

    private static @Nullable String textOf(final @Nullable Object value) {
        if (value == null) {
            return null;
        }
        final String text = switch (value) {
            case String raw -> plainFromString(raw);
            case Map<?, ?> map -> plainFromCompound(map);
            case List<?> list -> plainFromList(list);
            default -> "";
        };
        final String trimmed = text.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String plainFromString(final String raw) {
        final String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        if ((trimmed.startsWith("{") && trimmed.endsWith("}"))
                || (trimmed.startsWith("[") && trimmed.endsWith("]"))
                || (trimmed.startsWith("\"") && trimmed.endsWith("\""))) {
            try {
                return plainFromJson(JsonParser.parseString(trimmed));
            } catch (final RuntimeException ignored) {
                return trimmed;
            }
        }
        return trimmed;
    }

    private static String plainFromJson(final JsonElement element) {
        if (element.isJsonPrimitive()) {
            return element.getAsString();
        }
        if (element.isJsonArray()) {
            final StringBuilder out = new StringBuilder();
            for (final JsonElement child : element.getAsJsonArray()) {
                out.append(plainFromJson(child));
            }
            return out.toString();
        }
        if (element.isJsonObject()) {
            final JsonObject obj = element.getAsJsonObject();
            final StringBuilder out = new StringBuilder();
            if (obj.has("text") && obj.get("text").isJsonPrimitive()) {
                out.append(obj.get("text").getAsString());
            } else if (obj.has("translate") && obj.get("translate").isJsonPrimitive()) {
                out.append(obj.get("translate").getAsString());
            }
            if (obj.has("extra") && obj.get("extra").isJsonArray()) {
                final JsonArray extra = obj.getAsJsonArray("extra");
                for (final JsonElement child : extra) {
                    out.append(plainFromJson(child));
                }
            }
            return out.toString();
        }
        return "";
    }

    private static String plainFromCompound(final Map<?, ?> map) {
        final StringBuilder out = new StringBuilder();
        if (map.get("text") instanceof String s) {
            out.append(s);
        } else if (map.get("translate") instanceof String s) {
            out.append(s);
        }
        if (map.get("extra") instanceof List<?> extra) {
            out.append(plainFromList(extra));
        }
        return out.toString();
    }

    private static String plainFromList(final List<?> list) {
        final StringBuilder out = new StringBuilder();
        for (final Object child : list) {
            if (child instanceof String s) {
                out.append(s);
            } else if (child instanceof Map<?, ?> map) {
                out.append(plainFromCompound(map));
            } else if (child instanceof List<?> nested) {
                out.append(plainFromList(nested));
            }
        }
        return out.toString();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(final @Nullable Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    private static @Nullable Integer asInt(final @Nullable Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }
}
