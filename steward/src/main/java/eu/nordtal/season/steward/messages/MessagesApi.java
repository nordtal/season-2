package eu.nordtal.season.steward.messages;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.database.inbox.MessagePreview;
import eu.nordtal.season.database.message.MessageOverrideStore;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.internalapi.agent.AgentClient;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.MessageArg;
import eu.nordtal.season.internalapi.agent.MessageEntry;
import eu.nordtal.season.messages.MessageJson;
import eu.nordtal.season.messages.MessageOverride;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.messages.PackagedTexts;
import eu.nordtal.season.messages.Tone;
import eu.nordtal.season.messages.context.Contexts;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.messages.spec.Display;
import eu.nordtal.season.messages.spec.MessageSchema;
import eu.nordtal.season.messages.text.Declaration;
import eu.nordtal.season.messages.text.Filling;
import eu.nordtal.season.messages.text.MessageCheck;
import eu.nordtal.season.messages.text.MessageSyntaxException;
import eu.nordtal.season.messages.text.MessageText;
import eu.nordtal.season.messages.value.Kind;
import eu.nordtal.season.settings.Colours;
import eu.nordtal.season.settings.DatabaseSettings;
import eu.nordtal.season.settings.SettingsException;
import eu.nordtal.season.settings.network.NetworkSettings;
import eu.nordtal.season.steward.settings.Reloading;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** The routes for the message bundles. steward-agent reads the packaged texts, and overrides are database rows. */
public final class MessagesApi {

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();

    /** Steward's own interface texts stay static resources in code and leave Translations. */
    private static final String STEWARD_BUNDLE = MessageSchema.bundle(StewardTexts.class);

    /** A lowercase language tag. */
    private static final Pattern LANGUAGE = Pattern.compile("[a-z]{2,3}(-[a-z0-9]+)*");

    private final AgentClient agent;
    private final MessageOverrideStore overrides;
    private final SettingStore settings;
    private final DocumentsApi documents;

    /**
     * @param settings  the store of the network's languages and each service's colours
     * @param documents the documents that a change of a building block draws anew
     */
    public MessagesApi(
            final AgentClient agent,
            final MessageOverrideStore overrides,
            final SettingStore settings,
            final DocumentsApi documents) {
        this.agent = agent;
        this.overrides = overrides;
        this.settings = settings;
        this.documents = documents;
    }

    /** {@code GET /api/messages} answers every text of every bundle with its packaged text and its override. */
    public void list(final Context ctx) {
        ctx.json(texts(layered(union())));
    }

    /** Returns every text of every bundle as {@code list} answers them. */
    List<Text> current() {
        return texts(layered(union())).texts();
    }

    /**
     * {@code PUT /api/messages} writes the override of each named language as rows, and a {@code null} resets one.
     * A validator error is a 400 that writes nothing.
     *
     * @return the bundles a row was written for, in the order the body names them
     */
    public List<String> save(final Context ctx, final Actor actor) {
        final List<Change> changes = changesOf(bodyOf(ctx.body()));
        final List<Found> union = union();
        final Map<String, MessageEntry> entries = new HashMap<>();
        union.forEach(found -> entries.put(idOf(found.entry()), found.entry()));
        final DocumentsApi.Renderer activeRenderer = documents.renderer(documents.languages());
        final List<Warning> warnings = new ArrayList<>();
        for (final Change change : changes) {
            final MessageEntry entry = entries.get(change.bundle() + "/" + change.key());
            if (entry == null) {
                throw new RequestRefused(400, ANSWER.noMessage(change.bundle(), change.key()));
            }
            for (final String text : change.texts()) {
                for (final MessageCheck.Problem problem :
                        OverrideCheck.problems(entry, text, activeRenderer.blocks(change.language()))) {
                    if (problem.error()) {
                        throw new RequestRefused(
                                400,
                                ANSWER.overrideRefused(
                                        entry.key(), change.language(), MessageCheck.english(problem.text())));
                    }
                    warnings.add(new Warning(entry.bundle(), entry.key(), change.language(), problem.text()));
                }
            }
        }
        refuseBroken(affected(changes, entries, union));
        final Set<String> written = new LinkedHashSet<>();
        for (final Change change : changes) {
            final MessageEntry entry =
                    Objects.requireNonNull(entries.get(change.bundle() + "/" + change.key()), change.key());
            overrides.change(
                    entry.bundle(),
                    change.key(),
                    change.language(),
                    change.texts(),
                    entry.packaged(change.language()),
                    actor);
            written.add(entry.bundle());
        }
        ctx.json(new Saved(
                texts(layered(union)),
                warnings,
                Reloading.applied(StewardTexts.TEXTS.steward().said().message())));
        return List.copyOf(written);
    }

    /**
     * {@code POST /api/message-changes} answers each text and document that names a building block the body changes.
     * Each one is answered before and after the change, with what the change breaks in it. It changes nothing.
     */
    public void blockChanges(final Context ctx) {
        final List<Found> union = union();
        final Map<String, MessageEntry> entries = new HashMap<>();
        union.forEach(found -> entries.put(idOf(found.entry()), found.entry()));
        final List<Change> changes = changesOf(bodyOf(ctx.body()));
        for (final Change change : changes) {
            if (!entries.containsKey(change.bundle() + "/" + change.key())) {
                throw new RequestRefused(400, ANSWER.noMessage(change.bundle(), change.key()));
            }
        }
        ctx.json(affected(changes, entries, union));
    }

    /** Refuses a change of a building block that breaks a text or a document that names it. */
    private static void refuseBroken(final BlockChanges affected) {
        for (final BlockText text : affected.texts()) {
            if (!text.breaks().isEmpty()) {
                throw new RequestRefused(
                        400,
                        ANSWER.blockRefused(
                                text.bundle() + "/" + text.key(),
                                "its text in "
                                        + Locales.parse(text.language()).getDisplayLanguage(Locale.ENGLISH)
                                        + ": "
                                        + MessageCheck.english(text.breaks().getFirst())));
            }
        }
        for (final DocumentsApi.BlockChange document : affected.documents()) {
            final List<String> breaks = document.breaks();
            if (!breaks.isEmpty()) {
                throw new RequestRefused(
                        400, ANSWER.blockRefused(document.declaration().id(), breaks.getFirst()));
            }
        }
    }

    /** Returns each text and document naming a changed block, directly or through another, before and after. */
    private BlockChanges affected(
            final List<Change> changes, final Map<String, MessageEntry> entries, final List<Found> union) {
        final List<Change> blocks = changes.stream()
                .filter(change -> Messages.BLOCKS.contains(change.bundle()))
                .toList();
        if (blocks.isEmpty()) {
            return new BlockChanges(List.of(), List.of());
        }
        final Set<String> changed = blocks.stream().map(Change::key).collect(Collectors.toCollection(TreeSet::new));
        final List<Locale> languages = documents.languages();
        final DocumentsApi.Renderer before = documents.renderer(languages);
        final List<MessageOverride> rows = rows(blocks, entries, before.blocks());
        final DocumentsApi.Renderer after = DocumentsApi.renderer(languages, rows, before.adminBlocks());
        final Set<String> keys = naming(changed, List.of(before, after));
        final List<BlockText> texts = new ArrayList<>();
        for (final Found found : layered(union)) {
            final MessageEntry entry = found.entry();
            if (!entry.described() || (changed.contains(entry.key()) && Messages.BLOCKS.contains(entry.bundle()))) {
                continue;
            }
            final Declaration declaration = OverrideCheck.declaration(entry);
            for (final Locale locale : languages) {
                final String language = Locales.tag(locale);
                final List<String> current = entry.overrides().getOrDefault(language, entry.packaged(language));
                for (final String version : current) {
                    final MessageText parsed;
                    try {
                        parsed = MessageText.parse(version, declaration.markup());
                    } catch (final MessageSyntaxException unreadable) {
                        continue;
                    }
                    if (parsed.blocks().stream().noneMatch(keys::contains)) {
                        continue;
                    }
                    final Filling.Blocks was = before.blocks(language);
                    final Filling.Blocks will = after.blocks(language);
                    final Set<MessageRef> had = errors(version, declaration, was);
                    texts.add(new BlockText(
                            entry.bundle(),
                            entry.key(),
                            language,
                            MessageCheck.shown(parsed, declaration, was),
                            MessageCheck.shown(parsed, declaration, will),
                            errors(version, declaration, will).stream()
                                    .filter(error -> !had.contains(error))
                                    .toList()));
                }
            }
        }
        return new BlockChanges(texts, documents.blockChanges(keys, after));
    }

    /** Returns the block rows after {@code blocks}: their own rows and the stored rows they do not replace. */
    private static List<MessageOverride> rows(
            final List<Change> blocks, final Map<String, MessageEntry> entries, final List<MessageOverride> stored) {
        final Set<String> replaced = new HashSet<>();
        final List<MessageOverride> rows = new ArrayList<>();
        for (final Change change : blocks) {
            replaced.add(change.bundle() + "/" + change.key() + "/" + change.language());
            final List<String> packaged = Objects.requireNonNull(entries.get(change.bundle() + "/" + change.key()))
                    .packaged(change.language());
            for (int variant = 0; variant < change.texts().size(); variant++) {
                rows.add(new MessageOverride(
                        change.bundle(),
                        change.key(),
                        change.language(),
                        variant,
                        change.texts().get(variant),
                        packaged.isEmpty() ? null : PackagedTexts.hash(packaged)));
            }
        }
        stored.stream()
                .filter(row -> !replaced.contains(row.bundle() + "/" + row.key() + "/" + row.language()))
                .forEach(rows::add);
        return rows;
    }

    private static Set<MessageRef> errors(
            final String text, final Declaration declaration, final Filling.Blocks blocks) {
        return MessageCheck.check(text, declaration, MessageCheck.Mode.OVERRIDE, blocks).stream()
                .filter(MessageCheck.Problem::error)
                .map(MessageCheck.Problem::text)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** Returns {@code changed} with every building block that names one of them, in any language of any renderer. */
    private static Set<String> naming(final Set<String> changed, final List<DocumentsApi.Renderer> renderers) {
        final Set<String> keys = new TreeSet<>(changed);
        boolean grew = true;
        while (grew) {
            grew = false;
            for (final String key : Messages.blocks().keySet()) {
                if (!keys.contains(key) && renderers.stream().anyMatch(renderer -> names(renderer, key, keys))) {
                    keys.add(key);
                    grew = true;
                }
            }
        }
        return keys;
    }

    private static boolean names(final DocumentsApi.Renderer renderer, final String key, final Set<String> keys) {
        return renderer.languages().stream().anyMatch(language -> {
            final Filling.@Nullable Block block =
                    renderer.messages().blocks(language).block(key);
            return block != null && block.text().blocks().stream().anyMatch(keys::contains);
        });
    }

    /**
     * What a change of building blocks reaches.
     *
     * @param texts     each text in each language that names a changed block
     * @param documents each document in each language that names a changed block
     */
    public record BlockChanges(List<BlockText> texts, List<DocumentsApi.BlockChange> documents) {}

    /**
     * A text in one language that names a changed building block, as it shows with every value at its example.
     *
     * @param breaks the validator errors that the change adds, as messages of the {@code check} bundle
     */
    public record BlockText(
            String bundle, String key, String language, String before, String after, List<MessageRef> breaks) {}

    /** {@code GET /api/message-check?bundle=&key=&text=} answers the validator's errors and warnings for a text. */
    public void check(final Context ctx) {
        final String key = ctx.queryParamAsClass("key", String.class).get();
        final String text = ctx.queryParamAsClass("text", String.class).get();
        final MessageEntry entry =
                entryOf(locate(ctx.queryParamAsClass("bundle", String.class).get()), key);
        ctx.json(OverrideCheck.problems(
                entry, text, documents.renderer(documents.languages()).blocks(Locales.DEFAULT_TAG)));
    }

    /**
     * {@code POST /api/message-preview} renders a text for the place {@code shown} with {@code values}.
     * It uses the palette of {@code service}, else the network's. It refuses a text the validator refuses and a place
     * no preview reaches.
     */
    public MessagePreview preview(final Context ctx) {
        final JsonObject body = bodyOf(ctx.body());
        final String key = textOf(body, "key");
        final String language = textOf(body, "language");
        final String text = textOf(body, "text");
        if (!LANGUAGE.matcher(language).matches()) {
            throw new BadRequestResponse("A language is a lowercase tag like \"en\", not " + language + ".");
        }
        final AgentWire.BundleRef location = locate(textOf(body, "bundle"));
        final MessageEntry entry = entryOf(location, key);
        final Optional<MessageCheck.Problem> broken =
                OverrideCheck.problems(
                                entry,
                                text,
                                documents.renderer(documents.languages()).blocks(language))
                        .stream()
                        .filter(MessageCheck.Problem::error)
                        .findFirst();
        if (broken.isPresent()) {
            throw new RequestRefused(
                    400,
                    ANSWER.previewRefused(
                            key, language, MessageCheck.english(broken.get().text())));
        }
        final String place = textOf(body, "shown");
        final Display shown = previewable(entry).stream()
                .filter(display -> display.name().equals(place))
                .findFirst()
                .orElseThrow(() -> new RequestRefused(400, ANSWER.noPreview(key)));
        final JsonElement values = body.get("values");
        final JsonElement service = body.get("service");
        return new MessagePreview(
                key,
                language,
                text,
                shown,
                service != null && service.isJsonPrimitive() ? service.getAsString() : SettingStore.NETWORK,
                givenOf(entry, values != null && values.isJsonObject() ? values.getAsJsonObject() : new JsonObject()));
    }

    /** Returns the value given for each placeholder of the key's own, as typed. The recipient reads it. */
    private static Map<String, String> givenOf(final MessageEntry entry, final JsonObject values) {
        final Map<String, String> given = new LinkedHashMap<>();
        for (final MessageArg arg : entry.args()) {
            final JsonElement value = values.get(arg.name());
            if (!arg.action() && !arg.global() && value != null && value.isJsonPrimitive()) {
                given.put(arg.name(), value.getAsString());
            }
        }
        return given;
    }

    /** Returns the places of a key that a preview reaches, in schema order, without the Steward surface. */
    static List<Display> previewable(final MessageEntry entry) {
        return entry.shown().stream()
                .map(Display::valueOf)
                .filter(display -> display.surface() != Display.Surface.STEWARD)
                .toList();
    }

    /**
     * {@code GET /api/message-syntax} answers the tones with their default colours.
     * It also answers the kinds with their sorted styles.
     */
    public void syntax(final Context ctx) {
        final Map<String, String> tones = new LinkedHashMap<>();
        for (final Tone tone : Tone.values()) {
            tones.put(tone.tag(), tone.hex());
        }
        final Map<String, List<String>> kinds = new LinkedHashMap<>();
        for (final Kind kind : Kind.values()) {
            kinds.put(kind.token(), kind.styles().stream().sorted().toList());
        }
        ctx.json(new Syntax(tones, kinds));
    }

    /**
     * {@code GET /api/message-fallbacks} answers every override that is stale or has a validator error.
     * Processes show the packaged text for these.
     */
    public void fallbacks(final Context ctx) {
        final List<Fallback> found = new ArrayList<>();
        final Map<String, MessageEntry> entries = new HashMap<>();
        union().forEach(text -> entries.put(idOf(text.entry()), text.entry()));
        final Set<String> bundles =
                entries.values().stream().map(MessageEntry::bundle).collect(Collectors.toSet());
        final Map<String, List<MessageOverride>> sets = new LinkedHashMap<>();
        for (final MessageOverride row : overrides.overrides(bundles)) {
            sets.computeIfAbsent(row.bundle() + "/" + row.key() + "/" + row.language(), ignored -> new ArrayList<>())
                    .add(row);
        }
        final Map<String, List<String>> originals = overrides.originals(bundles);
        final DocumentsApi.Renderer activeRenderer = documents.renderer(documents.languages());
        sets.forEach((name, rows) -> {
            final MessageOverride first = rows.getFirst();
            final MessageEntry entry = entries.get(first.bundle() + "/" + first.key());
            if (entry == null) {
                return;
            }
            final Fallback fallback = fallbackOf(
                    entry, first.language(), rows, originals.get(name), activeRenderer.blocks(first.language()));
            if (fallback != null) {
                found.add(fallback);
            }
        });
        ctx.json(found);
    }

    private static @Nullable Fallback fallbackOf(
            final MessageEntry entry,
            final String language,
            final List<MessageOverride> rows,
            final @Nullable List<String> original,
            final Filling.Blocks blocks) {
        final List<String> texts = rows.stream().map(MessageOverride::text).toList();
        final List<String> packaged = entry.packaged(language);
        final boolean stale = rows.getFirst().staleOver(packaged);
        final List<MessageRef> problems = new ArrayList<>();
        for (final String text : texts) {
            for (final MessageCheck.Problem problem : OverrideCheck.problems(entry, text, blocks)) {
                if (problem.error()) {
                    problems.add(problem.text());
                }
            }
        }
        if (!stale && problems.isEmpty()) {
            return null;
        }
        return new Fallback(
                entry.bundle(),
                entry.key(),
                language,
                stale ? FallbackReason.STALE : FallbackReason.REFUSED,
                texts,
                original,
                packaged,
                problems);
    }

    /** Returns each key once, read from the first jar that has it, with every service whose jar has it. */
    private List<Found> union() {
        final Map<String, Found> byId = new LinkedHashMap<>();
        for (final AgentWire.BundleRef location : agent.bundles()) {
            for (final MessageEntry raw :
                    agent.bundle(location.service(), location.module()).entries()) {
                if (STEWARD_BUNDLE.equals(raw.bundle())) {
                    continue;
                }
                final MessageEntry entry = raw.args().stream().anyMatch(MessageArg::global)
                        ? raw.withArgs(
                                raw.args().stream().filter(arg -> !arg.global()).toList())
                        : raw;
                final Found found = byId.computeIfAbsent(
                        idOf(entry), id -> new Found(entry, location, new ArrayList<>(), Map.of()));
                if (!found.services().contains(location.service())) {
                    found.services().add(location.service());
                }
            }
        }
        return List.copyOf(byId.values());
    }

    private List<Found> layered(final List<Found> union) {
        final Set<String> bundles =
                union.stream().map(found -> found.entry().bundle()).collect(Collectors.toSet());
        final List<MessageOverride> storedRows = overrides.overrides(bundles);
        final Map<String, Map<String, TreeMap<Integer, MessageOverride>>> stored = new HashMap<>();
        for (final MessageOverride row : storedRows) {
            stored.computeIfAbsent(row.bundle() + "/" + row.key(), ignored -> new HashMap<>())
                    .computeIfAbsent(row.language(), ignored -> new TreeMap<>())
                    .put(row.variant(), row);
        }
        return union.stream()
                .map(found -> {
                    final Map<String, List<String>> languages = new HashMap<>();
                    final Map<String, List<MessageOverride>> rows = new HashMap<>();
                    stored.getOrDefault(idOf(found.entry()), Map.of()).forEach((language, variants) -> {
                        final List<MessageOverride> ordered = List.copyOf(variants.values());
                        rows.put(language, ordered);
                        languages.put(
                                language,
                                ordered.stream().map(MessageOverride::text).toList());
                    });
                    return new Found(found.entry().withOverrides(languages), found.location(), found.services(), rows);
                })
                .toList();
    }

    private static String idOf(final MessageEntry entry) {
        return entry.bundle() + "/" + entry.key();
    }

    /** One key as {@link #union} finds it, with its first jar, services and stored override rows. */
    private record Found(
            MessageEntry entry,
            AgentWire.BundleRef location,
            List<String> services,
            Map<String, List<MessageOverride>> rows) {}

    private AgentWire.BundleRef locate(final String asked) {
        return agent.bundles().stream()
                .filter(location -> identityOf(location).equals(asked))
                .findFirst()
                .orElseThrow(() -> new RequestRefused(404, ANSWER.noBundle(asked)));
    }

    /** Returns the key from the bundle's jar and refuses an undeclared or static Steward key. */
    private MessageEntry entryOf(final AgentWire.BundleRef location, final String key) {
        return agent.bundle(location.service(), location.module()).entries().stream()
                .filter(candidate -> !STEWARD_BUNDLE.equals(candidate.bundle())
                        && candidate.key().equals(key))
                .findFirst()
                .orElseThrow(() -> new RequestRefused(400, ANSWER.noMessage(identityOf(location), key)));
    }

    /** Returns {@code <service>/<module>}, or {@code <service>} without a module. */
    private static String identityOf(final AgentWire.BundleRef location) {
        return location.module().isEmpty() ? location.service() : location.service() + "/" + location.module();
    }

    /**
     * The answer to {@code list}.
     *
     * @param globals   the global placeholders every message can name, sent once at the top level
     * @param languages the network's languages, the default first
     * @param colours   each tone's colour by tag, for each service that shows a text
     * @param places    every place a text can be shown with its surface
     * @param uses      each building block with the texts and documents that name it themselves
     */
    public record Texts(
            List<Text> texts,
            List<MessageArg> globals,
            List<String> languages,
            Map<String, Map<String, String>> colours,
            Map<String, Display.Surface> places,
            Map<String, BlockUses> uses) {}

    /**
     * What names one building block itself.
     *
     * @param texts     each text as {@code <bundle>/<key>}
     * @param documents each document's id
     */
    public record BlockUses(List<String> texts, List<String> documents) {}

    /**
     * One key of one bundle.
     *
     * @param path     the jar as {@code <service>/<module>}
     * @param services every service whose jar has the key and that draws one of its places, as {@link TextServices}
     *                 says
     * @param previews each place a preview reaches with its target, in schema order
     * @param status   per-item and per-language status metadata
     */
    public record Text(
            MessageEntry entry,
            String path,
            List<String> services,
            Map<String, PreviewTarget> previews,
            TranslationStatus status) {}

    public enum PreviewTarget {
        /** The linked player of the admin, on the game server the roster has them on. */
        GAME,
        /** A direct message from the bot. */
        DISCORD;

        /** Returns the target of a preview shown as {@code shown}. */
        public static PreviewTarget of(final Display shown) {
            return shown.surface() == Display.Surface.DISCORD ? DISCORD : GAME;
        }
    }

    /**
     * The answer to {@code save}.
     *
     * @param warnings the validator warnings, which do not block the save
     */
    public record Saved(Texts texts, List<Warning> warnings, Reloading reload) {}

    /**
     * One validator warning for a saved text.
     *
     * @param text a message of the {@code check} bundle
     */
    public record Warning(String bundle, String key, String language, MessageRef text) {}

    /**
     * The answer to {@code syntax}.
     *
     * @param tones every tone's tag with its colour
     * @param kinds every value kind's token with its sorted styles
     */
    public record Syntax(Map<String, String> tones, Map<String, List<String>> kinds) {}

    /** The reason a process shows the packaged text instead of an override. */
    public enum FallbackReason {
        /** A release changed the packaged texts that the override was written over. */
        STALE,
        /** The validator refuses the override. */
        REFUSED
    }

    /**
     * An override that processes do not show.
     *
     * @param override the override's variants, in order
     * @param original the packaged texts the override was written over, or {@code null}
     * @param packaged the packaged texts of the jar
     * @param problems the validator errors as messages of the {@code check} bundle, empty for a stale override
     */
    public record Fallback(
            String bundle,
            String key,
            String language,
            FallbackReason reason,
            List<String> override,
            @Nullable List<String> original,
            List<String> packaged,
            List<MessageRef> problems) {}

    private Texts texts(final List<Found> union) {
        final List<String> networkLanguages = languages(settings);
        final Map<String, List<String>> expectedLanguages = TranslationStatus.bundleLanguages(
                union.stream().map(Found::entry).toList(), networkLanguages);
        final Map<String, Map<String, String>> colours = new TreeMap<>();
        final List<Text> texts = new ArrayList<>(union.size());
        final DocumentsApi.Renderer activeRenderer = documents.renderer(documents.languages());
        for (final Found found : union) {
            final Map<String, PreviewTarget> places = new LinkedHashMap<>();
            previewable(found.entry()).forEach(place -> places.put(place.name(), PreviewTarget.of(place)));
            final List<String> services = TextServices.showing(
                    found.services(), found.entry().bundle(), found.entry().shown());
            final TranslationStatus status = TranslationStatus.ofMessage(
                    found.entry(),
                    expectedLanguages.getOrDefault(found.entry().bundle(), List.of("en")),
                    found.rows(),
                    activeRenderer::blocks);
            texts.add(new Text(found.entry(), identityOf(found.location()), services, places, status));
            services.forEach(service -> colours.computeIfAbsent(service, this::coloursOf));
        }
        final Map<String, Display.Surface> places = new LinkedHashMap<>();
        for (final Display place : Display.values()) {
            places.put(place.name(), place.surface());
        }
        return new Texts(texts, globalArgs(), networkLanguages, colours, places, uses(union));
    }

    /** Returns the global placeholders once, in {@link Contexts#GLOBAL_ROLES} order, with typed examples. */
    static List<MessageArg> globalArgs() {
        final List<MessageArg> globals = new ArrayList<>();
        for (final String role : Contexts.GLOBAL_ROLES) {
            final Class<?> type = Objects.requireNonNull(Contexts.GLOBALS.get(role), role);
            final String contextType = Contexts.type(type);
            for (final Contexts.Attribute attribute : Contexts.attributes(type)) {
                final Object typed = attribute.kind().typedExample(attribute.example(), false);
                globals.add(new MessageArg(
                        role + "." + attribute.name(),
                        attribute.kind().token(),
                        contextType,
                        true,
                        attribute.example(),
                        false,
                        null,
                        typed == null ? null : MessageJson.typed(typed)));
            }
        }
        return List.copyOf(globals);
    }

    /** Returns each building block with the texts and documents that name it themselves, as {@code Texts.uses}. */
    private Map<String, BlockUses> uses(final List<Found> union) {
        final Map<String, Set<String>> texts = new TreeMap<>();
        final Map<String, Set<String>> named = new TreeMap<>();
        for (final Found found : union) {
            final MessageEntry entry = found.entry();
            if (Messages.BLOCKS.contains(entry.bundle())) {
                texts.putIfAbsent(entry.key(), new TreeSet<>());
                named.putIfAbsent(entry.key(), new TreeSet<>());
            }
        }
        for (final Found found : union) {
            final MessageEntry entry = found.entry();
            final boolean markup =
                    entry.described() && OverrideCheck.declaration(entry).markup();
            final Set<String> languages = new TreeSet<>(entry.overrides().keySet());
            languages.addAll(entry.texts().keySet());
            for (final String language : languages) {
                for (final String version : entry.overrides().getOrDefault(language, entry.packaged(language))) {
                    try {
                        for (final String block :
                                MessageText.parse(version, markup).blocks()) {
                            final Set<String> uses = texts.get(block);
                            if (uses != null) {
                                uses.add(entry.bundle() + "/" + entry.key());
                            }
                        }
                    } catch (final MessageSyntaxException unreadable) {
                        // The check reports it.
                    }
                }
            }
        }
        for (final DocumentsApi.DocumentView view : documents.documents().documents()) {
            final Document document = Objects.requireNonNullElse(view.written(), view.packaged());
            for (final String block : DocumentsApi.blocksOf(document)) {
                final Set<String> uses = named.get(block);
                if (uses != null) {
                    uses.add(view.declaration().id());
                }
            }
        }
        final Map<String, BlockUses> uses = new TreeMap<>();
        texts.forEach((key, users) -> uses.put(key, new BlockUses(List.copyOf(users), List.copyOf(named.get(key)))));
        return uses;
    }

    /** Returns the network's languages, the default first, and the defaults when the settings cannot be read. */
    static List<String> languages(final SettingStore store) {
        try {
            return NetworkSettings.languages(
                            DatabaseSettings.current(store, SettingStore.NETWORK, NetworkSettings.LANGUAGE_AND_TIME))
                    .tags();
        } catch (final SettingsException unreadable) {
            return NetworkSettings.defaultLanguages().tags();
        }
    }

    /** Returns each tone's colour by tag, with the {@code colours} settings of {@code service} applied. */
    private Map<String, String> coloursOf(final String service) {
        final Map<String, String> colours = new LinkedHashMap<>();
        for (final Tone tone : Tone.values()) {
            colours.put(tone.tag(), tone.hex());
        }
        Colours.current(settings, service).forEach((tone, hex) -> colours.put(tone.tag(), hex));
        return colours;
    }

    /** The variants of one language for one key of one bundle. No variants reset it to the packaged texts. */
    private record Change(String bundle, String key, String language, List<String> texts) {}

    private static JsonObject bodyOf(final String body) {
        try {
            return Json.tree(body == null ? "" : body).getAsJsonObject();
        } catch (final JsonSyntaxException | IllegalStateException | IllegalArgumentException e) {
            throw new BadRequestResponse("The body has to be a JSON object.");
        }
    }

    /** Returns the body field {@code field}, which must be a text. */
    private static String textOf(final JsonObject body, final String field) {
        final JsonElement value = body.get(field);
        if (value == null
                || !value.isJsonPrimitive()
                || !value.getAsJsonPrimitive().isString()) {
            throw new BadRequestResponse("`" + field + "` has to be a text.");
        }
        return value.getAsString();
    }

    /** Returns the changes in body order, read from bundle to key to language to variants. */
    private static List<Change> changesOf(final JsonObject body) {
        final JsonElement changes = body.get("changes");
        if (changes == null || !changes.isJsonObject()) {
            throw new BadRequestResponse(
                    "`changes` has to be an object of bundle to key to {\"<language>\": [variants]},"
                            + " where null resets that language.");
        }
        final List<Change> all = new ArrayList<>();
        for (final Map.Entry<String, JsonElement> bundle :
                changes.getAsJsonObject().entrySet()) {
            if (!bundle.getValue().isJsonObject()) {
                throw new BadRequestResponse(bundle.getKey() + " has to be an object of key to its languages.");
            }
            for (final Map.Entry<String, JsonElement> change :
                    bundle.getValue().getAsJsonObject().entrySet()) {
                if (!change.getValue().isJsonObject()) {
                    throw new BadRequestResponse(change.getKey()
                            + " has to be an object of language to its variants, like {\"en\": [\"...\"]}.");
                }
                for (final Map.Entry<String, JsonElement> text :
                        change.getValue().getAsJsonObject().entrySet()) {
                    if (!LANGUAGE.matcher(text.getKey()).matches()) {
                        throw new BadRequestResponse(
                                "A language is a lowercase tag like \"en\", not " + text.getKey() + ".");
                    }
                    all.add(new Change(
                            bundle.getKey(),
                            change.getKey(),
                            text.getKey(),
                            variantsOf(change.getKey(), text.getValue())));
                }
            }
        }
        if (all.isEmpty()) {
            throw new BadRequestResponse("`changes` is empty - there is nothing to save.");
        }
        return all;
    }

    /** Returns the variants of a language, and none for a {@code null}. */
    private static List<String> variantsOf(final String key, final @Nullable JsonElement value) {
        if (value == null || value.isJsonNull()) {
            return List.of();
        }
        if (!value.isJsonArray() || value.getAsJsonArray().isEmpty()) {
            throw new BadRequestResponse(key + " has to name each language's variants as a list of texts, or null.");
        }
        final List<String> variants = new ArrayList<>();
        for (final JsonElement variant : value.getAsJsonArray()) {
            if (!variant.isJsonPrimitive() || !variant.getAsJsonPrimitive().isString()) {
                throw new BadRequestResponse(key + " has a variant that is not a text.");
            }
            variants.add(variant.getAsString());
        }
        return variants;
    }
}
