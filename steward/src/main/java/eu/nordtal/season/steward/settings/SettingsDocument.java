package eu.nordtal.season.steward.settings;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.database.setting.SettingRevisions;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.settings.Position;
import eu.nordtal.season.settings.Refers;
import eu.nordtal.season.settings.rule.DeclaredRule;
import eu.nordtal.season.settings.rule.SettingRules;
import eu.nordtal.season.spec.schema.SchemaNode;
import eu.nordtal.season.spec.schema.SettingType;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.http.BadRequestResponse;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Holds one group of settings as the form draws it. A value equal to the default removes its row. */
public final class SettingsDocument {

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();

    private static final Gson ENV_JSON =
            new GsonBuilder().setStrictness(Strictness.STRICT).create();

    private final SettingStore.Group group;
    private final JsonObject schema;
    private final JsonObject defaults;
    private final JsonObject values;
    private final List<String> overriddenPaths;
    private final Set<String> environment;
    private final String revision;
    private final Names names;

    private SettingsDocument(final SettingStore.Group group, final List<SettingStore.Value> stored, final Names names) {
        this.group = group;
        this.names = names;
        this.schema = JsonParser.parseString(group.schema()).getAsJsonObject();
        this.defaults = JsonParser.parseString(group.defaults()).getAsJsonObject();
        this.values = defaults.deepCopy();
        final List<String> overridden = new ArrayList<>();
        for (final SettingStore.Value value : stored) {
            final JsonObject node = nodeAt(value.path());
            if (node != null && !flag(node, "secret")) {
                put(values, value.path(), JsonParser.parseString(value.value()));
                overridden.add(value.path());
            }
        }
        overridden.sort(String::compareTo);
        this.overriddenPaths = List.copyOf(overridden);
        this.environment = group.environment().stream()
                .filter(path -> envNodeAt(path) != null)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        this.revision = revisionOf(stored);
    }

    static SettingsDocument of(
            final SettingStore.Group group, final List<SettingStore.Value> stored, final Names names) {
        return new SettingsDocument(group, stored, names);
    }

    /** Returns where the group lives and the values an admin changed, each at its path and without a secret. */
    Location location() {
        final JsonObject clean = cleanValues();
        final Map<String, JsonElement> changed = new LinkedHashMap<>();
        for (final String path : overriddenPaths) {
            final JsonElement held = at(clean, path);
            if (held != null) {
                changed.put(path, held);
            }
        }
        final Map<String, EnvOverride> envOverrides = envOverridesMap();
        return new Location(
                group.service(),
                group.name(),
                group.service() + "/" + group.name(),
                label(schema, group.name()),
                group.live(),
                group.problem(),
                true,
                true,
                changed,
                environment.stream().sorted().toList(),
                envOverrides);
    }

    /** Returns a fingerprint of the stored rows. A save sends it back, and a change in between is a conflict. */
    public static String revisionOf(final List<SettingStore.Value> stored) {
        return SettingRevisions.of(stored);
    }

    String revision() {
        return revision;
    }

    Document document() {
        final Map<String, ChoiceLabels> labels = new LinkedHashMap<>();
        collectChoiceLabels(schema, "", labels);
        return new Document(
                group.service(),
                group.name(),
                group.service() + "/" + group.name(),
                label(schema, group.name()),
                group.live(),
                group.problem(),
                true,
                true,
                revision,
                cleanValues(),
                overriddenPaths,
                environment.stream().sorted().toList(),
                envOverridesMap(),
                labels.isEmpty() ? null : labels);
    }

    /** Returns each environment override with its variable name and non-secret JSON value. */
    private Map<String, EnvOverride> envOverridesMap() {
        final Map<String, EnvOverride> out = new LinkedHashMap<>();
        for (final SettingStore.EnvOverride override : group.environmentOverrides()) {
            if (!environment.contains(override.path())) {
                continue;
            }
            final JsonObject node = envNodeAt(override.path());
            if (node != null) {
                out.put(override.path(), new EnvOverride(override.variable(), envValue(override, node)));
            }
        }
        return Map.copyOf(out);
    }

    private @Nullable JsonObject envNodeAt(final String path) {
        JsonObject node = schema;
        for (final String segment : path.split("\\.", -1)) {
            if (!"MAP".equals(kindOf(node))
                    || flag(node, "secret")
                    || Set.of("__proto__", "constructor", "prototype").contains(segment)
                    || !(children(node).get(segment) instanceof final JsonObject child)) {
                return null;
            }
            node = child;
        }
        return "MAP".equals(kindOf(node)) ? null : node;
    }

    private @Nullable JsonElement envValue(final SettingStore.EnvOverride override, final JsonObject node) {
        final String value = override.value();
        if (value == null || flag(node, "secret")) {
            return null;
        }
        try {
            final JsonElement parsed = ENV_JSON.fromJson(value, JsonElement.class);
            if (parsed == null
                    || !SettingValues.convert(override.path(), node, parsed).equals(parsed)) {
                return null;
            }
            if (parsed instanceof final JsonArray list && !children(node).isEmpty()) {
                for (final JsonElement item : list) {
                    if (item instanceof final JsonObject record) {
                        stripSecrets(node, record);
                    }
                }
            }
            return parsed;
        } catch (final JsonParseException | BadRequestResponse | RequestRefused invalid) {
            return null;
        }
    }

    /** Returns the values with each list entry filled from its template and every secret removed. */
    private JsonObject cleanValues() {
        final JsonObject clean = values.deepCopy();
        filled(schema, clean);
        stripSecrets(schema, clean);
        return clean;
    }

    private void stripSecrets(final JsonObject node, final JsonObject target) {
        for (final Map.Entry<String, JsonElement> child : children(node).entrySet()) {
            final String key = child.getKey();
            final JsonObject childNode = child.getValue().getAsJsonObject();
            if (flag(childNode, "secret")) {
                target.remove(key);
                continue;
            }
            final JsonElement held = target.get(key);
            if ("MAP".equals(kindOf(childNode)) && held instanceof final JsonObject nested) {
                stripSecrets(childNode, nested);
            } else if ("LIST".equals(kindOf(childNode))
                    && !children(childNode).isEmpty()
                    && held instanceof final JsonArray list) {
                for (final JsonElement item : list) {
                    if (item instanceof final JsonObject record) {
                        stripSecrets(childNode, record);
                    }
                }
            }
        }
    }

    private void collectChoiceLabels(final JsonObject node, final String prefix, final Map<String, ChoiceLabels> into) {
        for (final Map.Entry<String, JsonElement> child : children(node).entrySet()) {
            final String path = prefix.isEmpty() ? child.getKey() : prefix + "." + child.getKey();
            final JsonObject childNode = child.getValue().getAsJsonObject();
            final Choices choices = choicesOf(childNode);
            if (choices != null && (choices.names() != null || choices.icons() != null)) {
                into.put(path, new ChoiceLabels(choices.names(), choices.icons()));
            }
            if ("MAP".equals(kindOf(childNode))
                    || ("LIST".equals(kindOf(childNode)) && !children(childNode).isEmpty())) {
                collectChoiceLabels(childNode, path, into);
            }
        }
    }

    /** Returns the choices of the node with the plugin name and icon of each value. */
    private @Nullable Choices choicesOf(final JsonObject node) {
        final SchemaNode.@Nullable Choices choices = objectAt(node, "choices", SchemaNode.Choices.class);
        if (choices == null) {
            return null;
        }
        final JsonObject declared = node.getAsJsonObject("choices");
        final String key = text(declared, "names");
        final Map<String, String> named = new LinkedHashMap<>();
        final Map<String, String> icons = new LinkedHashMap<>();
        final JsonArray items = declared.get("icons") instanceof final JsonArray array ? array : new JsonArray();
        for (int index = 0; index < choices.values().size(); index++) {
            final String value = choices.values().get(index);
            final String name = key.isEmpty()
                    ? null
                    : names.name(key + "." + value.toLowerCase(Locale.ROOT).replace('_', '-'));
            if (name != null) {
                named.put(value, name);
            }
            if (index < items.size()) {
                icons.put(value, items.get(index).getAsString());
            }
        }
        return new Choices(
                choices.values(), choices.strict(), key.isEmpty() ? null : named, items.isEmpty() ? null : icons);
    }

    /**
     * Returns the rows a save writes, using {@code null} to remove overrides that return to the default.
     *
     * @throws RequestRefused for an unknown path, a secret or a value of the wrong type
     */
    Map<String, @Nullable String> rowsFor(final JsonObject changes) {
        final Map<String, @Nullable String> rows = new LinkedHashMap<>();
        for (final Map.Entry<String, JsonElement> change : changes.entrySet()) {
            final String path = change.getKey();
            final JsonObject node = nodeAt(path);
            if (node == null || "MAP".equals(kindOf(node))) {
                throw new RequestRefused(400, ANSWER.noSetting(group.name(), path));
            }
            if (node.has("secret") && node.get("secret").getAsBoolean()) {
                throw new RequestRefused(400, ANSWER.secretSetting(path));
            }
            final JsonElement fallback = at(defaults, path);
            final JsonElement sent = change.getValue();
            if (environment.contains(path)) {
                final @Nullable EnvOverride override = envOverridesMap().get(path);
                throw SettingsRefusal.pinned(path, override == null ? null : override.variable());
            }
            if (sent instanceof final JsonObject operation && operation.size() == 1 && operation.has("reset")) {
                if (fallback == null || !fallback.equals(operation.get("reset"))) {
                    throw new RequestRefused(409, ANSWER.settingsChanged(group.service(), group.name()));
                }
                rows.put(path, null);
                continue;
            }
            final JsonElement value = SettingValues.convert(path, node, sent);
            rows.put(path, value.equals(fallback) ? null : value.toString());
        }
        return rows;
    }

    /**
     * Refuses any path in {@code paths} that is currently pinned by an environment override.
     *
     * @throws SettingsRefusal for the first pinned path
     */
    void requireUnpinned(final Iterable<String> paths) {
        final Map<String, EnvOverride> overrides = envOverridesMap();
        for (final String path : paths) {
            if (environment.contains(path)) {
                final @Nullable EnvOverride override = overrides.get(path);
                throw SettingsRefusal.pinned(path, override == null ? null : override.variable());
            }
        }
    }

    /**
     * Refuses {@code rows} when the group they leave breaks a rule its spec declares, as the server would.
     * Declared rules skip environment-held paths, then published environment values are merged into the returned tree.
     *
     * @return the merged effective candidate tree with defaults and published environment values applied
     * @throws SettingsRefusal for the first breach
     */
    JsonObject requireRules(final Map<String, @Nullable String> rows) {
        final JsonObject merged = values.deepCopy();
        rows.forEach((path, row) -> {
            final JsonElement fallback = at(defaults, path);
            put(
                    merged,
                    path,
                    row != null
                            ? JsonParser.parseString(row)
                            : fallback == null ? JsonNull.INSTANCE : fallback.deepCopy());
        });
        filled(schema, merged);
        final List<SettingRules.Breach> breaches = SettingRules.breaches(schema, merged, environment);
        if (!breaches.isEmpty()) {
            final SettingRules.Breach first = breaches.getFirst();
            throw SettingsRefusal.declared(group.service(), SettingRules.shown(schema, first), first);
        }
        // Apply published environment values so downstream pure group checks see the effective candidate.
        for (final Map.Entry<String, EnvOverride> entry : envOverridesMap().entrySet()) {
            final JsonElement override = entry.getValue().value();
            if (override != null) {
                put(merged, entry.getKey(), override.deepCopy());
            }
        }
        return merged;
    }

    /** Aligns stored records with their schema: fills missing fields from defaults and drops removed fields. */
    private static void filled(final JsonObject node, final JsonObject values) {
        final JsonObject declared = children(node);
        if (!declared.isEmpty()) {
            values.keySet().removeIf(key -> !declared.has(key));
        }
        for (final Map.Entry<String, JsonElement> child : declared.entrySet()) {
            if (!(child.getValue() instanceof final JsonObject field)) {
                continue;
            }
            final JsonElement value = values.get(child.getKey());
            if (value instanceof final JsonObject nested) {
                filled(field, nested);
            } else if (value instanceof final JsonArray list) {
                final JsonObject template =
                        field.get("defaults") instanceof final JsonObject defaulted ? defaulted : new JsonObject();
                for (final JsonElement entry : list) {
                    if (entry instanceof final JsonObject stored) {
                        template.entrySet().forEach(held -> {
                            if (!stored.has(held.getKey())) {
                                stored.add(held.getKey(), held.getValue().deepCopy());
                            }
                        });
                        filled(field, stored);
                    }
                }
            }
        }
    }

    private @Nullable JsonObject nodeAt(final String path) {
        JsonObject node = schema;
        for (final String segment : path.split("\\.", -1)) {
            final JsonElement child = children(node).get(segment);
            if (child == null || !child.isJsonObject()) {
                return null;
            }
            node = child.getAsJsonObject();
        }
        return node;
    }

    private static JsonObject children(final JsonObject node) {
        final JsonElement children = node.get("children");
        if (children == null || !children.isJsonObject()) {
            return new JsonObject();
        }
        final JsonObject stored = children.getAsJsonObject();
        final List<String> order = new ArrayList<>();
        if (node.get("order") instanceof final JsonArray named) {
            named.forEach(key -> order.add(key.getAsString()));
        }
        final JsonObject ordered = new JsonObject();
        stored.keySet().stream()
                .sorted(Comparator.comparingInt(key -> order.contains(key) ? order.indexOf(key) : order.size()))
                .forEach(key -> ordered.add(key, stored.get(key)));
        return ordered;
    }

    private static String kindOf(final JsonObject node) {
        return text(node, "kind");
    }

    private static boolean flag(final JsonObject node, final String field) {
        final JsonElement value = node.get(field);
        return value != null && value.isJsonPrimitive() && value.getAsBoolean();
    }

    private static <T> @Nullable T objectAt(final JsonObject node, final String field, final Class<T> type) {
        final JsonElement value = node.get(field);
        return value != null && value.isJsonObject() ? Json.gson().fromJson(value, type) : null;
    }

    private static String label(final JsonObject node, final String fallback) {
        final String label = text(node, "label");
        return label.isEmpty() ? fallback : label;
    }

    private static String text(final JsonObject node, final String field) {
        final JsonElement value = node.get(field);
        return value == null || value.isJsonNull() ? "" : value.getAsString();
    }

    /** Returns the value at a dotted path, or {@code null} when a segment is absent. */
    static @Nullable JsonElement at(final JsonObject tree, final String path) {
        JsonElement node = tree;
        for (final String segment : path.split("\\.", -1)) {
            if (!(node instanceof final JsonObject object) || !object.has(segment)) {
                return null;
            }
            node = object.get(segment);
        }
        return node;
    }

    private static void put(final JsonObject tree, final String path, final JsonElement value) {
        final String[] segments = path.split("\\.", -1);
        JsonObject object = tree;
        for (int i = 0; i < segments.length - 1; i++) {
            if (!(object.get(segments[i]) instanceof final JsonObject nested)) {
                final JsonObject made = new JsonObject();
                object.add(segments[i], made);
                object = made;
            } else {
                object = nested;
            }
        }
        object.add(segments[segments.length - 1], value);
    }

    public enum Shape {
        SCALAR,
        LIST,
        MAP,
        SECTIONS
    }

    /**
     * One environment override: the exact variable name and its active non-secret runtime value.
     *
     * @param variable environment variable name, empty if unknown
     * @param value active runtime value, null for secrets or when unavailable
     */
    public record EnvOverride(String variable, @Nullable JsonElement value) {}

    /**
     * Summarizes one setting group for the group list, index and search.
     *
     * @param overrides each value an admin changed by its dotted path, never a secret
     * @param environment dotted paths pinned by a service's environment variables
     * @param environmentOverrides variable names and non-secret runtime values by dotted path
     */
    public record Location(
            String service,
            String name,
            String path,
            String label,
            boolean live,
            @Nullable String problem,
            boolean readable,
            boolean writable,
            Map<String, JsonElement> overrides,
            List<String> environment,
            Map<String, EnvOverride> environmentOverrides) {}

    /** @param revision the fingerprint of the stored rows */
    public record Document(
            String service,
            String name,
            String path,
            String label,
            boolean live,
            @Nullable String problem,
            boolean readable,
            boolean writable,
            String revision,
            JsonObject values,
            List<String> overriddenPaths,
            List<String> environment,
            Map<String, EnvOverride> environmentOverrides,
            @Nullable Map<String, ChoiceLabels> choiceLabels) {}

    /** Localized choice names and icons resolved from plugin message bundles for one schema path. */
    public record ChoiceLabels(
            @Nullable Map<String, String> names, @Nullable Map<String, String> icons) {}

    /**
     * Holds one key of a group. A secret has {@code filled} but never its value.
     * A stored section's field is {@code filled} when the section holds it, and one it lacks carries its default.
     * {@code position} names the shape of a place in a world, which Steward draws as one field.
     */
    public record Entry(
            String path,
            String key,
            String label,
            String explanation,
            boolean noExplanationNeeded,
            Shape kind,
            SettingType type,
            boolean editable,
            boolean secret,
            boolean environmentOverridden,
            boolean filled,
            @Nullable String value,
            @Nullable List<String> items,
            @Nullable List<Entry> template,
            @Nullable List<List<Entry>> sections,
            @Nullable Choices choices,
            @Nullable Reference refers,
            @Nullable Condition appliesWhen,
            @Nullable List<DeclaredRule> rules,
            Position.@Nullable Shape position) {}

    /** Holds the values a setting offers. {@code names} is null when the schema names no texts. */
    public record Choices(
            List<String> values,
            boolean strict,
            @Nullable Map<String, String> names,
            @Nullable Map<String, String> icons) {}

    public record Condition(String key, List<String> values) {}

    @FunctionalInterface
    public interface Names {

        @Nullable
        String name(String key);
    }

    public record Reference(
            Refers.To to,
            @Nullable String dependsOn,
            boolean optional,
            @Nullable List<String> except) {}
}
