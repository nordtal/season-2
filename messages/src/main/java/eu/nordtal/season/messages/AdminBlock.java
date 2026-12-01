package eu.nordtal.season.messages;

import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.messages.context.Contexts;
import eu.nordtal.season.messages.text.Declaration;
import eu.nordtal.season.messages.value.Kind;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * A plain-text building block authored by an admin under the {@code snippets.} namespace.
 * Every surface resolves it like a packaged building block through {@code {@snippets.<name>}}.
 *
 * @param key        the dotted key starting with {@code snippets.}, such as {@code snippets.try-again}
 * @param name       the human-readable label shown in Steward
 * @param parameters optional placeholders declared by the block, in display order
 * @param texts      plain-text template per language tag, always including {@code en}
 */
public record AdminBlock(String key, String name, List<Parameter> parameters, Map<String, String> texts) {

    /** Namespace prefix for admin-defined building blocks. */
    public static final String NAMESPACE = "snippets";

    /** Valid key shape: {@code snippets.<segment>} with lowercase kebab-case segments. */
    public static final Pattern KEY =
            Pattern.compile("^snippets\\.[a-z][a-z0-9]*(?:-[a-z0-9]+)*(?:\\.[a-z][a-z0-9]*(?:-[a-z0-9]+)*)*$");

    /** Valid parameter name shape: lowercase letters, digits and hyphens starting with a letter. */
    public static final Pattern PARAMETER_NAME = Pattern.compile("^[a-z][a-z0-9]*$");

    /** One optional placeholder declared by an admin building block. */
    public record Parameter(String name, String kind, String example) {

        public Parameter {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(example, "example");
        }
    }

    public AdminBlock {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(name, "name");
        parameters = List.copyOf(Objects.requireNonNull(parameters, "parameters"));
        texts = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(texts, "texts")));
    }

    /** Returns the plain text in {@code language}, falling back to English, or {@code null} if neither exists. */
    public @Nullable String text(final String language) {
        final @Nullable String direct = texts.get(language);
        return direct != null ? direct : texts.get(Locales.DEFAULT_TAG);
    }

    /** Returns the validator declaration for this block's own texts and for callers binding its parameters. */
    public Declaration declaration() {
        final Map<String, Declaration.Placeholder> placeholders = new LinkedHashMap<>();
        final Set<String> roles = new LinkedHashSet<>();
        for (final Parameter parameter : parameters) {
            roles.add(parameter.name());
            placeholders.put(
                    parameter.name(), new Declaration.Placeholder(parameter.kind(), parameter.example(), false));
        }
        Contexts.GLOBALS.forEach((role, type) -> {
            if (!roles.contains(role)) {
                Contexts.attributes(type)
                        .forEach(attribute -> placeholders.putIfAbsent(
                                role + "." + attribute.name(),
                                new Declaration.Placeholder(attribute.kind().token(), attribute.example(), false)));
            }
        });
        return Declaration.of(placeholders, roles, Set.of(), false, 0, false);
    }

    /** Returns whether {@code key} is a valid admin building-block key. */
    public static boolean validKey(final String key) {
        return key.length() <= 64 && KEY.matcher(key).matches();
    }

    /** Returns whether {@code kind} is a supported value kind token for an admin block parameter. */
    public static boolean validKind(final String kind) {
        return Kind.byToken(kind).isPresent();
    }
}
