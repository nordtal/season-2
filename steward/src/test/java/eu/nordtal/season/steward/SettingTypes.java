package eu.nordtal.season.steward;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.settings.MemorySettingStore;
import eu.nordtal.season.settings.SettingsException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Writes the frontend's typed setting groups from every spec of {@link SettingRoots}.
 *
 * {@code :steward:generateApiTypes} runs it. {@code SettingTypesTest} fails while a committed file differs.
 */
public final class SettingTypes {

    static final Path TYPES = Path.of("frontend/src/lib/settings.gen.ts");
    static final Path GROUPS = Path.of("frontend/src/lib/settings.gen.json");

    private static final int WIDTH = 120;
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*");

    private SettingTypes() {}

    /** One value type per group, keyed by its path, with a secret left out because Steward never reads one. */
    static String types() {
        final StringBuilder out = new StringBuilder();
        out.append("/** The values of every setting group as its spec declares them; written by")
                .append(" `./gradlew :steward:generateApiTypes`. */\n");
        out.append("export type SettingValues = {\n");
        for (final Published group : published()) {
            out.append("  \"").append(group.id()).append("\": ");
            object(group.schema(), 1, out);
            out.append('\n');
        }
        return out.append("}\n").toString();
    }

    /** Each group's schema, defaults and whether it applies on save, one group per line. */
    static String groups() {
        final List<Published> all = published();
        final StringBuilder out = new StringBuilder("{\n");
        for (int at = 0; at < all.size(); at++) {
            final Published group = all.get(at);
            final JsonObject described = new JsonObject();
            described.addProperty("service", group.service());
            described.addProperty("name", group.name());
            described.addProperty("live", group.live());
            described.add("schema", group.schema());
            described.add("defaults", group.defaults());
            out.append("  \"")
                    .append(group.id())
                    .append("\": ")
                    .append(GSON.toJson(described))
                    .append(at + 1 < all.size() ? ",\n" : "\n");
        }
        return out.append("}\n").toString();
    }

    public static void main(final String[] args) {
        try {
            Files.writeString(TYPES, types(), StandardCharsets.UTF_8);
            Files.writeString(GROUPS, groups(), StandardCharsets.UTF_8);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private record Published(String service, String name, boolean live, JsonObject schema, JsonObject defaults) {

        String id() {
            return service + "/" + name;
        }
    }

    /** Every root as its process publishes it, in the order of {@link SettingRoots#ROOTS}. */
    private static List<Published> published() {
        final MemorySettingStore store = new MemorySettingStore();
        try {
            SettingRoots.publish(store);
        } catch (final SettingsException refused) {
            throw new IllegalStateException(refused);
        }
        final List<Published> all = new ArrayList<>();
        for (final SettingRoots.Root root : SettingRoots.ROOTS) {
            final SettingStore.Group group =
                    store.group(root.owner(), root.group().name()).orElseThrow();
            all.add(new Published(
                    group.service(),
                    group.name(),
                    group.live(),
                    JsonParser.parseString(group.schema()).getAsJsonObject(),
                    JsonParser.parseString(group.defaults()).getAsJsonObject()));
        }
        return all;
    }

    private static void object(final JsonObject node, final int depth, final StringBuilder out) {
        final String indent = "  ".repeat(depth + 1);
        final StringBuilder fields = new StringBuilder();
        final JsonObject children = node.getAsJsonObject("children");
        for (final JsonElement ordered : node.getAsJsonArray("order")) {
            final String key = ordered.getAsString();
            final JsonObject child = children.getAsJsonObject(key);
            if (child.get("secret").getAsBoolean()) {
                continue;
            }
            final String name = IDENTIFIER.matcher(key).matches() ? key : '"' + key + '"';
            fields.append(indent).append(name).append(':');
            value(child, depth + 1, indent.length() + name.length() + 2, fields);
            fields.append('\n');
        }
        if (fields.isEmpty()) {
            out.append("{}");
            return;
        }
        out.append("{\n").append(fields).append("  ".repeat(depth)).append('}');
    }

    private static void value(final JsonObject node, final int depth, final int column, final StringBuilder out) {
        final String kind = node.get("kind").getAsString();
        final boolean nested = node.has("order");
        if (kind.equals("MAP") || (kind.equals("LIST") && nested)) {
            out.append(' ');
            object(node, depth, out);
            out.append(kind.equals("LIST") ? "[]" : "");
            return;
        }
        final boolean list = kind.equals("LIST");
        final List<String> members = scalar(node);
        final String line = String.join(" | ", members);
        final String whole = list && members.size() > 1 ? "(" + line + ")[]" : line + (list ? "[]" : "");
        if (column + whole.length() <= WIDTH) {
            out.append(' ').append(whole);
            return;
        }
        final String indent = "  ".repeat(depth + 1);
        if (list) {
            out.append(" (\n");
            members.forEach(
                    member -> out.append(indent).append("| ").append(member).append('\n'));
            out.append("  ".repeat(depth)).append(")[]");
            return;
        }
        members.forEach(member -> out.append('\n').append(indent).append("| ").append(member));
    }

    /** A closed list of choices is a union of its values. Every other value is its wire type. */
    private static List<String> scalar(final JsonObject node) {
        if (node.get("choices") instanceof final JsonObject choices
                && choices.get("strict").getAsBoolean()
                && choices.get("values") instanceof final JsonArray values
                && !values.isEmpty()) {
            final List<String> members = new ArrayList<>();
            values.forEach(value -> members.add(GSON.toJson(value.getAsString())));
            return members;
        }
        final JsonElement type = node.get("type");
        return List.of(
                switch (type == null || type.isJsonNull() ? "STRING" : type.getAsString()) {
                    case "INTEGER", "DECIMAL" -> "number";
                    case "BOOLEAN" -> "boolean";
                    default -> "string";
                });
    }
}
