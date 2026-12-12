package eu.nordtal.season.messages.document;

import eu.nordtal.season.messages.context.Contexts;
import eu.nordtal.season.messages.text.Declaration;
import eu.nordtal.season.messages.value.Kind;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * What a document's file must fit, as the build writes it into {@code declarations.json}.
 *
 * @param title what an admin reads as its name
 * @param englishOnly whether its texts are English alone, so Steward offers no other language
 * @param rows a menu's chest rows, 0 for every other shape
 */
public record DocumentDeclaration(
        String namespace,
        String name,
        String title,
        boolean englishOnly,
        String area,
        DocumentSpec.Shape shape,
        int rows,
        Map<String, Value> values,
        List<Slot> slots) {

    /** Names a button's label where a text names it as {@code <slot>.label}. */
    static final String LABEL = "label";

    public DocumentDeclaration {
        values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
        slots = List.copyOf(slots);
    }

    public String id() {
        return namespace + "/" + name;
    }

    public Optional<Slot> slot(final String id) {
        return slots.stream().filter(slot -> slot.id().equals(id)).findFirst();
    }

    /** Returns this declaration with every value's example read as its kind, as Steward's editor shows it. */
    public DocumentDeclaration withExampleValues() {
        return new DocumentDeclaration(
                namespace,
                name,
                title,
                englishOnly,
                area,
                shape,
                rows,
                Value.withExampleValues(values),
                slots.stream()
                        .map(slot -> new Slot(
                                slot.id(),
                                slot.type(),
                                slot.required(),
                                Value.withExampleValues(slot.values()),
                                slot.at(),
                                slot.link()))
                        .toList());
    }

    /** Returns each button slot's label placeholder ({@code <slot>.label}). */
    public Map<String, Value> slotLabels() {
        final Map<String, Value> labels = new LinkedHashMap<>();
        slots.stream()
                .filter(slot -> slot.type() == Slot.Type.BUTTON)
                .forEach(slot -> labels.put(slot.id() + "." + LABEL, new Value(Kind.TEXT.token(), "Button", null)));
        return labels;
    }

    /** Returns every global context placeholder, in {@link Contexts#GLOBAL_ROLES} order. */
    public static Map<String, Value> globals() {
        final Map<String, Value> globals = new LinkedHashMap<>();
        for (final String role : Contexts.GLOBAL_ROLES) {
            final Class<?> type = Objects.requireNonNull(Contexts.GLOBALS.get(role), role);
            final String contextType = Contexts.type(type);
            Contexts.globalAttributes(role)
                    .forEach(attribute -> globals.put(
                            role + "." + attribute.name(),
                            new Value(
                                    attribute.kind().token(),
                                    attribute.example(),
                                    contextType,
                                    attribute.choices(),
                                    null,
                                    null)));
        }
        return globals;
    }

    /** Returns every value a text may name: the declared ones, each button's label and the global roles. */
    public Map<String, Value> named() {
        final Map<String, Value> named = new LinkedHashMap<>(values);
        named.putAll(slotLabels());
        final Set<String> localRoles = new HashSet<>();
        named.keySet().forEach(name -> {
            final int dot = name.indexOf('.');
            localRoles.add(dot < 0 ? name : name.substring(0, dot));
        });
        globals().forEach((key, value) -> {
            final String role = key.substring(0, key.indexOf('.'));
            if (!localRoles.contains(role)) {
                named.putIfAbsent(key, value);
            }
        });
        return named;
    }

    /** Returns what a text in a place with {@code limit} characters may use, with an item's own values. */
    public Declaration text(final Map<String, Value> item, final int limit, final boolean oneLine) {
        return text(item, limit, oneLine, false);
    }

    /** @param markup whether the text is MiniMessage, as a game menu's title and items are */
    public Declaration text(
            final Map<String, Value> item, final int limit, final boolean oneLine, final boolean markup) {
        final Map<String, Value> all = new LinkedHashMap<>(named());
        all.putAll(item);
        final Map<String, Declaration.Placeholder> placeholders = new LinkedHashMap<>();
        all.forEach((name, value) -> placeholders.put(
                name, new Declaration.Placeholder(value.kind(), value.example(), value.takes() != null)));
        return Declaration.of(placeholders, Set.of(), Set.of(), markup, limit, oneLine);
    }

    public Map<String, Kind> kinds(final Map<String, Value> item) {
        return text(item, 0, false).values();
    }

    public Slot requireSlot(final String id) {
        return slot(id).orElseThrow(() -> new IllegalArgumentException(id() + " declares no slot " + id));
    }
}
