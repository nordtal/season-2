package eu.nordtal.season.steward.messages;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.database.message.AdminBlockStore;
import eu.nordtal.season.internalapi.agent.MessageEntry;
import eu.nordtal.season.messages.AdminBlock;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.messages.Viewer;
import eu.nordtal.season.messages.spec.TextFormat;
import eu.nordtal.season.messages.text.Declaration;
import eu.nordtal.season.messages.text.PlainText;
import eu.nordtal.season.messages.value.Kind;
import eu.nordtal.season.steward.EditorialRevision;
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
import java.util.UUID;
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

    public TranslationBlocksApi(final AdminBlockStore store, final MessagesApi messages, final DocumentsApi documents) {
        this.store = store;
        this.messages = messages;
        this.documents = documents;
    }

    /** The building-block catalog: every packaged and admin block with parameters and example renderings. */
    public record Catalog(
            List<TranslationBlock> blocks,
            List<String> languages,
            @Nullable String renderingRevision) {}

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
            Usage uses,
            @Nullable String revision) {}

    /** One parameter of a building block. */
    public record BlockParameter(
            String name,
            String kind,
            String example,
            @Nullable List<String> choices) {}

    /** One NPC referencing a building block. */
    public record NpcUse(UUID id, String name) {}

    /** The first field of one user that references a building block, where a link to that user lands. */
    public record UsePlace(ContentDependencies.Consumer consumer, String id, String path, String language) {}

    /**
     * Everything that references a building block.
     *
     * @param places the first referencing field of each user, one per user
     */
    public record Usage(
            List<String> texts,
            List<String> documents,
            List<String> blocks,
            List<Long> announcements,
            List<Long> announcementTemplates,
            List<NpcUse> npcs,
            List<UsePlace> places) {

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
        final @Nullable String revision = ctx.header("If-Match");
        if (revision != null || store.block(key).isPresent()) {
            requireRevision(ctx, key);
        }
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
        requireRevision(ctx, key);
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
        requireRevision(ctx, key);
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
        final Map<String, Long> revisions = store.revisions();
        final Map<String, Usage> usage = messages.dependencies().usage(messages.entries(), renderer);
        final List<TranslationBlock> result = new ArrayList<>();

        for (final MessageEntry entry : messages.entries()) {
            if (Messages.BLOCKS.contains(entry.bundle())) {
                result.add(packagedBlock(entry, languageTags, locales, renderer.messages(), usage));
            }
        }
        for (final AdminBlock block : customBlocks) {
            result.add(
                    customBlock(block, locales, renderer.messages(), usage, revisions.getOrDefault(block.key(), 0L)));
        }
        return new Catalog(List.copyOf(result), languageTags, documents.renderingRevision());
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
                usage.getOrDefault(key, emptyUsage()),
                null);
    }

    private static TranslationBlock customBlock(
            final AdminBlock block,
            final List<Locale> locales,
            final Messages engine,
            final Map<String, Usage> usage,
            final long revision) {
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
                usage.getOrDefault(block.key(), emptyUsage()),
                Long.toString(revision));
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

    private void requireRevision(final Context ctx, final String key) {
        final long expected = EditorialRevision.number(ctx);
        if (store.revisions().getOrDefault(key, 0L) != expected) {
            throw EditorialRevision.changed();
        }
    }

    private void saveValidated(final AdminBlock block, final Actor actor) {
        final List<Locale> locales = documents.languages();
        final DocumentsApi.Renderer before = documents.renderer(locales);
        final DocumentsApi.Renderer after = DocumentsApi.renderer(
                locales,
                before.blocks(),
                TextRevisions.withReplaced(before.adminBlocks(), block),
                before.environment());
        MessagesApi.refuseBroken(
                messages.dependencies().evaluate(Set.of(block.key()), messages.entries(), before, after));
        store.save(block, actor);
    }

    private void removeChecked(final String key, final Actor actor) {
        final Usage usage = messages.dependencies()
                .usage(messages.entries(), documents.renderer(documents.languages()))
                .getOrDefault(key, emptyUsage());
        if (!usage.isEmpty()) {
            throw new BadRequestResponse("Cannot delete " + key + ": still used in " + usage.firstUser() + ".");
        }
        store.remove(key, actor);
    }

    private static Usage emptyUsage() {
        return new Usage(List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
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
