package eu.nordtal.season.steward.messages;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.database.announce.AnnouncementBook;
import eu.nordtal.season.database.message.AdminBlockStore;
import eu.nordtal.season.database.npc.Dialogue;
import eu.nordtal.season.database.npc.Npc;
import eu.nordtal.season.internalapi.agent.MessageEntry;
import eu.nordtal.season.messages.AdminBlock;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.messages.Viewer;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.messages.spec.TextFormat;
import eu.nordtal.season.messages.text.Declaration;
import eu.nordtal.season.messages.text.Filling;
import eu.nordtal.season.messages.text.MessageCheck;
import eu.nordtal.season.messages.text.MessageSyntaxException;
import eu.nordtal.season.messages.text.MessageText;
import eu.nordtal.season.messages.text.PlainText;
import eu.nordtal.season.messages.value.Kind;
import eu.nordtal.season.steward.npc.NpcTextMeasure;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import io.javalin.http.NotFoundResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * The routes for the building-block catalog and admin-defined plain-text building blocks ({@code snippets.*}).
 * Packaged blocks ({@code terms.*}, {@code values.*}) and admin blocks share one catalog with EN/DE example renderings.
 */
public final class TranslationBlocksApi {

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();

    private final AdminBlockStore store;
    private final MessagesApi messages;
    private final DocumentsApi documents;
    private final Supplier<List<AnnouncementBook.Announcement>> announcements;
    private final Supplier<List<AnnouncementBook.Template>> announcementTemplates;
    private final Supplier<List<Npc>> npcs;

    public TranslationBlocksApi(
            final AdminBlockStore store,
            final MessagesApi messages,
            final DocumentsApi documents,
            final Supplier<List<AnnouncementBook.Announcement>> announcements,
            final Supplier<List<AnnouncementBook.Template>> announcementTemplates) {
        this(store, messages, documents, announcements, announcementTemplates, List::of);
    }

    public TranslationBlocksApi(
            final AdminBlockStore store,
            final MessagesApi messages,
            final DocumentsApi documents,
            final Supplier<List<AnnouncementBook.Announcement>> announcements,
            final Supplier<List<AnnouncementBook.Template>> announcementTemplates,
            final Supplier<List<Npc>> npcs) {
        this.store = store;
        this.messages = messages;
        this.documents = documents;
        this.announcements = announcements;
        this.announcementTemplates = announcementTemplates;
        this.npcs = Objects.requireNonNull(npcs, "npcs");
    }

    /** The building-block catalog: every packaged and admin block with parameters and example renderings. */
    public record Catalog(List<TranslationBlock> blocks, List<String> languages) {}

    /**
     * One building block in the catalog.
     *
     * @param custom   whether an admin created this block under {@code snippets.}
     * @param texts    the raw template per language tag
     * @param examples the rendered example text per configured network language
     */
    public record TranslationBlock(
            String key,
            String bundle,
            String name,
            boolean custom,
            List<BlockParameter> parameters,
            Map<String, String> texts,
            Map<String, String> examples,
            Usage uses) {}

    /** One parameter of a building block. */
    public record BlockParameter(
            String name,
            String kind,
            String example,
            @Nullable List<String> choices) {}

    /** One NPC referencing a building block. */
    public record NpcUse(UUID id, String name) {}

    /** Everything that references a building block. */
    public record Usage(
            List<String> texts,
            List<String> documents,
            List<String> blocks,
            List<Long> announcements,
            List<Long> announcementTemplates,
            List<NpcUse> npcs) {

        boolean isEmpty() {
            return texts.isEmpty()
                    && documents.isEmpty()
                    && blocks.isEmpty()
                    && announcements.isEmpty()
                    && announcementTemplates.isEmpty()
                    && npcs.isEmpty();
        }

        String firstUser() {
            if (!texts.isEmpty()) {
                return texts.getFirst();
            }
            if (!documents.isEmpty()) {
                return documents.getFirst();
            }
            if (!blocks.isEmpty()) {
                return blocks.getFirst();
            }
            if (!announcements.isEmpty()) {
                return "announcement #" + announcements.getFirst();
            }
            if (!announcementTemplates.isEmpty()) {
                return "announcement template #" + announcementTemplates.getFirst();
            }
            return "NPC " + npcs.getFirst().name();
        }
    }

    /** Body of {@code PUT /api/translation-blocks/{key}}. */
    public record AdminBlockDraft(
            String name, @Nullable List<AdminBlock.Parameter> parameters, Map<String, String> texts) {}

    /** One saved state of an admin building block, newest first. */
    public record BlockVersion(long id, @Nullable AdminBlock block, Actor actor, Instant saved) {}

    /** {@code GET /api/translation-blocks} lists every packaged and admin building block with EN/DE examples. */
    public void list(final Context ctx) {
        ctx.json(catalog());
    }

    /** {@code PUT /api/translation-blocks/{key}} creates or updates an admin building block. */
    public String save(final Context ctx, final Actor actor) {
        final String key = validKey(ctx);
        final AdminBlockDraft draft = draftOf(ctx);
        final AdminBlock block = validated(key, draft);
        saveValidated(block, actor);
        ctx.json(catalog());
        return key;
    }

    /** {@code DELETE /api/translation-blocks/{key}} removes an unused admin building block. */
    public String remove(final Context ctx, final Actor actor) {
        final String key = validKey(ctx);
        if (store.block(key).isEmpty()) {
            throw new NotFoundResponse("No building block " + key + ".");
        }
        removeChecked(key, actor);
        ctx.json(catalog());
        return key;
    }

    /** {@code GET /api/translation-blocks/{key}/versions} returns every version of an admin block, newest first. */
    public void versions(final Context ctx) {
        final String key = validKey(ctx);
        ctx.json(store.versions(key).stream()
                .map(v -> new BlockVersion(v.id(), v.block(), v.actor(), v.saved()))
                .toList());
    }

    /**
     * {@code POST /api/translation-blocks/{key}/versions/{id}/restore} restores a previous version of an admin block.
     */
    public String restore(final Context ctx, final Actor actor) {
        final String key = validKey(ctx);
        final long id = ctx.pathParamAsClass("id", Long.class).get();
        final AdminBlockStore.Version version = store.versions(key).stream()
                .filter(v -> v.id() == id)
                .findFirst()
                .orElseThrow(() -> new NotFoundResponse("No version " + id + " for " + key + "."));
        if (version.block() == null) {
            removeChecked(key, actor);
        } else {
            saveValidated(version.block(), actor);
        }
        ctx.json(catalog());
        return key;
    }

    Catalog catalog() {
        final List<Locale> locales = documents.languages();
        final List<String> languageTags = locales.stream().map(Locales::tag).toList();
        final DocumentsApi.Renderer renderer = documents.renderer(locales);
        final List<AdminBlock> customBlocks = store.blocks();
        final Map<String, Usage> usage = usageOf(customBlocks);
        final List<TranslationBlock> result = new ArrayList<>();

        for (final MessageEntry entry : messages.entries()) {
            if (Messages.BLOCKS.contains(entry.bundle())) {
                result.add(packagedBlock(entry, languageTags, locales, renderer.messages(), usage));
            }
        }
        for (final AdminBlock block : customBlocks) {
            result.add(customBlock(block, locales, renderer.messages(), usage));
        }
        return new Catalog(List.copyOf(result), languageTags);
    }

    private static TranslationBlock packagedBlock(
            final MessageEntry entry,
            final List<String> languageTags,
            final List<Locale> locales,
            final Messages engine,
            final Map<String, Usage> usage) {
        final String key = entry.key();
        final Map<String, String> rawTexts = new LinkedHashMap<>();
        for (final String language : languageTags) {
            final List<String> variants = entry.overrides().getOrDefault(language, entry.packaged(language));
            if (!variants.isEmpty()) {
                rawTexts.put(language, variants.getFirst());
            }
        }
        final List<BlockParameter> params = entry.args().stream()
                .filter(arg -> !arg.action() && !arg.global())
                .map(arg -> new BlockParameter(
                        arg.name(),
                        Objects.requireNonNullElse(arg.kind(), Kind.TEXT.token()),
                        Objects.requireNonNullElse(arg.example(), ""),
                        null))
                .toList();
        final Map<String, String> examples =
                renderExamples(key, Messages.blocks().get(key), rawTexts, locales, engine);
        return new TranslationBlock(
                key,
                entry.bundle(),
                Objects.requireNonNullElse(entry.name(), key),
                false,
                params,
                rawTexts,
                examples,
                usage.getOrDefault(key, emptyUsage()));
    }

    private static TranslationBlock customBlock(
            final AdminBlock block, final List<Locale> locales, final Messages engine, final Map<String, Usage> usage) {
        final List<BlockParameter> params = block.parameters().stream()
                .map(p -> new BlockParameter(p.name(), p.kind(), p.example(), null))
                .toList();
        final Map<String, String> examples =
                renderExamples(block.key(), block.declaration(), block.texts(), locales, engine);
        return new TranslationBlock(
                block.key(),
                AdminBlock.NAMESPACE,
                block.name(),
                true,
                params,
                block.texts(),
                examples,
                usage.getOrDefault(block.key(), emptyUsage()));
    }

    private static Map<String, String> renderExamples(
            final String key,
            final @Nullable Declaration declaration,
            final Map<String, String> rawTexts,
            final List<Locale> locales,
            final Messages engine) {
        final Map<String, String> examples = new LinkedHashMap<>();
        final Map<String, Object> values = declaration == null ? Map.of() : declaration.example(Map.of());
        final Map<String, Kind> kinds = declaration == null ? Map.of() : declaration.values();
        for (final Locale locale : locales) {
            final String tag = Locales.tag(locale);
            final @Nullable String source = rawTexts.getOrDefault(tag, rawTexts.get(Locales.DEFAULT_TAG));
            if (source == null) {
                continue;
            }
            try {
                final Messages.Prepared prepared =
                        engine.prepare(Viewer.of(locale), source, values, kinds, TextFormat.PLAIN, key);
                examples.put(
                        tag, PlainText.of(prepared.pieces(), prepared.language(), prepared.zone(), prepared.words()));
            } catch (final RuntimeException unreadable) {
                examples.put(tag, source);
            }
        }
        return examples;
    }

    private void saveValidated(final AdminBlock block, final Actor actor) {
        final List<Locale> locales = documents.languages();
        final List<AdminBlock> next = TextRevisions.withReplaced(store.blocks(), block);
        checkCycles(block.key(), next);

        final DocumentsApi.Renderer before = documents.renderer(locales);
        final DocumentsApi.Renderer after = DocumentsApi.renderer(locales, before.blocks(), next, before.environment());

        checkOwnTexts(block, after);
        checkReferencingMessages(block.key(), locales, before, after);
        for (final DocumentsApi.BlockChange change : documents.blockChanges(Set.of(block.key()), after)) {
            final List<String> breaks = change.breaks();
            if (!breaks.isEmpty()) {
                throw new RequestRefused(
                        400, ANSWER.blockRefused(change.declaration().id(), breaks.getFirst()));
            }
        }
        checkPublishedNpcPages(before.messages(), after.messages());
        store.save(block, actor);
    }

    private void checkPublishedNpcPages(final Messages before, final Messages after) {
        for (final Npc npc : npcs.get()) {
            final List<Dialogue.Problem> problems = NpcTextMeasure.pageHeightProblems(
                    npc.dialogue(),
                    (locale, text) -> after.formatPlain(Viewer.of(locale), text, "npc"),
                    (locale, text) -> before.formatPlain(Viewer.of(locale), text, "npc"));
            if (!problems.isEmpty()) {
                throw new RequestRefused(
                        400,
                        ANSWER.blockRefused(npc.name().en(), problems.getFirst().message()));
            }
        }
    }

    private static void checkOwnTexts(final AdminBlock block, final DocumentsApi.Renderer after) {
        final Declaration ownDeclaration = block.declaration();
        block.texts().forEach((language, text) -> {
            final List<MessageCheck.Problem> problems =
                    MessageCheck.check(text, ownDeclaration, MessageCheck.Mode.OVERRIDE, after.blocks(language));
            for (final MessageCheck.Problem problem : problems) {
                if (problem.error()) {
                    throw new RequestRefused(
                            400, ANSWER.overrideRefused(block.key(), language, MessageCheck.english(problem.text())));
                }
            }
        });
    }

    private void checkReferencingMessages(
            final String key,
            final List<Locale> locales,
            final DocumentsApi.Renderer before,
            final DocumentsApi.Renderer after) {
        for (final MessageEntry entry : messages.entries()) {
            if (!entry.described()) {
                continue;
            }
            final Declaration decl = OverrideCheck.declaration(entry);
            for (final Locale locale : locales) {
                final String language = Locales.tag(locale);
                for (final String version : entry.overrides().getOrDefault(language, entry.packaged(language))) {
                    final MessageText parsed;
                    try {
                        parsed = MessageText.parse(version, decl.markup());
                    } catch (final MessageSyntaxException ignored) {
                        continue;
                    }
                    if (!parsed.blocks().contains(key)) {
                        continue;
                    }
                    final Set<String> had = errorTexts(version, decl, before.blocks(language));
                    for (final String err : errorTexts(version, decl, after.blocks(language))) {
                        if (!had.contains(err)) {
                            throw new RequestRefused(
                                    400,
                                    ANSWER.blockRefused(
                                            entry.bundle() + "/" + entry.key(),
                                            "its text in " + language + ": " + err));
                        }
                    }
                }
            }
        }
    }

    private void removeChecked(final String key, final Actor actor) {
        final Usage usage = usageOf(store.blocks()).getOrDefault(key, emptyUsage());
        if (!usage.isEmpty()) {
            throw new BadRequestResponse("Cannot delete " + key + ": still used in " + usage.firstUser() + ".");
        }
        store.remove(key, actor);
    }

    private static Set<String> errorTexts(
            final String text, final Declaration declaration, final Filling.Blocks blocks) {
        final Set<String> errors = new HashSet<>();
        for (final MessageCheck.Problem problem :
                MessageCheck.check(text, declaration, MessageCheck.Mode.OVERRIDE, blocks)) {
            if (problem.error()) {
                errors.add(MessageCheck.english(problem.text()));
            }
        }
        return errors;
    }

    private static void checkCycles(final String start, final List<AdminBlock> blocks) {
        final Map<String, Set<String>> edges = new LinkedHashMap<>();
        for (final AdminBlock block : blocks) {
            final Set<String> refs = new HashSet<>();
            for (final String text : block.texts().values()) {
                try {
                    refs.addAll(MessageText.parse(text, false).blocks());
                } catch (final MessageSyntaxException ignored) {
                    // Reported by MessageCheck below.
                }
            }
            edges.put(block.key(), refs);
        }
        final Set<String> visited = new HashSet<>();
        final List<String> queue = new ArrayList<>(edges.getOrDefault(start, Set.of()));
        for (int i = 0; i < queue.size(); i++) {
            final String current = queue.get(i);
            if (current.equals(start)) {
                throw new BadRequestResponse("Not saved: building block " + start + " includes itself.");
            }
            if (visited.add(current)) {
                queue.addAll(edges.getOrDefault(current, Set.of()));
            }
        }
    }

    private Map<String, Usage> usageOf(final List<AdminBlock> customBlocks) {
        final Map<String, Set<String>> textUsers = new TreeMap<>();
        final Map<String, Set<String>> docUsers = new TreeMap<>();
        final Map<String, Set<String>> blockUsers = new TreeMap<>();
        final Map<String, Set<Long>> announcementUsers = new TreeMap<>();

        for (final MessageEntry entry : messages.entries()) {
            final boolean markup =
                    entry.described() && OverrideCheck.declaration(entry).markup();
            final Set<String> langs = new TreeSet<>(entry.overrides().keySet());
            langs.addAll(entry.texts().keySet());
            for (final String language : langs) {
                for (final String version : entry.overrides().getOrDefault(language, entry.packaged(language))) {
                    for (final String ref : blocksIn(version, markup)) {
                        textUsers
                                .computeIfAbsent(ref, ignored -> new TreeSet<>())
                                .add(entry.bundle() + "/" + entry.key());
                    }
                }
            }
        }
        for (final DocumentsApi.DocumentView view : documents.documents().documents()) {
            final Document active = Objects.requireNonNullElse(view.written(), view.packaged());
            for (final String ref : DocumentsApi.blocksOf(active)) {
                docUsers.computeIfAbsent(ref, ignored -> new TreeSet<>())
                        .add(view.declaration().id());
            }
        }
        for (final AdminBlock block : customBlocks) {
            for (final String text : block.texts().values()) {
                for (final String ref : blocksIn(text, false)) {
                    blockUsers.computeIfAbsent(ref, ignored -> new TreeSet<>()).add(block.key());
                }
            }
        }
        final Map<String, Set<Long>> templateUsers = new TreeMap<>();
        collectAnnouncementUsers(announcementUsers, templateUsers);
        final Map<String, Map<UUID, NpcUse>> npcUsers = new TreeMap<>();
        collectNpcUsers(npcUsers);

        final Set<String> allKeys = new TreeSet<>(Messages.blocks().keySet());
        customBlocks.forEach(block -> allKeys.add(block.key()));
        final Map<String, Usage> result = new TreeMap<>();
        for (final String key : allKeys) {
            final List<NpcUse> npcList = npcUsers.getOrDefault(key, Map.of()).values().stream()
                    .sorted(java.util.Comparator.comparing(NpcUse::name).thenComparing(NpcUse::id))
                    .toList();
            result.put(
                    key,
                    new Usage(
                            List.copyOf(textUsers.getOrDefault(key, Set.of())),
                            List.copyOf(docUsers.getOrDefault(key, Set.of())),
                            List.copyOf(blockUsers.getOrDefault(key, Set.of())),
                            List.copyOf(announcementUsers.getOrDefault(key, Set.of())),
                            List.copyOf(templateUsers.getOrDefault(key, Set.of())),
                            npcList));
        }
        return result;
    }

    private void collectNpcUsers(final Map<String, Map<UUID, NpcUse>> npcUsers) {
        for (final Npc npc : npcs.get()) {
            final String label = !npc.name().en().isBlank()
                    ? npc.name().en().strip()
                    : npc.name().de().strip();
            final NpcUse use = new NpcUse(npc.id(), label.isEmpty() ? npc.id().toString() : label);
            for (final Dialogue.Step step : npc.dialogue().steps()) {
                for (final Dialogue.Words page : step.pages()) {
                    recordNpcBlocks(npcUsers, page, use);
                }
                for (final Dialogue.Answer answer : step.answers()) {
                    recordNpcBlocks(npcUsers, answer.text(), use);
                }
            }
        }
    }

    private static void recordNpcBlocks(
            final Map<String, Map<UUID, NpcUse>> npcUsers, final Dialogue.Words words, final NpcUse use) {
        for (final String ref : blocksIn(words.en(), false)) {
            npcUsers.computeIfAbsent(ref, ignored -> new LinkedHashMap<>()).put(use.id(), use);
        }
        for (final String ref : blocksIn(words.de(), false)) {
            npcUsers.computeIfAbsent(ref, ignored -> new LinkedHashMap<>()).put(use.id(), use);
        }
    }

    private void collectAnnouncementUsers(
            final Map<String, Set<Long>> announcementUsers, final Map<String, Set<Long>> templateUsers) {
        for (final AnnouncementBook.Announcement announcement : announcements.get()) {
            if (announcement.sent() != null) {
                continue;
            }
            for (final String ref : DocumentsApi.blocksOf(announcement.document())) {
                announcementUsers
                        .computeIfAbsent(ref, ignored -> new TreeSet<>())
                        .add(announcement.id());
            }
        }
        for (final AnnouncementBook.Template template : announcementTemplates.get()) {
            for (final String ref : DocumentsApi.blocksOf(template.document())) {
                templateUsers.computeIfAbsent(ref, ignored -> new TreeSet<>()).add(template.id());
            }
        }
    }

    private static Set<String> blocksIn(final String source, final boolean markup) {
        try {
            return MessageText.parse(source, markup).blocks();
        } catch (final MessageSyntaxException ignored) {
            return Set.of();
        }
    }

    private static Usage emptyUsage() {
        return new Usage(List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    }

    private static String validKey(final Context ctx) {
        final String key = ctx.pathParam("key");
        if (!AdminBlock.validKey(key)) {
            throw new BadRequestResponse(
                    key + " is not a valid building block key. Use snippets.<name> in lowercase kebab case.");
        }
        return key;
    }

    private static AdminBlockDraft draftOf(final Context ctx) {
        final @Nullable AdminBlockDraft draft;
        try {
            draft = Json.decode(ctx.body(), AdminBlockDraft.class);
        } catch (final RuntimeException malformed) {
            throw new RequestRefused(400, ANSWER.notJson());
        }
        if (draft == null || draft.name() == null || draft.texts() == null) {
            throw new RequestRefused(400, ANSWER.empty());
        }
        return draft;
    }

    static AdminBlock validated(final String key, final AdminBlockDraft draft) {
        final String name = draft.name().strip();
        if (name.isEmpty()) {
            throw new BadRequestResponse("Enter a name for the building block.");
        }
        final List<AdminBlock.Parameter> params =
                draft.parameters() == null ? List.of() : List.copyOf(draft.parameters());
        final Set<String> seen = new HashSet<>();
        for (final AdminBlock.Parameter param : params) {
            if (!AdminBlock.PARAMETER_NAME.matcher(param.name()).matches()) {
                throw new BadRequestResponse(
                        param.name() + " is not a valid parameter name. Use lowercase letters and digits.");
            }
            if (!seen.add(param.name())) {
                throw new BadRequestResponse("Parameter " + param.name() + " is listed more than once.");
            }
            final Kind kind = Kind.byToken(param.kind())
                    .orElseThrow(() -> new BadRequestResponse(param.kind() + " is not a valid parameter kind."));
            if (param.example().isBlank() || kind.typedExample(param.example(), false) == null) {
                throw new BadRequestResponse(param.example() + " is not a valid " + param.kind()
                        + " example for parameter " + param.name() + ".");
            }
        }
        final Map<String, String> texts = new LinkedHashMap<>();
        draft.texts().forEach((language, text) -> {
            if (!Locales.isValidTag(language)) {
                throw new BadRequestResponse(language + " is not a valid language tag.");
            }
            if (text != null && !text.isBlank()) {
                texts.put(language, text);
            }
        });
        if (!texts.containsKey(Locales.DEFAULT_TAG)) {
            throw new BadRequestResponse("Enter an English text for the building block.");
        }
        return new AdminBlock(key, name, params, texts);
    }
}
