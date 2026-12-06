package eu.nordtal.season.steward.messages;

import com.google.gson.JsonObject;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.database.document.DocumentStore;
import eu.nordtal.season.database.inbox.DocumentPreview;
import eu.nordtal.season.database.message.AdminBlockStore;
import eu.nordtal.season.database.message.MessageOverrideStore;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.discordrendering.DiscordRenderer;
import eu.nordtal.season.discordrendering.DocumentRenderer;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.messagerendering.GameDocument;
import eu.nordtal.season.messagerendering.MessageRenderer;
import eu.nordtal.season.messages.AdminBlock;
import eu.nordtal.season.messages.MessageOverride;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.messages.PackagedTexts;
import eu.nordtal.season.messages.Palette;
import eu.nordtal.season.messages.Tone;
import eu.nordtal.season.messages.Viewer;
import eu.nordtal.season.messages.context.MessageEnvironment;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.messages.document.DocumentCheck;
import eu.nordtal.season.messages.document.DocumentDeclaration;
import eu.nordtal.season.messages.document.DocumentMerge;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.messages.document.Documents;
import eu.nordtal.season.messages.document.Part;
import eu.nordtal.season.messages.document.Value;
import eu.nordtal.season.messages.text.Filling;
import eu.nordtal.season.messages.text.MessageCheck;
import eu.nordtal.season.settings.Colours;
import eu.nordtal.season.settings.DatabaseSettings;
import eu.nordtal.season.settings.SettingsException;
import eu.nordtal.season.settings.network.LanguageAndTimeSpec;
import eu.nordtal.season.settings.network.NetworkSettings;
import eu.nordtal.season.settings.network.SeasonSpec;
import eu.nordtal.season.spec.Specs;
import eu.nordtal.season.steward.EditorialRevision;
import eu.nordtal.season.steward.PackagedCatalog;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.http.Context;
import io.javalin.http.HttpResponseException;
import io.javalin.http.HttpStatus;
import io.javalin.http.NotFoundResponse;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * The routes for the documents of Discord and of the game's menus, read from the jars by steward-agent.
 * An admin's document is a row. The bot's renderer draws every Discord preview, the game's every menu.
 * {@link DocumentCheck} refuses a save the build would refuse.
 */
public final class DocumentsApi {

    /** The largest image stored. */
    public static final int IMAGE_MEBIBYTES = 8;

    public static final int IMAGE_BYTES = IMAGE_MEBIBYTES * 1024 * 1024;

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();

    private final PackagedCatalog catalog;
    private final DocumentStore store;
    private final SettingStore settings;
    private final MessageOverrideStore overrides;
    private final AdminBlockStore adminBlocks;
    private volatile @Nullable Renderer renderer;

    /**
     * @param catalog     the shared packaged-bundle catalog
     * @param store       the admins' documents and images
     * @param settings    the network's languages and prices
     * @param overrides   the admins' texts, of which the building blocks fill every drawing
     * @param adminBlocks the admin-defined building blocks
     */
    public DocumentsApi(
            final PackagedCatalog catalog,
            final DocumentStore store,
            final SettingStore settings,
            final MessageOverrideStore overrides,
            final AdminBlockStore adminBlocks) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.store = store;
        this.settings = settings;
        this.overrides = overrides;
        this.adminBlocks = adminBlocks;
    }

    /**
     * Every document once, with the one an admin wrote over it.
     *
     * @param globals   the global placeholders every document can name, sent once at the top level
     * @param languages the network's languages, the default first
     */
    public record DocumentList(List<DocumentView> documents, Map<String, Value> globals, List<String> languages) {}

    /**
     * @param slotLabels each button slot's label placeholder ({@code <slot>.label}), apart from local values and
     *                   globals
     * @param services   the services whose jars ship it
     * @param game       whether the game draws it rather than Discord, as {@link DocumentSpec.Shape#game()} says
     * @param packaged   the document the jar ships
     * @param hash       the SHA-256 of the packaged declaration and document
     * @param written    the admin's document, carried over to the jar's declaration, or {@code null} for none
     * @param outdated   whether the admin's document was written over another packaged one than the jar's
     * @param adapted    what the carry-over changed
     * @param status     per-item and per-language status metadata
     */
    public record DocumentView(
            DocumentDeclaration declaration,
            Map<String, Value> slotLabels,
            List<String> services,
            boolean game,
            Document packaged,
            String hash,
            @Nullable Document written,
            boolean outdated,
            List<DocumentMerge.Adaptation> adapted,
            TranslationStatus status,
            String revision) {}

    /**
     * A document to draw, with the declaration whose examples fill it.
     *
     * @param language the language its texts are drawn in
     */
    public record DocumentDraft(DocumentDeclaration declaration, Document document, String language) {}

    /**
     * A draft as the bot sends it, in Discord's own JSON: a message's payload, a modal, a content or a name.
     * A game text is drawn by the game's renderer instead.
     *
     * @param discord    the draft in Discord's JSON, or {@code null} for a game text
     * @param menu       the menu as the game draws it, or {@code null} for a draft that is not a menu
     * @param game       a chat text's, tab list's or kick screen's lines in MiniMessage, or {@code null} for any other
     * @param components how many components the draft draws at its largest
     * @param most       how many components Discord draws in one message
     * @param problems   what a save of the draft would be refused or warned for
     */
    public record DocumentDrawing(
            @Nullable JsonObject discord,
            @Nullable MenuDrawing menu,
            @Nullable List<String> game,
            int components,
            int most,
            List<DocumentCheck.Problem> problems) {}

    /** A menu's title and each item and label, in the order the document holds them. */
    public record MenuDrawing(String title, List<MenuPart> parts) {}

    /** @param lines an item's name and then its lore in MiniMessage, or a label's one plain line */
    public record MenuPart(String slot, Part.Type type, List<String> lines) {}

    public record Uploaded(long id, String address) {}

    /** One saved document version, with no document when the packaged one was restored. */
    public record DocumentVersion(long id, @Nullable Document document, Actor actor, Instant saved) {}

    public void list(final Context ctx) {
        ctx.json(documents());
    }

    /**
     * {@code POST /api/documents/render} draws a {@link DocumentDraft} with the bot's renderer.
     * It refuses a draft the renderer cannot draw, such as a section with neither button nor thumbnail.
     */
    public void render(final Context ctx) {
        final DocumentDraft draft = draftOf(ctx);
        ctx.json(draw(draft.declaration(), draft.document(), draft.language(), renderer(languages())));
    }

    /** Draws a document in {@code language} with {@code renderer}, and refuses one the renderer cannot draw. */
    private static DocumentDrawing draw(
            final DocumentDeclaration declaration,
            final Document document,
            final String language,
            final Renderer renderer) {
        final @Nullable String drawn;
        final @Nullable MenuDrawing menu;
        final @Nullable List<String> game;
        final int components;
        final List<DocumentCheck.Problem> problems;
        try {
            components = DocumentCheck.components(declaration, document);
            problems = DocumentCheck.check(declaration, document, MessageCheck.Mode.OVERRIDE, renderer::blocks);
            final Documents.Packaged packaged = new Documents.Packaged(declaration, document);
            final Locale locale = Locales.parse(language);
            final DocumentSpec.Shape shape = declaration.shape();
            drawn = shape.game() ? null : renderer.documents().preview(packaged, renderer.languages(), locale);
            menu = shape == DocumentSpec.Shape.MENU ? GameDrawing.menu(renderer.game(), packaged, locale) : null;
            game = shape.game() && menu == null ? GameDrawing.text(renderer.game(), packaged, locale) : null;
        } catch (final RuntimeException undrawable) {
            throw new RequestRefused(
                    422, ANSWER.draftUndrawable(declaration.id(), String.valueOf(undrawable.getMessage())));
        }
        return new DocumentDrawing(
                drawn == null ? null : Json.tree(drawn).getAsJsonObject(),
                menu,
                game,
                components,
                DocumentCheck.COMPONENTS,
                problems);
    }

    /**
     * {@code POST /api/document-preview} reads a {@link DocumentDraft} to show the admin alone.
     * The bot sends a Discord one as a direct message, the game server the admin is on shows a game one. It refuses a
     * draft that no message holds, one a save would refuse and one the renderer cannot draw.
     */
    public DocumentPreview preview(final Context ctx) {
        final DocumentDraft draft = draftOf(ctx);
        final DocumentDeclaration declaration = draft.declaration();
        final DocumentSpec.Shape shape = declaration.shape();
        if (!shape.game() && shape != DocumentSpec.Shape.MESSAGE && shape != DocumentSpec.Shape.PLAIN) {
            throw new RequestRefused(400, ANSWER.draftNotMessage(declaration.id()));
        }
        final List<DocumentCheck.Problem> errors;
        try {
            errors =
                    DocumentCheck.check(
                                    declaration,
                                    draft.document(),
                                    MessageCheck.Mode.OVERRIDE,
                                    renderer(languages())::blocks)
                            .stream()
                            .filter(DocumentCheck.Problem::error)
                            .toList();
        } catch (final RuntimeException unreadable) {
            throw new RequestRefused(
                    400, ANSWER.draftRefused(declaration.id(), String.valueOf(unreadable.getMessage())));
        }
        if (!errors.isEmpty()) {
            throw RequestRefused.withProblems(
                    400, ANSWER.draftRefused(declaration.id(), errors.getFirst().text()), errors);
        }
        final Documents.Packaged packaged = new Documents.Packaged(declaration, draft.document());
        final List<Locale> languages = languages();
        final Locale language = Locales.parse(draft.language());
        try {
            if (shape == DocumentSpec.Shape.MENU) {
                GameDrawing.menu(renderer(languages).game(), packaged, language);
            } else if (shape.game()) {
                GameDrawing.text(renderer(languages).game(), packaged, language);
            } else {
                renderer(languages).documents().preview(packaged, languages, language);
            }
        } catch (final RuntimeException undrawable) {
            throw new RequestRefused(
                    422, ANSWER.draftUndrawable(declaration.id(), String.valueOf(undrawable.getMessage())));
        }
        return new DocumentPreview(
                declaration.namespace(),
                declaration.name(),
                draft.language(),
                DocumentPreview.shownOf(shape),
                draft.document());
    }

    private static DocumentDraft draftOf(final Context ctx) {
        final DocumentDraft draft;
        try {
            draft = Json.decode(ctx.body(), DocumentDraft.class);
        } catch (final RuntimeException malformed) {
            throw new RequestRefused(400, ANSWER.notJson());
        }
        if (draft == null || draft.declaration() == null || draft.document() == null || draft.language() == null) {
            throw new RequestRefused(400, ANSWER.empty());
        }
        return draft;
    }

    /**
     * {@code PUT /api/documents/{namespace}/{name}} stores the document in the body over the packaged one.
     * A document the check refuses is a 400 that writes nothing. The bot edits its managed messages at once.
     *
     * @return the document's {@code namespace/name}
     */
    public String save(final Context ctx, final Actor actor) {
        final Documents.Packaged packaged = packagedOf(ctx);
        final DocumentDeclaration declaration = packaged.declaration();
        final TextRevisions.DocumentSave parsed = TextRevisions.parseDocumentSave(ctx);
        final Document document = parsed.document();
        final String expectedRevision = EditorialRevision.require(parsed.revision());
        check(declaration, document);
        final boolean saved;
        try {
            saved = store.change(
                    new DocumentStore.StoredDocument(
                            declaration.namespace(), declaration.name(), document, packaged.hash()),
                    actor,
                    current -> TextRevisions.ofDocument(current).equals(expectedRevision));
        } catch (final IllegalArgumentException missing) {
            throw new RequestRefused(
                    400, ANSWER.documentRefused(declaration.id(), String.valueOf(missing.getMessage())));
        }
        if (!saved) {
            throw new RequestRefused(409, ANSWER.documentChanged(declaration.namespace(), declaration.name()));
        }
        ctx.json(documents());
        return declaration.id();
    }

    /**
     * Refuses a document with a 400 unless it is one the packaged document of that name could be saved as.
     * An admin's announcement is checked so, against the document a new one starts from.
     */
    public void check(final String namespace, final String name, final Document document) {
        final Shipped shipped = shipped().get(namespace + "/" + name);
        if (shipped == null) {
            throw new RequestRefused(404, ANSWER.noDocument(namespace, name));
        }
        check(shipped.packaged().declaration(), document);
    }

    private void check(final DocumentDeclaration declaration, final Document document) {
        final Renderer renderer = renderer(languages());
        final List<DocumentCheck.Problem> errors;
        try {
            errors = DocumentCheck.check(declaration, document, MessageCheck.Mode.OVERRIDE, renderer::blocks).stream()
                    .filter(DocumentCheck.Problem::error)
                    .toList();
        } catch (final RuntimeException unreadable) {
            throw new RequestRefused(
                    400, ANSWER.documentRefused(declaration.id(), String.valueOf(unreadable.getMessage())));
        }
        if (!errors.isEmpty()) {
            throw RequestRefused.withProblems(
                    400,
                    ANSWER.documentRefused(declaration.id(), errors.getFirst().text()),
                    errors);
        }
    }

    /**
     * {@code DELETE /api/documents/{namespace}/{name}} removes the admin's document, so the packaged one is live again.
     *
     * @return the document's {@code namespace/name}
     */
    public String reset(final Context ctx, final Actor actor) {
        final DocumentDeclaration declaration = packagedOf(ctx).declaration();
        final String expected = EditorialRevision.require(ctx);
        if (!store.remove(
                declaration.namespace(),
                declaration.name(),
                actor,
                current -> TextRevisions.ofDocument(current).equals(expected))) {
            throw new RequestRefused(409, ANSWER.documentChanged(declaration.namespace(), declaration.name()));
        }
        ctx.json(documents());
        return declaration.id();
    }

    /**
     * {@code GET /api/documents/{namespace}/{name}/versions} answers every save of the document, newest first.
     * A version is restored by saving its document, or by {@link #reset} where it has none.
     */
    public void versions(final Context ctx) {
        final Documents.Packaged packaged = packagedOf(ctx);
        final DocumentDeclaration declaration = packaged.declaration();
        final Renderer activeRenderer = renderer(languages());
        ctx.json(store.versions(declaration.namespace(), declaration.name()).stream()
                .map(version -> {
                    final DocumentStore.StoredDocument saved = version.document();
                    return new DocumentVersion(
                            version.id(),
                            saved == null
                                    ? null
                                    : DocumentMerge.merge(
                                                    packaged,
                                                    saved.document(),
                                                    saved.replaced(),
                                                    activeRenderer::blocks)
                                            .document(),
                            version.actor(),
                            version.saved());
                })
                .toList());
    }

    /**
     * {@code POST /api/document-images} stores the PNG, JPEG, GIF or WebP image in the body.
     * It reads the type from the first bytes, not from the request header.
     */
    public void upload(final Context ctx, final Actor actor) {
        final byte[] bytes;
        try {
            bytes = ctx.bodyAsBytes();
        } catch (final HttpResponseException refused) {
            // Javalin stops reading past the limit with a bare 413 of its own.
            if (refused.getStatus() != HttpStatus.CONTENT_TOO_LARGE.getCode()) {
                throw refused;
            }
            throw new RequestRefused(413, ANSWER.imageTooLarge(IMAGE_MEBIBYTES));
        }
        final String type = ImageTypes.of(bytes).orElseThrow(() -> new RequestRefused(400, ANSWER.imageRefused()));
        final long id = store.upload(type, bytes, actor);
        ctx.json(new Uploaded(id, DocumentStore.Image.SCHEME + id));
    }

    private Documents.Packaged packagedOf(final Context ctx) {
        final String namespace = ctx.pathParam("namespace");
        final String name = ctx.pathParam("name");
        final Shipped shipped = shipped().get(namespace + "/" + name);
        if (shipped == null) {
            throw new RequestRefused(404, ANSWER.noDocument(namespace, name));
        }
        return shipped.packaged();
    }

    /** {@code GET /api/document-images/{id}} answers a stored image. */
    public void image(final Context ctx) {
        final long id = ctx.pathParamAsClass("id", Long.class).get();
        final DocumentStore.Image image = store.image(id).orElseThrow(NotFoundResponse::new);
        ctx.header("Cache-Control", "private, max-age=31536000, immutable");
        ctx.header("X-Content-Type-Options", "nosniff");
        ctx.contentType(image.mediaType());
        ctx.result(image.bytes());
    }

    /** Returns a drawer of the game document {@code namespace/name} in one plain line, blank for one not shipped. */
    public Function<Map<String, Object>, String> plainLine(final String namespace, final String name) {
        return plainLine(namespace, name, Locales.DEFAULT, false);
    }

    /**
     * Returns a drawer of the game document {@code namespace/name} for exact {@code locale} with no English fallback.
     * Returns blank when not shipped or when the matching line carries no text in {@code locale}.
     */
    public Function<Map<String, Object>, String> plainLineExact(
            final String namespace, final String name, final Locale locale) {
        return plainLine(namespace, name, locale, true);
    }

    private Function<Map<String, Object>, String> plainLine(
            final String namespace, final String name, final Locale locale, final boolean exact) {
        final Shipped shipped = shipped().get(namespace + "/" + name);
        if (shipped == null) {
            return values -> "";
        }
        final Documents.Packaged own = shipped.packaged();
        final Renderer drawing = renderer(languages());
        final Document document = store.documents(List.of(namespace)).stream()
                .filter(stored -> stored.name().equals(name))
                .findFirst()
                .map(stored -> DocumentMerge.merge(own, stored.document(), stored.replaced(), drawing::blocks)
                        .document())
                .orElse(own.document());
        final Documents.Packaged applied = new Documents.Packaged(own.declaration(), document);
        return values -> {
            final GameDocument rendered = new GameDocument(drawing.game(), applied, Viewer.of(locale), values);
            return exact ? rendered.plainLineExact() : rendered.plainLine();
        };
    }

    /** Returns the revision of the blocks and network settings that affect previews. */
    public String renderingRevision() {
        final Renderer current = renderer(languages());
        return PackagedTexts.hash(List.of(
                TextRevisions.ofOverrides(current.blocks()),
                Json.encode(current.adminBlocks()),
                Json.encode(current.languages().stream().map(Locales::tag).toList()),
                current.environment().revision()));
    }

    /** Draws the announcement in each approved channel language from a single renderer snapshot. */
    public eu.nordtal.season.database.announce.AnnouncementBook.DeliveryDraft freezeAnnouncement(
            final Document document, final List<String> targetLanguages) {
        final DocumentView base = findDocument("discord", "announcement")
                .orElseThrow(() -> new NotFoundResponse("The announcement template is unavailable."));
        final Renderer drawing = renderer(languages());
        final Map<String, String> payloads = new LinkedHashMap<>();
        for (final String language : targetLanguages) {
            final DocumentDrawing rendered = draw(base.declaration(), document, language, drawing);
            final List<DocumentCheck.Problem> errors = rendered.problems().stream()
                    .filter(DocumentCheck.Problem::error)
                    .toList();
            if (!errors.isEmpty()) {
                throw RequestRefused.withProblems(
                        400,
                        ANSWER.documentRefused(
                                base.declaration().id(), errors.getFirst().text()),
                        errors);
            }
            payloads.put(language, Objects.requireNonNull(rendered.discord()).toString());
        }
        return new eu.nordtal.season.database.announce.AnnouncementBook.DeliveryDraft(
                deliverySource(base, document, drawing), payloads);
    }

    /** Returns the current revision of the template and every rendering dependency used by this announcement. */
    public String announcementSource(final Document document) {
        return findDocument("discord", "announcement")
                .map(base -> deliverySource(base, document, renderer(languages())))
                .orElse("");
    }

    private static String deliverySource(final DocumentView base, final Document document, final Renderer drawing) {
        return PackagedTexts.hash(List.of(
                base.revision(),
                Json.encode(base.declaration()),
                Json.encode(base.packaged()),
                Json.encode(ContentDependencies.blockSources(document, drawing)),
                drawing.environment().revision(),
                Json.encode(drawing.languages().stream().map(Locales::tag).toList())));
    }

    /** Resolves building blocks and environment values in a plain-text template for {@code locale}. */
    public String plainText(final Locale locale, final String text) {
        if (!text.contains("{")) {
            return text;
        }
        return renderer(languages()).messages().formatPlain(Viewer.of(locale), text, "npc");
    }

    /** Returns the network's languages, the default first. */
    List<Locale> languages() {
        return MessagesApi.languages(settings).stream().map(Locales::parse).toList();
    }

    /**
     * Returns the renderers of drafts in {@code languages} with the stored building blocks and live network globals.
     * It returns the last ones again while languages, blocks and network environment settings stay unchanged.
     */
    Renderer renderer(final List<Locale> languages) {
        final List<MessageOverride> blocks = overrides.overrides(Messages.BLOCKS);
        final List<AdminBlock> custom = adminBlocks.blocks();
        final EnvironmentKey env = environmentKey();
        final Renderer last = renderer;
        if (last != null
                && last.languages().equals(languages)
                && last.blocks().equals(blocks)
                && last.adminBlocks().equals(custom)
                && last.environment().equals(env)) {
            return last;
        }
        final Renderer made = renderer(languages, blocks, custom, env);
        renderer = made;
        return made;
    }

    private EnvironmentKey environmentKey() {
        return EnvironmentKey.of(
                currentSeason(), currentLanguageAndTime(), Map.copyOf(Colours.current(settings, SettingStore.NETWORK)));
    }

    private SeasonSpec currentSeason() {
        try {
            return DatabaseSettings.current(settings, SettingStore.NETWORK, NetworkSettings.SEASON);
        } catch (final SettingsException unreadable) {
            return Specs.createDefault(SeasonSpec.class);
        }
    }

    private LanguageAndTimeSpec currentLanguageAndTime() {
        try {
            return DatabaseSettings.current(settings, SettingStore.NETWORK, NetworkSettings.LANGUAGE_AND_TIME);
        } catch (final SettingsException unreadable) {
            return Specs.createDefault(LanguageAndTimeSpec.class);
        }
    }

    /** Returns renderers of drafts in {@code languages} with the admins' block texts and custom blocks. */
    static Renderer renderer(final List<Locale> languages, final List<MessageOverride> blocks) {
        return renderer(languages, blocks, List.of());
    }

    static Renderer renderer(
            final List<Locale> languages, final List<MessageOverride> blocks, final List<AdminBlock> custom) {
        return renderer(languages, blocks, custom, EnvironmentKey.DEFAULTS);
    }

    static Renderer renderer(
            final List<Locale> languages,
            final List<MessageOverride> blocks,
            final List<AdminBlock> custom,
            final EnvironmentKey env) {
        final Messages messages = Messages.load(
                        DocumentsApi.class.getClassLoader(), DocumentRenderer.BUNDLES, languages.toArray(Locale[]::new))
                .within(env.toMessageEnvironment());
        messages.override(blocks);
        messages.adminBlocks(custom);
        return new Renderer(
                languages,
                List.copyOf(blocks),
                List.copyOf(custom),
                env,
                messages,
                new DocumentRenderer(DiscordRenderer.of(messages)),
                MessageRenderer.of(messages));
    }

    /** Snapshot of the network environment settings that invalidate the cached renderer. */
    static final class EnvironmentKey {

        static final EnvironmentKey DEFAULTS =
                of(Specs.createDefault(SeasonSpec.class), Specs.createDefault(LanguageAndTimeSpec.class), Map.of());

        private final int seasonNumber;
        private final String seasonName;
        private final String serverAddress;
        private final String discordInvite;
        private final ZoneId zone;
        private final Map<Tone, String> colours;
        private final MessageEnvironment environment;

        private EnvironmentKey(
                final SeasonSpec season, final LanguageAndTimeSpec languageAndTime, final Map<Tone, String> colours) {
            this.seasonNumber = season.number();
            this.seasonName = season.name();
            this.serverAddress = season.serverAddress();
            this.discordInvite = season.discordInvite();
            this.zone = NetworkSettings.zone(languageAndTime);
            this.colours = Map.copyOf(colours);
            final Palette palette = tone -> this.colours.getOrDefault(tone, tone.hex());
            this.environment = NetworkSettings.environment("steward", season, languageAndTime, palette);
        }

        static EnvironmentKey of(
                final SeasonSpec season, final LanguageAndTimeSpec languageAndTime, final Map<Tone, String> colours) {
            return new EnvironmentKey(season, languageAndTime, colours);
        }

        String revision() {
            return PackagedTexts.hash(List.of(
                    Integer.toString(seasonNumber),
                    seasonName,
                    serverAddress,
                    discordInvite,
                    zone.getId(),
                    Json.encode(new TreeMap<>(colours))));
        }

        MessageEnvironment toMessageEnvironment() {
            return environment;
        }

        @Override
        public boolean equals(final Object other) {
            if (!(other instanceof EnvironmentKey that)) {
                return false;
            }
            return seasonNumber == that.seasonNumber
                    && seasonName.equals(that.seasonName)
                    && serverAddress.equals(that.serverAddress)
                    && discordInvite.equals(that.discordInvite)
                    && zone.equals(that.zone)
                    && colours.equals(that.colours);
        }

        @Override
        public int hashCode() {
            return Objects.hash(seasonNumber, seasonName, serverAddress, discordInvite, zone, colours);
        }
    }

    /**
     * @param blocks      the admins' texts of the block bundles that {@code messages} holds
     * @param adminBlocks the admin-defined building blocks loaded into {@code messages}
     * @param environment the network globals, zone and palette snapshot held by {@code messages}
     * @param game        the game's renderer, which draws a menu
     */
    record Renderer(
            List<Locale> languages,
            List<MessageOverride> blocks,
            List<AdminBlock> adminBlocks,
            EnvironmentKey environment,
            Messages messages,
            DocumentRenderer documents,
            MessageRenderer game) {

        /** Returns the building blocks of a language tag. */
        Filling.Blocks blocks(final String language) {
            return messages.blocks(Locales.parse(language));
        }
    }

    /** A packaged document with the services whose jars ship it; the first jar's document wins. */
    private record Shipped(Documents.Packaged packaged, List<String> services) {}

    /** Every document the jars ship, by {@code namespace/name}. */
    private Map<String, Shipped> shipped() {
        final PackagedCatalog.Snapshot snapshot = catalog.snapshot();
        final Map<String, Shipped> shipped = new LinkedHashMap<>();
        for (final AgentWire.BundleRef location : snapshot.refs()) {
            final var bundle = snapshot.bundle(location);
            if (bundle == null) {
                continue;
            }
            for (final JsonObject json : bundle.documents()) {
                final DocumentDeclaration declaration =
                        Json.decode(json.get("declaration").toString(), DocumentDeclaration.class);
                final List<String> services = shipped.computeIfAbsent(
                                declaration.id(),
                                id -> new Shipped(
                                        new Documents.Packaged(
                                                declaration,
                                                Document.decode(
                                                        json.get("document").toString())),
                                        new ArrayList<>()))
                        .services();
                if (!services.contains(location.service())) {
                    services.add(location.service());
                }
            }
        }
        return shipped;
    }

    /** Returns every document as {@code list} answers them. */
    DocumentList documents() {
        final Map<String, Shipped> shipped = shipped();
        final Map<String, DocumentStore.StoredDocument> written = new LinkedHashMap<>();
        store.documents(shipped.values().stream()
                        .map(each -> each.packaged().declaration().namespace())
                        .distinct()
                        .toList())
                .forEach(document -> written.put(document.namespace() + "/" + document.name(), document));
        final List<String> networkLanguages = MessagesApi.languages(settings);
        final Renderer activeRenderer =
                renderer(networkLanguages.stream().map(Locales::parse).toList());
        final List<DocumentView> views = new ArrayList<>();
        shipped.forEach((id, each) -> views.add(viewOf(each, written.get(id), networkLanguages, activeRenderer)));
        return new DocumentList(views, Value.withExampleValues(DocumentDeclaration.globals()), networkLanguages);
    }

    /** Returns one packaged/overridden document without building the entire catalog, or empty when absent. */
    public Optional<DocumentView> findDocument(final String namespace, final String name) {
        final Shipped each = shipped().get(namespace + "/" + name);
        if (each == null) {
            return Optional.empty();
        }
        final DocumentStore.StoredDocument admin = store.documents(List.of(namespace)).stream()
                .filter(stored -> stored.name().equals(name))
                .findFirst()
                .orElse(null);
        final List<String> networkLanguages = MessagesApi.languages(settings);
        final Renderer activeRenderer =
                renderer(networkLanguages.stream().map(Locales::parse).toList());
        return Optional.of(viewOf(each, admin, networkLanguages, activeRenderer));
    }

    private static DocumentView viewOf(
            final Shipped each,
            final DocumentStore.@Nullable StoredDocument admin,
            final List<String> networkLanguages,
            final Renderer activeRenderer) {
        final Documents.Packaged own = each.packaged();
        final DocumentMerge.Merged merged = admin == null
                ? new DocumentMerge.Merged(own.document(), List.of())
                : DocumentMerge.merge(own, admin.document(), admin.replaced(), activeRenderer::blocks);
        final @Nullable Document writtenDocument = admin == null ? null : merged.document();
        final boolean outdated = admin != null && !admin.replaced().equals(own.hash());
        final TranslationStatus status = TranslationStatus.ofDocument(
                own.declaration(), own.document(), writtenDocument, merged.adaptations(), networkLanguages);
        return new DocumentView(
                own.declaration().withExampleValues(),
                Value.withExampleValues(own.declaration().slotLabels()),
                List.copyOf(each.services()),
                own.declaration().shape().game(),
                own.document(),
                own.hash(),
                writtenDocument,
                outdated,
                merged.adaptations(),
                status,
                TextRevisions.ofDocument(admin));
    }

    /** Returns the global placeholders every document can name, with example values. */
    public Map<String, Value> globals() {
        return Value.withExampleValues(DocumentDeclaration.globals());
    }

    /** Returns the network's configured language tags, default language first. */
    public List<String> networkLanguages() {
        return MessagesApi.languages(settings);
    }
}
