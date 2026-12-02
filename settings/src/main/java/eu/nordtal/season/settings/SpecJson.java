package eu.nordtal.season.settings;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import eu.nordtal.season.database.setting.SettingRule;
import eu.nordtal.season.settings.rule.DeclaredRule;
import eu.nordtal.season.settings.rule.SettingRules;
import eu.nordtal.season.spec.SpecPaths;
import eu.nordtal.season.spec.SpecProperty;
import eu.nordtal.season.spec.Specs;
import eu.nordtal.season.spec.schema.SchemaNode;
import eu.nordtal.season.spec.schema.SchemaWriter;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Converts a spec's values to a JSON tree keyed like its YAML. */
final class SpecJson {

    static final Gson GSON = Specs.gsonBuilder().disableHtmlEscaping().create();

    private SpecJson() {}

    static JsonObject defaults(final Class<?> spec) {
        return tree(Specs.createDefault(spec), spec);
    }

    static JsonObject tree(final Object values, final Class<?> spec) {
        return GSON.toJsonTree(values, spec).getAsJsonObject();
    }

    /** Returns the tree as a spec instance. A key the spec does not declare is skipped. */
    static <T> T read(final JsonObject tree, final Class<T> spec) {
        return GSON.fromJson(tree, spec);
    }

    static List<String> leaves(final Class<?> spec) {
        final List<String> paths = new ArrayList<>();
        for (final SpecPaths.Leaf leaf : SpecPaths.leaves(spec)) {
            paths.add(leaf.path());
        }
        return paths;
    }

    /** Returns the paths of the spec's leaves marked secret, which are never stored. */
    static Set<String> secrets(final Class<?> spec) {
        final Set<String> secret = new LinkedHashSet<>();
        collectSecrets(SchemaWriter.build(spec), "", secret);
        return secret;
    }

    private static void collectSecrets(final SchemaNode node, final String path, final Set<String> into) {
        if (node.secret()) {
            into.add(path);
        }
        if (node.kind() == eu.nordtal.season.spec.schema.SettingKind.MAP) {
            for (final Map.Entry<String, SchemaNode> child : node.children().entrySet()) {
                collectSecrets(child.getValue(), path.isEmpty() ? child.getKey() : path + "." + child.getKey(), into);
            }
        }
    }

    /** Returns the spec's schema tree as JSON text.
     * Every node with children lists their keys in {@code order}, because the database keeps no key order.
     */
    static String schema(final Class<?> spec) {
        return GSON.toJson(schemaTree(spec));
    }

    /** Returns the spec's schema tree, as {@link #schema} writes it. */
    static JsonObject schemaTree(final Class<?> spec) {
        final JsonObject tree = GSON.toJsonTree(SchemaWriter.build(spec)).getAsJsonObject();
        addReferences(spec, tree);
        addOrder(tree);
        return tree;
    }

    /** Refuses {@code values} where they break a rule the spec declares. */
    static <T> void checkRules(final Class<T> spec, final T values) {
        SettingRules.check(schemaTree(spec), tree(values, spec));
    }

    private static void addOrder(final JsonObject node) {
        if (!(node.get("children") instanceof final JsonObject children) || children.isEmpty()) {
            return;
        }
        final JsonArray order = new JsonArray();
        for (final Map.Entry<String, JsonElement> child : children.entrySet()) {
            order.add(child.getKey());
            addOrder(child.getValue().getAsJsonObject());
        }
        node.add("order", order);
    }

    /** Puts each {@link Refers}, {@link AppliesWhen}, {@link ChoiceNames} and rule on its node, at every depth.
     * A list of specs also gets the {@code defaults} a new entry starts from.
     */
    private static void addReferences(final Class<?> spec, final JsonObject node) {
        if (!(node.get("children") instanceof final JsonObject children)) {
            return;
        }
        for (final SpecProperty property : Specs.from(spec).properties().values()) {
            if (property.isHandledByProxy() || !(children.get(property.key()) instanceof final JsonObject child)) {
                continue;
            }
            final Method getter = property.getter();
            final Refers refers = getter.getAnnotation(Refers.class);
            if (refers != null) {
                child.add("refers", referenceOf(refers));
            }
            final AppliesWhen applies = getter.getAnnotation(AppliesWhen.class);
            if (applies != null) {
                final JsonObject condition = new JsonObject();
                condition.addProperty("key", applies.key());
                condition.add("values", array(applies.values()));
                child.add("appliesWhen", condition);
            }
            final List<DeclaredRule> rules = DeclaredRule.of(getter);
            if (!rules.isEmpty()) {
                child.add("rules", DeclaredRule.json(rules));
            }
            final ChoiceNames names = getter.getAnnotation(ChoiceNames.class);
            if (names != null) {
                addNames(property.key(), names, child);
            }
            final Class<?> nested = nestedSpec(getter);
            final Position position = getter.getAnnotation(Position.class);
            if (position != null) {
                child.addProperty("position", positionOf(property.key(), position, nested, child));
            }
            if (nested != null) {
                if (!Specs.isConfigSpec(getter.getReturnType())) {
                    child.add("defaults", defaults(nested));
                }
                addReferences(nested, child);
            }
            if (position != null) {
                addBounds(child);
            }
        }
    }

    /** Bounds each coordinate of a position, unless the field declares a bound of its own. */
    private static void addBounds(final JsonObject position) {
        final JsonObject fields = position.getAsJsonObject("children");
        for (final Map.Entry<String, JsonElement> field : fields.entrySet()) {
            final long @Nullable [] bounds = boundsOf(field.getKey());
            final JsonObject node = field.getValue().getAsJsonObject();
            if (bounds == null || (node.has("rules") && declaresBound(node.getAsJsonArray("rules")))) {
                continue;
            }
            final List<DeclaredRule> rules = List.of(
                    new DeclaredRule(SettingRule.AT_LEAST, (double) bounds[0], null),
                    new DeclaredRule(SettingRule.AT_MOST, (double) bounds[1], null));
            final JsonArray held = node.has("rules") ? node.getAsJsonArray("rules") : new JsonArray();
            held.addAll(DeclaredRule.json(rules));
            node.add("rules", held);
        }
    }

    private static long @Nullable [] boundsOf(final String key) {
        return switch (key) {
            case "x", "z", "min-x", "min-z", "max-x", "max-z" -> new long[] {-Position.FARTHEST, Position.FARTHEST};
            case "y", "min-y", "max-y" -> new long[] {Position.LOWEST, Position.HIGHEST};
            case "yaw" -> new long[] {-Position.TURN, Position.TURN};
            case "pitch" -> new long[] {-Position.TILT, Position.TILT};
            default -> null;
        };
    }

    private static boolean declaresBound(final JsonArray rules) {
        for (final JsonElement rule : rules) {
            final String name = rule.getAsJsonObject().get("rule").getAsString();
            if (name.equals(SettingRule.AT_LEAST.name()) || name.equals(SettingRule.AT_MOST.name())) {
                return true;
            }
        }
        return false;
    }

    /** Returns the shape's name, or refuses a position that is no spec or lacks a key of its shape. */
    private static String positionOf(
            final String key, final Position position, final @Nullable Class<?> nested, final JsonObject node) {
        if (nested == null || !(node.get("children") instanceof final JsonObject fields)) {
            throw new IllegalStateException(key + " is a position but holds no spec");
        }
        for (final String wanted : position.value().keys()) {
            if (!fields.has(wanted)) {
                throw new IllegalStateException(key + " is a " + position.value() + " position but has no " + wanted);
            }
        }
        return position.value().name();
    }

    private static JsonObject referenceOf(final Refers refers) {
        final JsonObject declared = new JsonObject();
        declared.addProperty("to", refers.value().name());
        if (!refers.dependsOn().isEmpty()) {
            declared.addProperty("dependsOn", refers.dependsOn());
        }
        declared.addProperty("optional", refers.optional());
        if (refers.except().length > 0) {
            declared.add("except", array(refers.except()));
        }
        return declared;
    }

    /** Puts the key of the names and the icons on the node's choices.
     * A count of icons that matches no value is refused.
     */
    private static void addNames(final String key, final ChoiceNames names, final JsonObject node) {
        if (!(node.get("choices") instanceof final JsonObject choices)
                || !(choices.get("values") instanceof final JsonArray values)) {
            throw new IllegalStateException(key + " names its choices but offers none");
        }
        if (names.icons().length > 0 && names.icons().length != values.size()) {
            throw new IllegalStateException(key + " has " + values.size() + " choices but " + names.icons().length
                    + " icons; it needs one for each or none");
        }
        choices.addProperty("names", names.value());
        if (names.icons().length > 0) {
            choices.add("icons", array(names.icons()));
        }
    }

    private static JsonArray array(final String[] values) {
        final JsonArray array = new JsonArray();
        for (final String value : values) {
            array.add(value);
        }
        return array;
    }

    /** Returns the spec a getter holds, alone or as the entries of a list, or {@code null} for a plain value. */
    private static @Nullable Class<?> nestedSpec(final Method getter) {
        if (Specs.isConfigSpec(getter.getReturnType())) {
            return getter.getReturnType();
        }
        if (getter.getGenericReturnType() instanceof final ParameterizedType list
                && Collection.class.isAssignableFrom(getter.getReturnType())
                && list.getActualTypeArguments()[0] instanceof final Class<?> element
                && Specs.isConfigSpec(element)) {
            return element;
        }
        return null;
    }

    static void put(final JsonObject tree, final String path, final JsonElement value) {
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
}
