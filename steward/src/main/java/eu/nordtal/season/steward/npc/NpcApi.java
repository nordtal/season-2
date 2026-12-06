package eu.nordtal.season.steward.npc;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.database.PackSaveReceipt;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.npc.Dialogue;
import eu.nordtal.season.database.npc.Npc;
import eu.nordtal.season.database.npc.NpcArtwork;
import eu.nordtal.season.database.npc.NpcMenu;
import eu.nordtal.season.database.npc.NpcMenuStore;
import eu.nordtal.season.database.npc.NpcSkin;
import eu.nordtal.season.database.npc.NpcStore;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.steward.EditorialRevision;
import eu.nordtal.season.steward.EditorialWrites;
import eu.nordtal.season.steward.auth.DiscordAuth;
import eu.nordtal.season.steward.auth.Gate;
import eu.nordtal.season.steward.journal.Journaled;
import eu.nordtal.season.steward.journal.Journaling;
import eu.nordtal.season.steward.journal.Unjournaled;
import eu.nordtal.season.steward.pack.PackWatch;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.config.JavalinConfig;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

/**
 * The API behind Steward's NPC editor: NPCs, versions, menus, the length check, skins, portraits and the preview.
 * An editor holds its draft itself; one publication writes the whole NPC as its next version, and the game follows it
 * through {@code nordtal_npc}.
 */
@Slf4j
public final class NpcApi {

    /** The longest name, as the table holds it. */
    static final int NAME = 32;

    /** The longest item key, as the table holds it. */
    static final int ITEM = 128;

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();

    private final NpcStore store;
    private final NpcMenuStore menus;
    private final NpcSkinSource skins;
    private final Function<Context, DiscordAuth.Account> accounts;
    private final Previewer previewer;
    private final Messages texts;
    private final BiFunction<Locale, String, String> textResolver;
    private final Function<String, @Nullable String> actorNames;
    private final Supplier<Optional<Set<String>>> smpItems;

    /** Sends a checked draft to the admin's own player and answers with the request to follow. */
    @FunctionalInterface
    public interface Previewer {
        void show(Context ctx, Npc npc, String language);
    }

    public NpcApi(
            final NpcStore store,
            final NpcMenuStore menus,
            final NpcSkinSource skins,
            final Function<Context, DiscordAuth.Account> accounts,
            final Previewer previewer,
            final Messages texts,
            final BiFunction<Locale, String, String> textResolver,
            final Function<String, @Nullable String> actorNames,
            final Supplier<Optional<Set<String>>> smpItems) {
        this.store = store;
        this.menus = menus;
        this.skins = skins;
        this.accounts = accounts;
        this.previewer = previewer;
        this.texts = texts;
        this.textResolver = Objects.requireNonNull(textResolver, "textResolver");
        this.actorNames = Objects.requireNonNull(actorNames, "actorNames");
        this.smpItems = smpItems;
    }

    /** An NPC as published, its version number, and optional pack save attribution on writes. */
    public record NpcView(Npc npc, int version, @Nullable PackWatch packWatch) {

        public NpcView(final Npc npc, final int version) {
            this(npc, version, null);
        }
    }

    /** A publication: the whole NPC, and the version its editor read, 0 for a new NPC. */
    public record NpcPublication(Npc npc, @Nullable Integer version) {}

    /**
     * One version, numbered from 1 for the first.
     * {@code npc} is null for a removal, and for a version kept before whole NPCs were, which holds only the dialogue.
     */
    public record NpcVersion(
            int number,
            @Nullable Npc npc,
            @Nullable Dialogue dialogue,
            boolean removal,
            Actor actor,
            Instant saved,
            @Nullable String actorName) {}

    /** A skin as stored: its id for the NPC's {@code skin}, its arm shape and where the editor reads its PNG. */
    public record NpcSkinUploaded(UUID id, NpcSkin.SkinModel model, String address) {}

    /** A portrait picture as stored: its id for the NPC's {@code artwork} and where the editor reads its PNG. */
    public record NpcArtworkUploaded(UUID id, String address) {}

    /** The account whose current skin is copied, by its name or UUID. */
    public record NpcSkinCopy(String player) {}

    /** A draft to play on the admin's own player, in {@code language}, {@code en} or {@code de}. */
    public record NpcPreview(Npc npc, String language) {}

    /** {@code GET /api/npcs}: every NPC, the one changed longest ago first. */
    public void list(final Context ctx) {
        // Versions before NPCs: a publication in between then ends in a refused next edit, not a lost one.
        final Map<UUID, Integer> versions = store.published();
        ctx.json(store.npcs().stream()
                .map(npc -> new NpcView(npc, versions.getOrDefault(npc.id(), 0)))
                .toList());
    }

    /** {@code GET /api/npcs/{id}}: one NPC as published. */
    public void read(final Context ctx) {
        ctx.json(view(id(ctx)));
    }

    /** {@code PUT /api/npcs/{id}}: publishes the whole NPC as its next version, unless it changed since it was read. */
    public void publish(final Context ctx) {
        final NpcPublication publication = body(ctx, NpcPublication.class);
        if (publication == null || publication.npc() == null) {
            throw new BadRequestResponse("a publication sends the NPC and the version it read");
        }
        final UUID id = id(ctx);
        if (!id.equals(publication.npc().id())) {
            throw new BadRequestResponse("the NPC's id differs from the one in the path");
        }
        final Npc npc = checked(publication.npc());
        final @Nullable Integer supplied = publication.version();
        final int version = supplied == null ? Math.toIntExact(EditorialRevision.number(ctx)) : supplied;
        final Optional<PackSaveReceipt> receipt =
                store.publishWithReceipt(npc, accounts.apply(ctx).actor(), version);
        if (receipt.isEmpty()) {
            throw new RequestRefused(409, ANSWER.npcChanged(npc.name().en()), "NPC_CHANGED", false);
        }
        Journaling.line(ctx, null, null);
        log.info("npc published: npc={} version={}", id, version + 1);
        ctx.json(view(id, PackWatch.of(receipt.get())));
    }

    /** {@code POST /api/npcs/{id}/duplicate}: publishes a copy of an existing NPC under a new id. */
    public void duplicate(final Context ctx) {
        final Npc source = found(id(ctx));
        final UUID copyId = UUID.randomUUID();
        final Npc copy = new Npc(
                        copyId,
                        new Dialogue.Words(
                                copyName(source.name().en(), " (Copy)"),
                                copyName(source.name().de(), " (Kopie)")),
                        source.place(),
                        source.pose(),
                        source.pitch(),
                        source.equipment(),
                        source.dialogue())
                .withSkin(
                        source.skin() == null ? null : store.skin(source.skin()).orElse(null))
                .withLook(source.plate(), source.artwork());
        final List<MessageRef> refs = new ArrayList<>();
        final List<Dialogue.Problem> problems = new ArrayList<>();
        checkEquipment(copy, refs, problems);
        refuseProblems(refs, problems);
        final Optional<PackSaveReceipt> receipt =
                store.publishWithReceipt(copy, accounts.apply(ctx).actor(), 0);
        if (receipt.isEmpty()) {
            throw new IllegalStateException("fresh copy id collided: " + copyId);
        }
        Journaling.line(ctx, null, null);
        log.info("npc duplicated: source={} copy={}", source.id(), copyId);
        ctx.status(201).json(view(copyId, PackWatch.of(receipt.get())));
    }

    private static String copyName(final String name, final String suffix) {
        final String trimmed = name.strip();
        final int maxBase = Math.max(0, NAME - suffix.length());
        final String base =
                trimmed.length() > maxBase ? trimmed.substring(0, maxBase).stripTrailing() : trimmed;
        return base + suffix;
    }

    /** {@code DELETE /api/npcs/{id}}: removes the NPC from the game, keeping its versions. */
    public void remove(final Context ctx) {
        final UUID id = id(ctx);
        final Npc npc = found(id);
        final Optional<PackSaveReceipt> receipt = store.removeWithReceipt(
                id, accounts.apply(ctx).actor(), Math.toIntExact(EditorialRevision.number(ctx)));
        if (receipt.isEmpty()) {
            throw new RequestRefused(409, ANSWER.npcChanged(npc.name().en()), "NPC_CHANGED", false);
        }
        ctx.header("X-Pack-Save-Xid", receipt.get().saveXid());
        if (receipt.get().observedPublicationId() != null) {
            ctx.header(
                    "X-Pack-Observed-Publication-Id",
                    String.valueOf(receipt.get().observedPublicationId()));
        }
        if (receipt.get().observedSha1() != null) {
            ctx.header("X-Pack-Observed-Sha1", receipt.get().observedSha1());
        }
        Journaling.line(ctx, null, null);
        ctx.status(204);
    }

    /** {@code GET /api/npcs/{id}/versions}: every publication and removal, the newest first. */
    public void versions(final Context ctx) {
        final List<NpcStore.Version> versions = store.versions(id(ctx));
        final Map<String, @Nullable String> resolvedNames = new java.util.HashMap<>();
        final List<NpcVersion> numbered = new ArrayList<>();
        for (int at = 0; at < versions.size(); at++) {
            final NpcStore.Version version = versions.get(at);
            final @Nullable String actorName;
            if (version.actor().kind() == Actor.Kind.PERSON && version.actor().id() != null) {
                final String personId = version.actor().id();
                actorName = resolvedNames.computeIfAbsent(personId, actorNames);
            } else {
                actorName = null;
            }
            numbered.add(new NpcVersion(
                    versions.size() - at,
                    version.npc(),
                    version.dialogue(),
                    version.dialogue() == null,
                    version.actor(),
                    version.saved(),
                    actorName));
        }
        ctx.json(numbered);
    }

    /** {@code GET /api/npc-menus}: the menus a dialogue may open, by key, with the game's hint in both languages. */
    public void menus(final Context ctx) {
        ctx.json(menus.menus());
    }

    /** {@code POST /api/npc-text/measure}: measures each text as the panel draws it. */
    public void measure(final Context ctx) {
        final NpcTextMeasure.Request[] texts = body(ctx, NpcTextMeasure.Request[].class);
        if (texts == null || texts.length > NpcTextMeasure.MOST) {
            throw new BadRequestResponse("a measurement sends a list of at most " + NpcTextMeasure.MOST + " texts");
        }
        try {
            ctx.json(Arrays.stream(texts)
                    .map(request -> NpcTextMeasure.measure(request, textResolver))
                    .toList());
        } catch (final IllegalArgumentException invalid) {
            throw new BadRequestResponse(String.valueOf(invalid.getMessage()));
        }
    }

    /** {@code POST /api/npc-preview}: plays the draft on the admin's own player, on the SMP, without publishing. */
    public void preview(final Context ctx) {
        final NpcPreview preview = body(ctx, NpcPreview.class);
        if (preview == null || preview.npc() == null || preview.language() == null) {
            throw new BadRequestResponse("a preview sends the NPC and a language");
        }
        final String language = preview.language().toLowerCase(Locale.ROOT);
        if (!language.equals("en") && !language.equals("de")) {
            throw new BadRequestResponse("a preview plays in en or de");
        }
        final Npc npc = checked(preview.npc());
        previewer.show(ctx, npc, language);
    }

    /** {@code POST /api/npc-skins?model=CLASSIC|SLIM}: stores an uploaded 64 by 64 PNG as a skin. */
    public void upload(final Context ctx) {
        final String asked = ctx.queryParam("model");
        final NpcSkin.SkinModel model;
        try {
            model = asked == null ? NpcSkin.SkinModel.CLASSIC : NpcSkin.SkinModel.valueOf(asked);
        } catch (final IllegalArgumentException unknown) {
            throw new BadRequestResponse("a skin's model is CLASSIC or SLIM");
        }
        final NpcSkin skin;
        try {
            skin = skins.uploaded(ctx.bodyAsBytes(), model);
        } catch (final NpcSkinSource.NotASkin | IOException refused) {
            throw new RequestRefused(400, ANSWER.skinRefused(), "SKIN_REFUSED", false);
        }
        stored(ctx, skin);
    }

    /** {@code POST /api/npc-skins/copy}: stores the current skin of a Minecraft account as a skin of its own. */
    public void copy(final Context ctx) {
        final NpcSkinCopy copy = body(ctx, NpcSkinCopy.class);
        if (copy == null || copy.player() == null || copy.player().isBlank()) {
            throw new BadRequestResponse("a copy names the account by its name or UUID");
        }
        final NpcSkin skin;
        try {
            skin = skins.copy(copy.player());
        } catch (final NpcSkinSource.NoSkin none) {
            throw new RequestRefused(422, ANSWER.noSkinToCopy(copy.player().strip()), "NO_SKIN_TO_COPY", false);
        } catch (final NpcSkinSource.UnknownPlayer unknown) {
            throw new RequestRefused(
                    404, ANSWER.noMinecraftAccount(copy.player().strip()), "NO_MINECRAFT_ACCOUNT", false);
        } catch (final IOException unavailable) {
            log.warn("npc skin not copied: player={} cause={}", copy.player(), unavailable.getMessage());
            throw new RequestRefused(502, ANSWER.skinUnavailable(copy.player().strip()), "SKIN_UNAVAILABLE", false);
        }
        stored(ctx, skin);
    }

    /** {@code GET /api/npc-skins/{id}}: the PNG of a skin, which never changes. */
    public void skin(final Context ctx) {
        final NpcSkin skin =
                store.skin(id(ctx)).orElseThrow(() -> new RequestRefused(404, ANSWER.noSkin(), "NO_SKIN", false));
        ctx.header("Cache-Control", "private, max-age=31536000, immutable");
        ctx.contentType("image/png");
        ctx.result(Base64.getDecoder().decode(skin.png()));
    }

    /** {@code POST /api/npc-artworks}: stores an uploaded square PNG as a portrait picture. */
    public void uploadArtwork(final Context ctx) {
        final NpcArtwork artwork;
        try {
            artwork = NpcArtworks.uploaded(ctx.bodyAsBytes());
        } catch (final NpcArtworks.NotAnArtwork refused) {
            throw new RequestRefused(
                    400, ANSWER.artworkRefused(NpcArtworks.SMALLEST, NpcArtworks.LARGEST), "ARTWORK_REFUSED", false);
        }
        store.upload(artwork, accounts.apply(ctx).actor());
        ctx.status(201).json(new NpcArtworkUploaded(artwork.id(), "/api/npc-artworks/" + artwork.id()));
    }

    /** {@code GET /api/npc-artworks/{id}}: the PNG of a portrait picture, which never changes. */
    public void artwork(final Context ctx) {
        final NpcArtwork artwork = store.artwork(id(ctx))
                .orElseThrow(() -> new RequestRefused(404, ANSWER.noArtwork(), "NO_ARTWORK", false));
        ctx.header("Cache-Control", "private, max-age=31536000, immutable");
        ctx.contentType("image/png");
        ctx.result(Base64.getDecoder().decode(artwork.png()));
    }

    public void register(final JavalinConfig cfg, final EditorialWrites editorial) {
        cfg.routes.get("/api/npcs", this::list, Gate.KEY_HELD);
        cfg.routes.get("/api/npcs/{id}", this::read, Gate.KEY_HELD);
        cfg.routes.put(
                "/api/npcs/{id}", editorial.lock(this::publish), Gate.KEY_HELD, Journaled.as(JournalAction.SAVE_NPC));
        cfg.routes.post(
                "/api/npcs/{id}/duplicate",
                editorial.lock(this::duplicate),
                Gate.KEY_HELD,
                Journaled.as(JournalAction.SAVE_NPC));
        cfg.routes.delete(
                "/api/npcs/{id}", editorial.lock(this::remove), Gate.KEY_HELD, Journaled.as(JournalAction.REMOVE_NPC));
        cfg.routes.get("/api/npcs/{id}/versions", this::versions, Gate.KEY_HELD);
        cfg.routes.get("/api/npc-menus", this::menus, Gate.KEY_HELD);
        cfg.routes.post("/api/npc-text/measure", this::measure, Gate.KEY_HELD, Unjournaled.SHOWN_TO_ONESELF);
        cfg.routes.post("/api/npc-preview", this::preview, Gate.KEY_HELD, Unjournaled.SHOWN_TO_ONESELF);
        cfg.routes.post("/api/npc-skins", this::upload, Gate.KEY_HELD, Unjournaled.SHOWN_ONCE_SAVED);
        cfg.routes.post("/api/npc-skins/copy", this::copy, Gate.KEY_HELD, Unjournaled.SHOWN_ONCE_SAVED);
        cfg.routes.get("/api/npc-skins/{id}", this::skin, Gate.KEY_HELD);
        cfg.routes.post("/api/npc-artworks", this::uploadArtwork, Gate.KEY_HELD, Unjournaled.SHOWN_ONCE_SAVED);
        cfg.routes.get("/api/npc-artworks/{id}", this::artwork, Gate.KEY_HELD);
    }

    private void stored(final Context ctx, final NpcSkin skin) {
        store.upload(skin, accounts.apply(ctx).actor());
        ctx.status(201).json(new NpcSkinUploaded(skin.id(), skin.model(), "/api/npc-skins/" + skin.id()));
    }

    /** Returns the draft with its skin's model as stored, or refuses it with every structured problem. */
    private Npc checked(final Npc draft) {
        final List<MessageRef> refs = new ArrayList<>();
        final List<Dialogue.Problem> problems = new ArrayList<>();
        final String en = draft.name().en().strip();
        final String de = draft.name().de().strip();
        checkIdentity(draft, en, de, refs, problems);
        checkDialogueAndAssets(draft, refs, problems);
        final Optional<NpcSkin> skin =
                draft.skin() == null ? Optional.empty() : store.skin(Objects.requireNonNull(draft.skin()));
        if (draft.skin() != null && skin.isEmpty()) {
            addProblem(refs, problems, null, "skin", ANSWER.noSkin());
        }
        refuseProblems(refs, problems);
        return new Npc(
                        draft.id(),
                        new Dialogue.Words(en, de),
                        draft.place(),
                        draft.pose(),
                        draft.pitch(),
                        draft.equipment(),
                        draft.dialogue())
                .withSkin(skin.orElse(null))
                .withLook(draft.plate(), draft.artwork());
    }

    private void checkIdentity(
            final Npc draft,
            final String en,
            final String de,
            final List<MessageRef> refs,
            final List<Dialogue.Problem> problems) {
        if (en.isEmpty() || de.isEmpty()) {
            if (en.isEmpty()) {
                addProblem(refs, problems, null, "name.en", ANSWER.npcNameMissing());
            }
            if (de.isEmpty()) {
                addProblem(refs, problems, null, "name.de", ANSWER.npcNameMissing());
            }
        } else if (en.length() > NAME || de.length() > NAME) {
            if (en.length() > NAME) {
                addProblem(refs, problems, null, "name.en", ANSWER.npcNameLong(NAME));
            }
            if (de.length() > NAME) {
                addProblem(refs, problems, null, "name.de", ANSWER.npcNameLong(NAME));
            }
        }
        final Npc.Place place = draft.place();
        if (place.world().isBlank() || place.world().length() > 64) {
            addProblem(refs, problems, null, "place.world", ANSWER.npcNoPlace());
        } else if (!Double.isFinite(place.x())
                || !Double.isFinite(place.y())
                || !Double.isFinite(place.z())
                || !Float.isFinite(place.yaw())
                || place.yaw() < -180
                || place.yaw() > 180) {
            addProblem(refs, problems, null, "place", ANSWER.npcPlaceRefused());
        }
        if (!(draft.pitch() >= 0.5f && draft.pitch() <= 2f)) {
            addProblem(refs, problems, null, "pitch", ANSWER.npcPitchRange());
        }
    }

    private void checkDialogueAndAssets(
            final Npc draft, final List<MessageRef> refs, final List<Dialogue.Problem> problems) {
        checkEquipment(draft, refs, problems);
        final Set<String> offered = menus.menus().stream().map(NpcMenu::key).collect(Collectors.toSet());
        for (final Dialogue.Problem problem : draft.dialogue().structuredProblems(offered)) {
            addProblem(
                    refs, problems, problem.stepIndex(), problem.field(), ANSWER.npcDialogueRefused(problem.message()));
        }
        for (final Dialogue.Problem problem : NpcTextMeasure.pageHeightProblems(draft.dialogue(), textResolver, null)) {
            addProblem(
                    refs, problems, problem.stepIndex(), problem.field(), ANSWER.npcDialogueRefused(problem.message()));
        }
        final UUID artwork = draft.artwork();
        if (artwork != null && store.artwork(artwork).isEmpty()) {
            addProblem(refs, problems, null, "artwork", ANSWER.noArtwork());
        }
    }

    private void addProblem(
            final List<MessageRef> refs,
            final List<Dialogue.Problem> problems,
            final @Nullable Integer stepIndex,
            final String field,
            final MessageRef ref) {
        refs.add(ref);
        problems.add(new Dialogue.Problem(stepIndex, field, texts.format(Locales.DEFAULT, ref)));
    }

    private static void refuseProblems(final List<MessageRef> refs, final List<Dialogue.Problem> problems) {
        if (!problems.isEmpty()) {
            throw RequestRefused.withStructuredProblems(400, refs.getFirst(), "NPC_REFUSED", problems);
        }
    }

    private void checkEquipment(final Npc npc, final List<MessageRef> refs, final List<Dialogue.Problem> problems) {
        final Optional<Set<String>> catalogue =
                npc.equipment().values().stream().anyMatch(item -> item.data().isEmpty())
                        ? smpItems.get()
                        : Optional.empty();
        npc.equipment().forEach((slot, item) -> {
            if (!readable(item, catalogue)) {
                addProblem(refs, problems, null, "equipment." + slot, ANSWER.npcItemUnreadable(slot));
            }
        });
    }

    private static boolean readable(final Npc.Equipment item, final Optional<Set<String>> catalogue) {
        if (item.item().isBlank() || item.item().length() > ITEM) {
            return false;
        }
        if (item.data().isEmpty()) {
            final String key = item.item().toLowerCase(Locale.ROOT);
            final String qualified = key.contains(":") ? key : "minecraft:" + key;
            return catalogue.isEmpty() || catalogue.get().contains(qualified);
        }
        try {
            Base64.getDecoder().decode(item.data());
            return true;
        } catch (final IllegalArgumentException malformed) {
            return false;
        }
    }

    /** Reads the version before the NPC, for the reason {@link #list} gives. */
    private NpcView view(final UUID id) {
        return view(id, null);
    }

    private NpcView view(final UUID id, final @Nullable PackWatch packWatch) {
        final int version = store.published(id);
        return new NpcView(found(id), version, packWatch);
    }

    private Npc found(final UUID id) {
        return store.npc(id).orElseThrow(() -> new RequestRefused(404, ANSWER.noNpc(), "NO_NPC", false));
    }

    private static UUID id(final Context ctx) {
        try {
            return UUID.fromString(ctx.pathParam("id"));
        } catch (final IllegalArgumentException malformed) {
            throw new BadRequestResponse("an id is a UUID");
        }
    }

    private static <T> @Nullable T body(final Context ctx, final Class<T> type) {
        try {
            return Json.decode(ctx.body(), type);
        } catch (final RuntimeException malformed) {
            throw new RequestRefused(400, ANSWER.notJson());
        }
    }
}
