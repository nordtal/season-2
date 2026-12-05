package eu.nordtal.season.spec.schema;

import eu.nordtal.season.spec.SpecProperty;
import eu.nordtal.season.spec.Specs;
import eu.nordtal.season.spec.annotation.AllowedValues;
import eu.nordtal.season.spec.annotation.Explain;
import eu.nordtal.season.spec.annotation.Help;
import eu.nordtal.season.spec.annotation.Name;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;
import eu.nordtal.season.spec.annotation.Secret;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * Builds the schema of a {@code @ConfigSpec} interface.
 *
 * The nesting of the tree gives the group of a setting. The header of the spec is the {@code explanation} of the root.
 */
public final class SchemaWriter {

    private SchemaWriter() {}

    /**
     * Builds the schema tree of a {@code @ConfigSpec} interface. It touches no file.
     *
     * @param specType the spec interface
     * @return the root node, always of kind {@link SettingKind#MAP}
     */
    public static SchemaNode build(final Class<?> specType) {
        return new SchemaNode(
                SettingKind.MAP, "", headerOf(specType), "", false, false, null, null, childrenOf(specType));
    }

    /**
     * Returns the {@code @ConfigSpec(header)} of the spec as one text.
     *
     * @param specType the spec interface
     * @return the header lines joined with {@code '\n'}, unchanged and with blank lines, or {@code ""} for no header
     */
    private static String headerOf(final Class<?> specType) {
        return String.join("\n", Specs.from(specType).headers());
    }

    private static Map<String, SchemaNode> childrenOf(final Class<?> specType) {
        final Map<String, SchemaNode> children = new LinkedHashMap<>();
        for (final SpecProperty property : Specs.from(specType).properties().values()) {
            // @Reload, @Save and @AsMap are accessors of the proxy and no YAML keys.
            if (property.isHandledByProxy()) {
                continue;
            }
            children.put(property.key(), nodeFor(property));
        }
        return children;
    }

    /**
     * Reads the explanation tier from the getter: exactly one of {@code @Explain}, {@code @Help} and
     * {@code @NoExplanationNeeded}, where an absent one leaves its text empty.
     *
     * @param property the property with one of the three annotations
     * @return the explanation and help texts and whether their absence is deliberate
     */
    private static ExplanationInfo explanationOf(final SpecProperty property) {
        final Method getter = property.getter();
        final Explain explain = getter.getAnnotation(Explain.class);
        final Help help = getter.getAnnotation(Help.class);
        final NoExplanationNeeded noExplanationNeeded = getter.getAnnotation(NoExplanationNeeded.class);
        final long tiers = Stream.of(explain, help, noExplanationNeeded)
                .filter(Objects::nonNull)
                .count();
        if (tiers > 1) {
            throw new IllegalArgumentException("Property '" + property.key() + "' carries more than one of @Explain,"
                    + " @Help and @NoExplanationNeeded. Decide which one this setting means.");
        }
        if ((explain != null && explain.value().isBlank())
                || (help != null && help.value().isBlank())) {
            throw new IllegalArgumentException("Property '" + property.key() + "' carries an empty explanation.");
        }
        return new ExplanationInfo(
                explain != null ? explain.value() : "", help != null ? help.value() : "", noExplanationNeeded != null);
    }

    /** The result of {@link #explanationOf}. */
    private record ExplanationInfo(String explanation, String help, boolean skipExplanation) {}

    private static SchemaNode nodeFor(final SpecProperty property) {
        final Method getter = property.getter();
        final ExplanationInfo explanationInfo = explanationOf(property);
        final String explanation = explanationInfo.explanation();
        final String help = explanationInfo.help();
        final boolean skipExplanation = explanationInfo.skipExplanation();
        final boolean secret = getter.isAnnotationPresent(Secret.class);
        final String label = labelOf(property);
        final Class<?> type = property.type();

        if (Specs.isConfigSpec(type)) {
            return new SchemaNode(
                    SettingKind.MAP, label, explanation, help, skipExplanation, secret, null, null, childrenOf(type));
        }
        if (isCollection(type)) {
            final Class<?> elementType = collectionElementType(getter);
            if (Specs.isConfigSpec(elementType)) {
                return new SchemaNode(
                        SettingKind.LIST,
                        label,
                        explanation,
                        help,
                        skipExplanation,
                        secret,
                        null,
                        null,
                        childrenOf(elementType));
            }
            return new SchemaNode(
                    SettingKind.LIST,
                    label,
                    explanation,
                    help,
                    skipExplanation,
                    secret,
                    scalarTypeOf(elementType),
                    choicesOf(getter, elementType),
                    Map.of());
        }
        return new SchemaNode(
                SettingKind.SCALAR,
                label,
                explanation,
                help,
                skipExplanation,
                secret,
                scalarTypeOf(type),
                choicesOf(getter, type),
                Map.of());
    }

    /**
     * Returns the name of a setting: the {@code @Name} of the getter, else of the nested interface, else the key.
     * A list of sections does not take the name of the interface, because that name belongs to one entry.
     */
    static String labelOf(final SpecProperty property) {
        final Name own = property.getter().getAnnotation(Name.class);
        if (own != null) {
            return own.value();
        }
        final Class<?> type = property.type();
        if (Specs.isConfigSpec(type)) {
            final Name section = type.getAnnotation(Name.class);
            if (section != null) {
                return section.value();
            }
        }
        return SettingLabels.of(property.key());
    }

    private static boolean isCollection(final Class<?> type) {
        return Collection.class.isAssignableFrom(type) || type.isArray();
    }

    /** Returns the element type of a list property, or {@code String} when the entries share no type. */
    private static Class<?> collectionElementType(final Method getter) {
        if (getter.getReturnType().isArray()) {
            return getter.getReturnType().getComponentType();
        }
        final Type generic = getter.getGenericReturnType();
        if (generic instanceof ParameterizedType parameterized) {
            final Type[] arguments = parameterized.getActualTypeArguments();
            if (arguments.length == 1 && arguments[0] instanceof Class<?> element) {
                return element;
            }
        }
        return String.class;
    }

    private static SettingType scalarTypeOf(final Class<?> type) {
        if (type == boolean.class || type == Boolean.class) {
            return SettingType.BOOLEAN;
        }
        if (type == byte.class
                || type == Byte.class
                || type == short.class
                || type == Short.class
                || type == int.class
                || type == Integer.class
                || type == long.class
                || type == Long.class) {
            return SettingType.INTEGER;
        }
        if (type == float.class || type == Float.class || type == double.class || type == Double.class) {
            return SettingType.DECIMAL;
        }
        // String, char, an enum and everything else.
        return SettingType.STRING;
    }

    private static SchemaNode.@Nullable Choices choicesOf(final Method getter, final Class<?> type) {
        final AllowedValues allowedValues = getter.getAnnotation(AllowedValues.class);
        if (type.isEnum()) {
            final List<String> values = allowedValues != null
                    ? List.of(allowedValues.value())
                    : Arrays.stream(type.getEnumConstants())
                            .map(constant -> ((Enum<?>) constant).name())
                            .toList();
            // An enum never accepts a free-text value, whatever @AllowedValues says.
            return new SchemaNode.Choices(values, true);
        }
        if (allowedValues != null) {
            return new SchemaNode.Choices(List.of(allowedValues.value()), allowedValues.strict());
        }
        return null;
    }
}
