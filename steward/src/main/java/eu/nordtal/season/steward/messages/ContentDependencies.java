package eu.nordtal.season.steward.messages;

import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.database.announce.AnnouncementBook;
import eu.nordtal.season.database.npc.Dialogue;
import eu.nordtal.season.database.npc.Npc;
import eu.nordtal.season.internalapi.agent.MessageEntry;
import eu.nordtal.season.messages.AdminBlock;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.messages.Viewer;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.messages.document.DocumentCheck;
import eu.nordtal.season.messages.document.DocumentDeclaration;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.messages.document.Item;
import eu.nordtal.season.messages.document.Part;
import eu.nordtal.season.messages.document.Text;
import eu.nordtal.season.messages.spec.TextFormat;
import eu.nordtal.season.messages.text.Declaration;
import eu.nordtal.season.messages.text.Filling;
import eu.nordtal.season.messages.text.MessageCheck;
import eu.nordtal.season.messages.text.MessageSyntaxException;
import eu.nordtal.season.messages.text.MessageText;
import eu.nordtal.season.messages.text.PlainText;
import eu.nordtal.season.steward.npc.NpcTextMeasure;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** Evaluates the references and rendered impact of building blocks across editorial content. */
public final class ContentDependencies {

    private static final DocumentDeclaration ANNOUNCEMENT = new DocumentDeclaration(
            "discord",
            "announcement",
            "New announcement",
            false,
            "Announcements",
            DocumentSpec.Shape.MESSAGE,
            0,
            Map.of(),
            List.of());

    /** The resource that owns a reference. */
    public enum Consumer {
        TEXT,
        DOCUMENT,
        BLOCK,
        ANNOUNCEMENT,
        TEMPLATE,
        NPC
    }

    /** One affected field, its rendered values and additional validation errors. */
    public record Impact(
            Consumer consumer,
            String id,
            String label,
            String path,
            String language,
            String before,
            String after,
            List<String> issues,
            boolean frozen) {}

    /** Impact on every affected field and any errors in the proposed blocks. */
    public record Evaluation(List<Impact> impacts, List<String> issues) {}

    private record Owner(Consumer kind, String id, String label, boolean frozen) {}

    private record Layout(Owner owner, DocumentDeclaration declaration, Document document) {}

    private record Field(
            Owner owner,
            String path,
            String language,
            String source,
            Set<String> references,
            @Nullable Declaration declaration,
            TextFormat format,
            @Nullable Layout layout,
            List<Integer> part,
            NpcTextMeasure.@Nullable Kind npcKind,
            int answers) {}

    private final DocumentsApi documents;
    private final Supplier<List<AnnouncementBook.Announcement>> announcements;
    private final Supplier<List<AnnouncementBook.Template>> templates;
    private final Supplier<List<Npc>> npcs;

    ContentDependencies(
            final DocumentsApi documents,
            final Supplier<List<AnnouncementBook.Announcement>> announcements,
            final Supplier<List<AnnouncementBook.Template>> templates,
            final Supplier<List<Npc>> npcs) {
        this.documents = documents;
        this.announcements = announcements;
        this.templates = templates;
        this.npcs = npcs;
    }

    Map<String, TranslationBlocksApi.Usage> usage(
            final List<MessageEntry> entries, final DocumentsApi.Renderer renderer) {
        final List<Field> fields = fields(entries, renderer);
        final Map<String, TranslationBlocksApi.Usage> result = new java.util.TreeMap<>();
        final Set<String> keys = new java.util.TreeSet<>(Messages.blocks().keySet());
        keys.addAll(renderer.messages().blockCatalog().keys());
        entries.stream()
                .filter(entry -> Messages.BLOCKS.contains(entry.bundle()))
                .map(MessageEntry::key)
                .forEach(keys::add);
        for (final String key : keys) {
            final Map<Owner, Field> firstFields = new java.util.LinkedHashMap<>();
            fields.stream()
                    .filter(field -> (field.owner().kind() != Consumer.BLOCK
                                    || !field.owner().id().equals(key))
                            && field.references().stream()
                                    .anyMatch(ref ->
                                            reaches(ref, key, renderer, field.language(), new LinkedHashSet<>())))
                    .forEach(field -> firstFields.putIfAbsent(field.owner(), field));
            final Set<Owner> owners = firstFields.keySet();
            result.put(
                    key,
                    new TranslationBlocksApi.Usage(
                            ids(owners, Consumer.TEXT),
                            ids(owners, Consumer.DOCUMENT),
                            ids(owners, Consumer.BLOCK),
                            ids(owners, Consumer.ANNOUNCEMENT).stream()
                                    .map(Long::valueOf)
                                    .toList(),
                            ids(owners, Consumer.TEMPLATE).stream()
                                    .map(Long::valueOf)
                                    .toList(),
                            owners.stream()
                                    .filter(owner -> owner.kind() == Consumer.NPC)
                                    .map(owner -> new TranslationBlocksApi.NpcUse(
                                            java.util.UUID.fromString(owner.id()), owner.label()))
                                    .toList(),
                            firstFields.values().stream()
                                    .map(field -> new TranslationBlocksApi.UsePlace(
                                            field.owner().kind(), field.owner().id(), field.path(), field.language()))
                                    .toList()));
        }
        return result;
    }

    private static List<String> ids(final Set<Owner> owners, final Consumer kind) {
        return owners.stream()
                .filter(owner -> owner.kind() == kind)
                .map(Owner::id)
                .sorted()
                .toList();
    }

    Evaluation evaluate(
            final Set<String> changed,
            final List<MessageEntry> entries,
            final DocumentsApi.Renderer before,
            final DocumentsApi.Renderer after) {
        if (changed.isEmpty()) {
            return new Evaluation(List.of(), List.of());
        }
        final List<String> issues = ownIssues(changed, after);
        final List<Impact> impacts = new ArrayList<>();
        final Map<Layout, List<DocumentCheck.Problem>> layouts = new HashMap<>();
        for (final Field field : fields(entries, before)) {
            if (field.owner().kind() == Consumer.BLOCK
                    && changed.contains(field.owner().id())) {
                continue;
            }
            if (!affected(field, changed, before, after)) {
                continue;
            }
            final String was = shown(field, before);
            final String will = shown(field, after);
            final List<String> errors = problems(field, was, will, before, after, layouts);
            final Owner owner = field.owner();
            impacts.add(new Impact(
                    owner.kind(),
                    owner.id(),
                    owner.label(),
                    field.path(),
                    field.language(),
                    was,
                    will,
                    errors,
                    owner.frozen()));
        }
        return new Evaluation(List.copyOf(impacts), issues);
    }

    private static boolean affected(
            final Field field,
            final Set<String> changed,
            final DocumentsApi.Renderer before,
            final DocumentsApi.Renderer after) {
        return changed.stream()
                .anyMatch(key -> field.references().stream()
                        .anyMatch(ref -> reaches(ref, key, before, field.language(), new LinkedHashSet<>())
                                || reaches(ref, key, after, field.language(), new LinkedHashSet<>())));
    }

    private static boolean reaches(
            final String reference,
            final String target,
            final DocumentsApi.Renderer renderer,
            final String language,
            final Set<String> seen) {
        if (reference.equals(target)) {
            return true;
        }
        if (!seen.add(reference)) {
            return false;
        }
        final Filling.@Nullable Block block = renderer.blocks(language).block(reference);
        return block != null
                && block.text().blocks().stream().anyMatch(ref -> reaches(ref, target, renderer, language, seen));
    }

    private static List<String> ownIssues(final Set<String> changed, final DocumentsApi.Renderer after) {
        final List<String> issues = new ArrayList<>();
        for (final AdminBlock block : after.adminBlocks()) {
            if (!changed.contains(block.key())) {
                continue;
            }
            block.texts().forEach((language, source) -> {
                if (references(source, false).stream()
                        .anyMatch(ref -> reaches(ref, block.key(), after, language, new LinkedHashSet<>()))) {
                    issues.add(block.key() + " includes itself in " + language + ".");
                }
                issues.addAll(errors(source, block.declaration(), after.blocks(language)).stream()
                        .map(problem -> block.key() + " (" + language + "): " + problem)
                        .toList());
            });
        }
        return List.copyOf(issues);
    }

    private static String shown(final Field field, final DocumentsApi.Renderer renderer) {
        final @Nullable Declaration declaration = field.declaration();
        try {
            if (declaration == null) {
                return renderer.messages()
                        .formatPlain(
                                Viewer.of(Locales.parse(field.language())),
                                field.source(),
                                field.owner().id());
            }
            final Messages.Prepared prepared = renderer.messages()
                    .prepare(
                            Viewer.of(Locales.parse(field.language())),
                            field.source(),
                            declaration.example(Map.of()),
                            declaration.values(),
                            field.format(),
                            field.owner().id());
            return PlainText.of(prepared.pieces(), prepared.language(), prepared.zone(), prepared.words());
        } catch (final RuntimeException unreadable) {
            return field.source();
        }
    }

    private static List<String> problems(
            final Field field,
            final String was,
            final String will,
            final DocumentsApi.Renderer before,
            final DocumentsApi.Renderer after,
            final Map<Layout, List<DocumentCheck.Problem>> layouts) {
        if (field.owner().frozen()) {
            return List.of();
        }
        final @Nullable Layout layout = field.layout();
        final @Nullable Declaration declaration = field.declaration();
        final List<String> issues = new ArrayList<>();
        if (declaration != null) {
            final List<String> had = errors(field.source(), declaration, before.blocks(field.language()));
            errors(field.source(), declaration, after.blocks(field.language())).stream()
                    .filter(error -> !had.contains(error))
                    .map(error -> layout == null ? error : "A text field in " + languageName(field) + ": " + error)
                    .forEach(issues::add);
        }
        if (layout != null && !was.equals(will)) {
            layouts.computeIfAbsent(layout, key -> layoutProblems(key, before, after)).stream()
                    .filter(problem ->
                            problem.part().isEmpty() && problem.text().contains(" in " + languageName(field) + " "))
                    .map(DocumentCheck.Problem::text)
                    .forEach(issues::add);
        }
        final NpcTextMeasure.@Nullable Kind kind = field.npcKind();
        if (kind != null && !was.equals(will)) {
            final NpcTextMeasure.Request request =
                    new NpcTextMeasure.Request(field.source(), kind, field.answers(), field.language());
            if (!NpcTextMeasure.measure(request, (_, _) -> will).fits()) {
                issues.add("The expanded text in " + languageName(field) + " exceeds the room on the dialogue panel.");
            }
        }
        return List.copyOf(issues);
    }

    private static String languageName(final Field field) {
        return Locales.parse(field.language()).getDisplayLanguage(Locale.ENGLISH);
    }

    private static List<DocumentCheck.Problem> layoutProblems(
            final Layout layout, final DocumentsApi.Renderer before, final DocumentsApi.Renderer after) {
        final List<DocumentCheck.Problem> had = DocumentCheck.check(
                layout.declaration(), layout.document(), MessageCheck.Mode.OVERRIDE, before::blocks);
        return DocumentCheck.check(layout.declaration(), layout.document(), MessageCheck.Mode.OVERRIDE, after::blocks)
                .stream()
                .filter(problem -> problem.error() && !had.contains(problem))
                .toList();
    }

    private static List<String> errors(
            final String source, final Declaration declaration, final Filling.Blocks blocks) {
        return MessageCheck.check(source, declaration, MessageCheck.Mode.OVERRIDE, blocks).stream()
                .filter(MessageCheck.Problem::error)
                .map(problem -> MessageCheck.english(problem.text()))
                .toList();
    }

    private List<Field> fields(final List<MessageEntry> entries, final DocumentsApi.Renderer renderer) {
        final List<Field> fields = new ArrayList<>();
        final List<String> languages =
                renderer.languages().stream().map(Locales::tag).toList();
        for (final MessageEntry entry : entries) {
            messageFields(fields, entry, languages);
        }
        for (final AdminBlock block : renderer.adminBlocks()) {
            final Owner owner = new Owner(Consumer.BLOCK, block.key(), block.name(), false);
            languages.forEach(language -> add(
                    fields,
                    owner,
                    "text",
                    language,
                    block.texts().getOrDefault(language, block.texts().getOrDefault(Locales.DEFAULT_TAG, "")),
                    block.declaration(),
                    TextFormat.PLAIN,
                    null,
                    List.of(),
                    null,
                    0));
        }
        for (final DocumentsApi.DocumentView view : documents.documents().documents()) {
            final Owner owner = new Owner(
                    Consumer.DOCUMENT,
                    view.declaration().id(),
                    view.declaration().title(),
                    false);
            layoutFields(
                    fields,
                    new Layout(owner, view.declaration(), Objects.requireNonNullElse(view.written(), view.packaged())),
                    languages);
        }
        final DocumentDeclaration base = documents
                .findDocument("discord", "announcement")
                .map(DocumentsApi.DocumentView::declaration)
                .orElse(ANNOUNCEMENT);
        announcementFields(fields, base, languages);
        npcs.get().forEach(npc -> npcFields(fields, npc));
        return fields;
    }

    private static void messageFields(
            final List<Field> fields, final MessageEntry entry, final List<String> languages) {
        final boolean block = Messages.BLOCKS.contains(entry.bundle());
        final Owner owner = new Owner(
                block ? Consumer.BLOCK : Consumer.TEXT,
                block ? entry.key() : entry.bundle() + "/" + entry.key(),
                Objects.requireNonNullElse(entry.name(), entry.key()),
                false);
        final @Nullable Declaration declaration = entry.described() ? OverrideCheck.declaration(entry) : null;
        final TextFormat format =
                TextFormat.valueOf(Objects.requireNonNullElse(entry.format(), TextFormat.PLAIN.name()));
        final Set<String> tags = new LinkedHashSet<>(languages);
        tags.addAll(entry.texts().keySet());
        tags.addAll(entry.overrides().keySet());
        for (final String language : tags) {
            List<String> versions = entry.overrides().getOrDefault(language, entry.packaged(language));
            if (versions.isEmpty()) {
                versions = entry.overrides().getOrDefault(Locales.DEFAULT_TAG, entry.packaged(Locales.DEFAULT_TAG));
            }
            for (int i = 0; i < versions.size(); i++) {
                add(
                        fields,
                        owner,
                        "variants/" + i,
                        language,
                        versions.get(i),
                        declaration,
                        format,
                        null,
                        List.of(),
                        null,
                        0);
            }
        }
    }

    private void announcementFields(
            final List<Field> fields, final DocumentDeclaration declaration, final List<String> languages) {
        for (final AnnouncementBook.Announcement announcement : announcements.get()) {
            final String id = Long.toString(announcement.id());
            final Owner owner = new Owner(
                    Consumer.ANNOUNCEMENT,
                    id,
                    "Announcement " + id,
                    announcement.deliveryRevision() != null || announcement.sent() != null);
            layoutFields(fields, new Layout(owner, declaration, announcement.document()), languages);
        }
        for (final AnnouncementBook.Template template : templates.get()) {
            final Owner owner = new Owner(Consumer.TEMPLATE, Long.toString(template.id()), template.name(), false);
            layoutFields(fields, new Layout(owner, declaration, template.document()), languages);
        }
    }

    private static void layoutFields(final List<Field> fields, final Layout layout, final List<String> languages) {
        final Set<String> tags = new LinkedHashSet<>(languages);
        tags.addAll(layout.document().languages());
        final IdentityHashMap<Text, Declaration> declarations = new IdentityHashMap<>();
        DocumentCheck.check(
                layout.declaration(),
                layout.document(),
                MessageCheck.Mode.OVERRIDE,
                _ -> Filling.Blocks.NONE,
                declarations::put);
        parts(fields, layout, layout.document().parts(), List.of(), List.copyOf(tags), declarations);
    }

    private static void parts(
            final List<Field> fields,
            final Layout layout,
            final List<Part> parts,
            final List<Integer> parent,
            final List<String> languages,
            final IdentityHashMap<Text, Declaration> declarations) {
        for (int i = 0; i < parts.size(); i++) {
            final Part part = parts.get(i);
            final List<Integer> at = new ArrayList<>(parent);
            at.add(i);
            final String path = "parts/" + at.stream().map(Object::toString).collect(Collectors.joining("/parts/"));
            for (int line = 0; line < part.allLines().size(); line++) {
                layoutText(
                        fields,
                        layout,
                        path + "/lines/" + line,
                        at,
                        part.allLines().get(line).text(),
                        languages,
                        declarations);
            }
            final @Nullable Item button = part.button();
            if (button != null) {
                item(fields, layout, path + "/button", at, button, languages, declarations);
            }
            for (int item = 0; item < part.allItems().size(); item++) {
                item(
                        fields,
                        layout,
                        path + "/items/" + item,
                        at,
                        part.allItems().get(item),
                        languages,
                        declarations);
            }
            parts(fields, layout, Objects.requireNonNullElse(part.parts(), List.of()), at, languages, declarations);
        }
    }

    private static void item(
            final List<Field> fields,
            final Layout layout,
            final String path,
            final List<Integer> at,
            final Item item,
            final List<String> languages,
            final IdentityHashMap<Text, Declaration> declarations) {
        layoutText(fields, layout, path + "/label", at, item.label(), languages, declarations);
        layoutText(fields, layout, path + "/placeholder", at, item.placeholder(), languages, declarations);
        layoutText(fields, layout, path + "/option", at, item.option(), languages, declarations);
    }

    private static void layoutText(
            final List<Field> fields,
            final Layout layout,
            final String path,
            final List<Integer> at,
            final @Nullable Text text,
            final List<String> languages,
            final IdentityHashMap<Text, Declaration> declarations) {
        if (text == null) {
            return;
        }
        final Declaration declaration =
                declarations.getOrDefault(text, layout.declaration().text(Map.of(), 0, false, false));
        final TextFormat format = declaration.markup() ? TextFormat.MINIMESSAGE : TextFormat.PLAIN;
        for (final String language : languages) {
            final List<String> versions = text.versions(language);
            for (int i = 0; i < versions.size(); i++) {
                add(
                        fields,
                        layout.owner(),
                        path + "/variants/" + i,
                        language,
                        versions.get(i),
                        declaration,
                        format,
                        layout,
                        at,
                        null,
                        0);
            }
        }
    }

    private static void npcFields(final List<Field> fields, final Npc npc) {
        final Owner owner = new Owner(
                Consumer.NPC,
                npc.id().toString(),
                npc.name().en().isBlank() ? npc.name().de() : npc.name().en(),
                false);
        words(fields, owner, "name", npc.name(), NpcTextMeasure.Kind.NAME, 0);
        for (final Dialogue.Step step : npc.dialogue().steps()) {
            final String path = "steps/" + step.id();
            for (int page = 0; page < step.pages().size(); page++) {
                final int answers =
                        page == step.pages().size() - 1 ? step.answers().size() : 0;
                words(
                        fields,
                        owner,
                        path + "/pages/" + page,
                        step.pages().get(page),
                        NpcTextMeasure.Kind.BODY,
                        answers);
            }
            for (int i = 0; i < step.answers().size(); i++) {
                words(
                        fields,
                        owner,
                        path + "/answers/" + i,
                        step.answers().get(i).text(),
                        NpcTextMeasure.Kind.ANSWER,
                        0);
            }
        }
    }

    private static void words(
            final List<Field> fields,
            final Owner owner,
            final String path,
            final Dialogue.Words words,
            final NpcTextMeasure.Kind kind,
            final int answers) {
        final Declaration declaration = Declaration.of(Map.of(), Set.of(), Set.of(), false, 0, false);
        add(fields, owner, path, "en", words.en(), declaration, TextFormat.PLAIN, null, List.of(), kind, answers);
        add(fields, owner, path, "de", words.de(), declaration, TextFormat.PLAIN, null, List.of(), kind, answers);
    }

    private static void add(
            final List<Field> fields,
            final Owner owner,
            final String path,
            final String language,
            final String source,
            final @Nullable Declaration declaration,
            final TextFormat format,
            final @Nullable Layout layout,
            final List<Integer> part,
            final NpcTextMeasure.@Nullable Kind kind,
            final int answers) {
        final Set<String> references = references(source, format == TextFormat.MINIMESSAGE);
        if (!references.isEmpty()) {
            fields.add(new Field(
                    owner, path, language, source, references, declaration, format, layout, part, kind, answers));
        }
    }

    static Map<String, String> blockSources(final Document document, final DocumentsApi.Renderer drawing) {
        final Map<String, String> result = new java.util.TreeMap<>();
        for (final Locale locale : drawing.languages()) {
            final String tag = Locales.tag(locale);
            for (final Text text : document.texts()) {
                for (final String version : text.versions(tag)) {
                    references(version, false).forEach(key -> source(result, key, tag, drawing));
                }
            }
        }
        return result;
    }

    private static void source(
            final Map<String, String> result, final String key, final String tag, final DocumentsApi.Renderer drawing) {
        final String id = tag + "/" + key;
        if (result.containsKey(id)) {
            return;
        }
        final Filling.@Nullable Block block = drawing.blocks(tag).block(key);
        result.put(id, block == null ? "" : block.toString());
        if (block != null) {
            block.text().blocks().forEach(ref -> source(result, ref, tag, drawing));
        }
    }

    private static Set<String> references(final String source, final boolean markup) {
        try {
            return MessageText.parse(source, markup).blocks();
        } catch (final MessageSyntaxException unreadable) {
            return Set.of();
        }
    }
}
