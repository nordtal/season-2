package eu.nordtal.season.steward.game;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.id.PlayerId;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.database.JournalDetail;
import eu.nordtal.season.database.audit.AuditLine;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.inbox.AreaShape;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.inbox.DocumentPreview;
import eu.nordtal.season.database.inbox.HungerGamesRequest;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.InboxStatus;
import eu.nordtal.season.database.inbox.MessagePreview;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.database.inbox.Schedule;
import eu.nordtal.season.database.inbox.SmpRequest;
import eu.nordtal.season.database.inbox.SpawnExceptionBlock;
import eu.nordtal.season.database.inbox.TakeInPurpose;
import eu.nordtal.season.database.npc.Npc;
import eu.nordtal.season.database.online.OnlinePlayer;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.internalapi.agent.Topology;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.messages.spec.Display;
import eu.nordtal.season.settings.ProtectedAreasFingerprint;
import eu.nordtal.season.steward.auth.DiscordAuth;
import eu.nordtal.season.steward.data.Data;
import eu.nordtal.season.steward.messages.MessagesApi;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Writes the browser's actions on the game servers as typed requests into the servers' inboxes.
 * A request is named {@code <target>:<id>}, or {@code announce:<id>:<language>} for one announcement line.
 * The bot is a target for the preview of a text or a document, and its access requests are followed here too.
 */
public final class CommandApi {

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();

    private static final Logger log = LoggerFactory.getLogger(CommandApi.class);

    /** The time a request in a server's inbox waits to be picked up before it expires. */
    public static final Duration PATIENCE = Duration.ofMinutes(2);

    /** The time a take-in waits for the SMP to open its window. Once it shows, it waits for the admin's player. */
    public static final Duration TAKE_IN_PATIENCE = Duration.ofMinutes(1);

    private final Data data;

    private final Function<Context, DiscordAuth.Account> accounts;
    private final Supplier<Messages> refusals;

    /** @param refusals the database bundle that words a server's refusal */
    public CommandApi(final Data data, final Function<Context, DiscordAuth.Account> accounts, final Messages refusals) {
        this(data, accounts, () -> Objects.requireNonNull(refusals, "refusals"));
    }

    /** @param refusals live supplier of the database bundle that words a server's refusal */
    public CommandApi(
            final Data data, final Function<Context, DiscordAuth.Account> accounts, final Supplier<Messages> refusals) {
        this.data = data;
        this.accounts = accounts;
        this.refusals = Objects.requireNonNull(refusals, "refusals");
    }

    /** The signed-in admin who asks, as the actor of a journal entry. */
    Actor asker(final Context ctx) {
        return accounts.apply(ctx).actor();
    }

    /** Writes the request to the SMP inbox with a journal line and returns its name. */
    String submit(
            final Context ctx,
            final SmpRequest request,
            final JournalAction action,
            final @Nullable JournalDetail detail) {
        return "smp:" + submit(ctx, data.smp(), request, new Line(action, null, detail));
    }

    /** Writes the request about {@code subject} to the SMP inbox, journaled as about them, and returns its name. */
    String submit(
            final Context ctx,
            final DiscordId subject,
            final SmpRequest request,
            final JournalAction action,
            final JournalDetail detail) {
        return "smp:" + submit(ctx, data.smp(), request, new Line(action, subject, detail));
    }

    /** The journal line of a request, written with the asker as its actor. */
    private record Line(
            JournalAction action,
            @Nullable DiscordId subject,
            @Nullable JournalDetail detail) {}

    /** Writes the request to the Hunger Games inbox with a journal line and returns its name. */
    String submit(
            final Context ctx,
            final HungerGamesRequest request,
            final JournalAction action,
            final @Nullable JournalDetail detail) {
        return "hunger_games:" + submit(ctx, data.hungerGames(), request, new Line(action, null, detail));
    }

    private <P> long submit(final Context ctx, final Inbox<P> inbox, final P request, final Line line) {
        final DiscordAuth.Account who = accounts.apply(ctx);
        final Request<P> asked = inbox.submit(
                request,
                who.actor(),
                Schedule.within(PATIENCE),
                new AuditLine(line.action(), who.actor(), line.subject(), null, line.detail()));
        log.info(
                "request submitted: actor=\"{}\" kind={} request={}",
                who.name(),
                inbox.table().kindOf(request),
                asked.id());
        return asked.id();
    }

    /** Writes the request for an admin's preview of a text and returns its name. */
    public String preview(final Context ctx, final MessagePreview preview) {
        return preview(
                ctx,
                preview.shown(),
                admin -> new BotRequest.PreviewMessage(admin, preview),
                player -> new SmpRequest.PreviewMessage(player, preview),
                player -> new HungerGamesRequest.PreviewMessage(player, preview));
    }

    /** Writes the request for an admin's preview of a drafted document and returns its name. */
    public String preview(final Context ctx, final DocumentPreview preview) {
        return preview(
                ctx,
                preview.shown(),
                admin -> new BotRequest.PreviewDocument(admin, preview),
                player -> new SmpRequest.PreviewDocument(player, preview),
                player -> new HungerGamesRequest.PreviewDocument(player, preview));
    }

    /** Writes the request that sends the admin a rendered announcement test and returns its name. */
    public String preview(final Context ctx, final Announcements.AnnouncementTest test) {
        final DiscordAuth.Account who = accounts.apply(ctx);
        return "bot:"
                + ask(
                        who,
                        data.bot(),
                        new BotRequest.PreviewPayload(
                                DiscordId.of(who.id()),
                                test.language(),
                                test.payload(),
                                test.revision(),
                                test.approval()));
    }

    /**
     * Writes the request for an admin's preview shown at {@code shown} and returns its name.
     * The target is a direct message of the bot or the linked player on their game server. The request has no
     * journal line.
     */
    private String preview(
            final Context ctx,
            final Display shown,
            final Function<DiscordId, BotRequest> bot,
            final Function<PlayerId, SmpRequest> smp,
            final Function<PlayerId, HungerGamesRequest> games) {
        final DiscordAuth.Account who = accounts.apply(ctx);
        final DiscordId admin = DiscordId.of(who.id());
        if (MessagesApi.PreviewTarget.of(shown) == MessagesApi.PreviewTarget.DISCORD) {
            return "bot:" + ask(who, data.bot(), bot.apply(admin));
        }
        final PlayerId player = linked(admin);
        return switch (serverOf(player)) {
            case Topology.SMP -> "smp:" + ask(who, data.smp(), smp.apply(player));
            case Topology.HUNGER_GAMES -> "hunger_games:" + ask(who, data.hungerGames(), games.apply(player));
            default -> throw new RequestRefused(409, ANSWER.previewOffline());
        };
    }

    /** Writes a drafted NPC preview for the admin's linked player on the SMP and returns its request name. */
    public String previewNpc(final Context ctx, final Npc npc, final String language) {
        final DiscordAuth.Account who = accounts.apply(ctx);
        final PlayerId player = linked(DiscordId.of(who.id()));
        if (!serverOf(player).equals(Topology.SMP)) {
            throw new RequestRefused(409, ANSWER.takeInOffline());
        }
        return "smp:" + ask(who, data.smp(), new SmpRequest.PreviewNpc(player, npc, language));
    }

    /** What a take-in asks for: what the item becomes, which the window in the game names. */
    public record TakeIn(TakeInPurpose purpose) {}

    /**
     * Writes the request for an item the admin's player puts in on the SMP and returns its name.
     * It is refused while the player is not there; a request without a body asks for a wheel prize.
     */
    public String takeIn(final Context ctx) {
        final TakeInPurpose purpose = purposeOf(ctx.body());
        final DiscordAuth.Account who = accounts.apply(ctx);
        final PlayerId player = linked(DiscordId.of(who.id()));
        if (!serverOf(player).equals(Topology.SMP)) {
            throw new RequestRefused(409, ANSWER.takeInOffline());
        }
        final SmpRequest request = new SmpRequest.TakeInItem(player, purpose);
        final Request<SmpRequest> asked = data.smp().submit(request, who.actor(), Schedule.within(TAKE_IN_PATIENCE));
        log.info(
                "request submitted: actor=\"{}\" kind={} request={}",
                who.name(),
                data.smp().table().kindOf(request),
                asked.id());
        return "smp:" + asked.id();
    }

    /** What a position take asks for: the block the admin's player looks at, or where the player stands. */
    public record TakePosition(boolean block) {}

    /** Whether the admin's player can run an in-game capture: ready, unlinked, or not on the SMP. */
    public enum Taker {
        READY,
        UNLINKED,
        ELSEWHERE
    }

    /** {@code GET /api/smp/capture}: whether any in-game capture can ask the admin's player, and why not. */
    public record CaptureReadiness(Taker taker) {}

    /** Answers whether the admin's player is linked and on the SMP, shared across all capture modes. */
    public void captureReadiness(final Context ctx) {
        final DiscordId admin = DiscordId.of(accounts.apply(ctx).id());
        final Taker taker = data.access()
                .linkedMinecraftAccount(admin)
                .map(account -> serverOf(PlayerId.of(account)).equals(Topology.SMP) ? Taker.READY : Taker.ELSEWHERE)
                .orElse(Taker.UNLINKED);
        ctx.json(new CaptureReadiness(taker));
    }

    /**
     * Writes the request for the place of the admin's player on the SMP and returns its name.
     * It is refused while the player is not there; the answer carries the world, the coordinates and the facing.
     */
    public String takePosition(final Context ctx) {
        final boolean block = blockOf(ctx.body());
        final DiscordAuth.Account who = accounts.apply(ctx);
        final PlayerId player = linked(DiscordId.of(who.id()));
        if (!serverOf(player).equals(Topology.SMP)) {
            throw new RequestRefused(409, ANSWER.takeInOffline());
        }
        return "smp:" + ask(who, data.smp(), new SmpRequest.TakePosition(player, block));
    }

    /** What Edit in the game asks for: world, heights, shapes, purpose, mode and idempotency key. */
    public record EditAreas(
            String world,
            boolean heights,
            List<AreaShape> shapes,
            @Nullable String purpose,
            @Nullable String mode,
            @Nullable String requestId) {

        /** Convenience constructor defaulting purpose to border and mode to edit. */
        public EditAreas(final String world, final boolean heights, final List<AreaShape> shapes) {
            this(world, heights, shapes, "smp/custom-border/areas", "edit", null);
        }
    }

    /** What a step of the admin's draft asks for: step, name for ADD, draft ID, op ID and expected revision. */
    public record AreaDraft(
            SmpRequest.AreaDraft.Step step,
            @Nullable String name,
            @Nullable String draftId,
            @Nullable String opId,
            @Nullable Long expectedRevision) {

        /** Convenience constructor for steps without protocol metadata. */
        public AreaDraft(final SmpRequest.AreaDraft.Step step, final @Nullable String name) {
            this(step, name, null, null, null);
        }
    }

    /** Writes the request that opens an ID-bound area editor session for the admin's player, and returns its name. */
    public String editAreas(final Context ctx) {
        final EditAreas edit = editAreasOf(ctx.body());
        final DiscordAuth.Account who = accounts.apply(ctx);
        final PlayerId player = onSmp(DiscordId.of(who.id()));
        final String purpose = edit.purpose() == null ? "smp/custom-border/areas" : edit.purpose();
        final String mode = edit.mode() == null ? "edit" : edit.mode();
        return "smp:"
                + ask(
                        who,
                        data.smp(),
                        SmpRequest.AreaDraft.open(
                                player, edit.requestId(), purpose, mode, edit.world(), edit.heights(), edit.shapes()));
    }

    /**
     * Writes the request for a step of the admin's draft and returns its name.
     * The answer carries the protocol status, metadata, revision and shapes after the step.
     */
    public String areaDraft(final Context ctx) {
        final AreaDraft step = areaDraftOf(ctx.body());
        final DiscordAuth.Account who = accounts.apply(ctx);
        final PlayerId player = onSmp(DiscordId.of(who.id()));
        final String name = step.name() == null ? "" : step.name().strip();
        return "smp:"
                + ask(
                        who,
                        data.smp(),
                        SmpRequest.AreaDraft.step(
                                player, step.step(), name, step.draftId(), step.opId(), step.expectedRevision()));
    }

    /** The most shapes and corners a draft carries, far above any border region a world needs. */
    static final int MOST_SHAPES = 64;

    static final int MOST_CORNERS = 512;

    /** Reads what Edit in the game asks for; anything unreadable, mismatched or oversized is refused. */
    static EditAreas editAreasOf(final String body) {
        final EditAreas edit;
        try {
            edit = Json.gson().fromJson(body, EditAreas.class);
        } catch (final RuntimeException unreadable) {
            throw new BadRequestResponse("an area edit names a world and its shapes");
        }
        if (edit == null || edit.world() == null || edit.world().isBlank() || edit.shapes() == null) {
            throw new BadRequestResponse("an area edit names a world and its shapes");
        }
        final String purpose = edit.purpose() == null || edit.purpose().isBlank()
                ? "smp/custom-border/areas"
                : edit.purpose().strip();
        final Boolean expectedHeights = expectedHeightsForPurpose(purpose);
        if (expectedHeights == null) {
            throw new BadRequestResponse("an area edit names a known purpose");
        }
        if (edit.heights() != expectedHeights) {
            throw new BadRequestResponse("area edit heights must match its purpose");
        }
        final String mode = edit.mode() == null || edit.mode().isBlank()
                ? "edit"
                : edit.mode().strip();
        if (!"edit".equals(mode) && !"create".equals(mode)) {
            throw new BadRequestResponse("an area edit mode is edit or create");
        }
        if ("create".equals(mode) && !edit.shapes().isEmpty()) {
            throw new BadRequestResponse("a create-mode area edit starts with no shapes");
        }
        if (edit.shapes().size() > MOST_SHAPES
                || edit.shapes().stream()
                        .anyMatch(shape -> shape == null
                                || shape.name() == null
                                || shape.corners() == null
                                || shape.corners().size() > MOST_CORNERS
                                || shape.corners().stream().anyMatch(Objects::isNull))) {
            throw new BadRequestResponse("an area edit holds at most " + MOST_SHAPES + " shapes of named corners");
        }
        final @Nullable String reqId =
                edit.requestId() == null || edit.requestId().isBlank()
                        ? null
                        : edit.requestId().strip();
        return new EditAreas(edit.world().strip(), edit.heights(), List.copyOf(edit.shapes()), purpose, mode, reqId);
    }

    private static @Nullable Boolean expectedHeightsForPurpose(final String purpose) {
        return switch (purpose) {
            case "smp/custom-border/areas" -> Boolean.FALSE;
            case "smp/spawn/protected-areas", "smp/duels/negotiation-areas", "smp/duels/arenas" -> Boolean.TRUE;
            default -> null;
        };
    }

    /** Reads a step of the admin's draft; anything unreadable is refused. */
    static AreaDraft areaDraftOf(final String body) {
        final AreaDraft step;
        try {
            step = Json.gson().fromJson(body, AreaDraft.class);
        } catch (final RuntimeException unreadable) {
            throw new BadRequestResponse("an area draft step names ADD, READ or CLOSE");
        }
        if (step == null || step.step() == null || step.step() == SmpRequest.AreaDraft.Step.OPEN) {
            throw new BadRequestResponse("an area draft step names ADD, READ or CLOSE");
        }
        if (step.step() == SmpRequest.AreaDraft.Step.ADD
                && (step.name() == null || step.name().isBlank())) {
            throw new BadRequestResponse("a new polygon has a name");
        }
        return step;
    }

    /** What Select in the game asks for on spawn exceptions: initial entries and idempotency key. */
    public record EditSpawnExceptions(
            List<SpawnExceptionBlock> entries, @Nullable String requestId) {

        /** Convenience constructor without an idempotency key. */
        public EditSpawnExceptions(final List<SpawnExceptionBlock> entries) {
            this(entries, null);
        }
    }

    /** What a step of the admin's spawn exception draft asks for: READ or CLOSE, draft ID, op ID and revision. */
    public record SpawnExceptionDraft(
            SmpRequest.SpawnExceptionDraft.Step step,
            @Nullable String draftId,
            @Nullable String opId,
            @Nullable Long expectedRevision) {

        /** Convenience constructor for steps without protocol metadata. */
        public SpawnExceptionDraft(final SmpRequest.SpawnExceptionDraft.Step step) {
            this(step, null, null, null);
        }
    }

    /** Writes the request that starts an ID-bound spawn exception capture gated by saved protected areas. */
    public String editSpawnExceptions(final Context ctx) {
        final EditSpawnExceptions edit = editSpawnExceptionsOf(ctx.body());
        final DiscordAuth.Account who = accounts.apply(ctx);
        final PlayerId player = onSmp(DiscordId.of(who.id()));
        final String fingerprint = savedProtectedAreasFingerprint();
        return "smp:"
                + ask(
                        who,
                        data.smp(),
                        SmpRequest.SpawnExceptionDraft.open(player, edit.requestId(), fingerprint, edit.entries()));
    }

    /** Writes the request to read or close the admin's spawn exception capture draft, and returns its name. */
    public String spawnExceptionDraft(final Context ctx) {
        final SpawnExceptionDraft step = spawnExceptionDraftOf(ctx.body());
        final DiscordAuth.Account who = accounts.apply(ctx);
        final PlayerId player = onSmp(DiscordId.of(who.id()));
        return "smp:"
                + ask(
                        who,
                        data.smp(),
                        SmpRequest.SpawnExceptionDraft.step(
                                player, step.step(), step.draftId(), step.opId(), step.expectedRevision()));
    }

    private String savedProtectedAreasFingerprint() {
        final SettingStore store = SettingStore.using(data.dataSource());
        return store.group("smp", "spawn")
                .map(group -> {
                    final JsonObject tree =
                            JsonParser.parseString(group.defaults()).getAsJsonObject();
                    for (final SettingStore.Value value : store.overrides(List.of("smp"))) {
                        if ("spawn".equals(value.group())) {
                            tree.add(value.path(), JsonParser.parseString(value.value()));
                        }
                    }
                    return ProtectedAreasFingerprint.fromJson(tree.get("protected-areas"));
                })
                .orElse("");
    }

    /** The most spawn exception entries a capture draft carries. */
    static final int MOST_SPAWN_EXCEPTIONS = 256;

    static EditSpawnExceptions editSpawnExceptionsOf(final String body) {
        final EditSpawnExceptions edit;
        try {
            edit = Json.gson().fromJson(body, EditSpawnExceptions.class);
        } catch (final RuntimeException unreadable) {
            throw new BadRequestResponse("a spawn exception capture names its entries");
        }
        if (edit == null || edit.entries() == null || edit.entries().size() > MOST_SPAWN_EXCEPTIONS) {
            throw new BadRequestResponse(
                    "a spawn exception capture holds at most " + MOST_SPAWN_EXCEPTIONS + " entries");
        }
        if (edit.entries().stream()
                .anyMatch(entry -> entry == null
                        || entry.world() == null
                        || entry.world().isBlank()
                        || entry.kind() == null
                        || entry.facing() == null)) {
            throw new BadRequestResponse("every spawn exception entry names world, kind and facing");
        }
        final @Nullable String reqId =
                edit.requestId() == null || edit.requestId().isBlank()
                        ? null
                        : edit.requestId().strip();
        return new EditSpawnExceptions(List.copyOf(edit.entries()), reqId);
    }

    static SpawnExceptionDraft spawnExceptionDraftOf(final String body) {
        final SpawnExceptionDraft step;
        try {
            step = Json.gson().fromJson(body, SpawnExceptionDraft.class);
        } catch (final RuntimeException unreadable) {
            throw new BadRequestResponse("a spawn exception draft step names READ or CLOSE");
        }
        if (step == null || step.step() == null || step.step() == SmpRequest.SpawnExceptionDraft.Step.OPEN) {
            throw new BadRequestResponse("a spawn exception draft step names READ or CLOSE");
        }
        return step;
    }

    /** Returns the linked player of {@code admin}, or refuses while it is not on the SMP. */
    private PlayerId onSmp(final DiscordId admin) {
        final PlayerId player = linked(admin);
        if (!serverOf(player).equals(Topology.SMP)) {
            throw new RequestRefused(409, ANSWER.takeInOffline());
        }
        return player;
    }

    /** Reads whether a position take asks for a block; anything unreadable is refused. */
    static boolean blockOf(final String body) {
        try {
            if (JsonParser.parseString(body).getAsJsonObject().get("block") instanceof final JsonPrimitive block
                    && block.isBoolean()) {
                return block.getAsBoolean();
            }
        } catch (final RuntimeException unreadable) {
            // Refused below, like a body without a boolean.
        }
        throw new BadRequestResponse("a position take says whether it asks for a block");
    }

    /** Reads the purpose a take-in names; a blank body asks for a wheel prize, and anything unreadable is refused. */
    static TakeInPurpose purposeOf(final String body) {
        if (body.isBlank()) {
            return TakeInPurpose.WHEEL_PRIZE;
        }
        try {
            return TakeInPurpose.valueOf(JsonParser.parseString(body)
                    .getAsJsonObject()
                    .get("purpose")
                    .getAsString());
        } catch (final RuntimeException unreadable) {
            throw new BadRequestResponse("a take-in names its purpose");
        }
    }

    /** {@code DELETE /api/commands/{id}} withdraws the admin's own take-in or position take while it waits. */
    public void withdraw(final Context ctx) {
        final String id = ctx.pathParam("id");
        final String[] name = id.split(":", -1);
        final DiscordAuth.Account who = accounts.apply(ctx);
        try {
            final long row = name.length == 2 && name[0].equals("smp") ? Long.parseLong(name[1]) : -1;
            final boolean own = data.smp()
                    .find(row)
                    .filter(found -> (found.payload() instanceof SmpRequest.TakeInItem
                                    || found.payload() instanceof SmpRequest.TakePosition)
                            && found.actor().equals(who.actor()))
                    .isPresent();
            if (!own) {
                throw new RequestRefused(404, ANSWER.noRequest(id));
            }
            final var _ = data.smp().withdraw(row);
            ctx.status(204);
        } catch (final NumberFormatException malformed) {
            throw new RequestRefused(404, ANSWER.noRequest(id));
        }
    }

    /** Returns the Minecraft account linked to {@code admin}, or refuses when there is none. */
    private PlayerId linked(final DiscordId admin) {
        return PlayerId.of(data.access()
                .linkedMinecraftAccount(admin)
                .orElseThrow(() -> new RequestRefused(409, ANSWER.previewUnlinked())));
    }

    /** Returns the server {@code player} is on, as the roster names it, or empty while they are on none. */
    private String serverOf(final PlayerId player) {
        return data.roster().current().stream()
                .filter(online -> online.uuid().equals(player.value()))
                .map(OnlinePlayer::subject)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse("");
    }

    private <P> long ask(final DiscordAuth.Account who, final Inbox<P> inbox, final P request) {
        final Request<P> asked = inbox.submit(request, who.actor(), Schedule.within(PATIENCE));
        log.info(
                "request submitted: actor=\"{}\" kind={} request={}",
                who.name(),
                inbox.table().kindOf(request),
                asked.id());
        return asked.id();
    }

    /**
     * Metadata of a private rendered Discord payload test: its language and saved or approved revision, if any.
     */
    public record PreviewTested(
            String language,
            @Nullable Instant revision,
            @Nullable Long approval) {}

    /**
     * The status of a request.
     * {@code reason} is the reason of a server refusal, {@code answer} the typed answer of a request that has one.
     */
    public record CommandRun(
            String id,
            InboxStatus status,
            @Nullable MessageRef result,
            @Nullable String reason,
            @Nullable JsonObject answer) {}

    /** {@code GET /api/commands/{id}} answers the status of the request that {@code submit} named. */
    public void outcome(final Context ctx) {
        final String id = ctx.pathParam("id");
        final String[] name = id.split(":", -1);
        try {
            if (name.length == 3 && name[0].equals("announce")) {
                ctx.json(announced(id, Long.parseLong(name[1]), name[2]));
            } else if (name.length == 2 && name[0].equals("smp")) {
                ctx.json(settled(data.smp(), id, Long.parseLong(name[1])));
            } else if (name.length == 2 && name[0].equals("hunger_games")) {
                ctx.json(settled(data.hungerGames(), id, Long.parseLong(name[1])));
            } else if (name.length == 2 && name[0].equals("bot")) {
                ctx.json(sent(id, Long.parseLong(name[1])));
            } else {
                throw new RequestRefused(404, ANSWER.noRequest(id));
            }
        } catch (final NumberFormatException malformed) {
            throw new RequestRefused(404, ANSWER.noRequest(id));
        }
    }

    private <P> CommandRun settled(final Inbox<P> inbox, final String name, final long id) {
        return settled(name, inbox.find(id).orElseThrow(() -> new RequestRefused(404, ANSWER.noRequest(name))));
    }

    /** Returns the status of a bot request with its typed answer. An announcement is followed by language instead. */
    private CommandRun sent(final String name, final long id) {
        final Request<BotRequest> row = data.bot()
                .find(id)
                .filter(found -> !(found.payload() instanceof BotRequest.PostAnnouncement
                        || found.payload() instanceof BotRequest.PostAnnouncementLanguage
                        || found.payload() instanceof BotRequest.EditAnnouncement))
                .orElseThrow(() -> new RequestRefused(404, ANSWER.noRequest(name)));
        return settled(name, row);
    }

    /** Returns the status of a request, the words and reason of a refusal and the typed answer. */
    private <P> CommandRun settled(final String name, final Request<P> row) {
        return new CommandRun(
                name,
                row.status(),
                row.refusal()
                        .map(refusal -> refusals.get().format(Locales.DEFAULT, refusal.message()))
                        .map(StewardTexts.TEXTS.steward().said()::words)
                        .orElse(null),
                row.refusal().map(refusal -> refusal.reason().name()).orElse(null),
                answerOf(row));
    }

    /** Returns the typed answer of a row kind, or the JSON answer of a draft step, or null for a row without one. */
    private static <P> @Nullable JsonObject answerOf(final Request<P> row) {
        if (row.answer() != null) {
            return Json.gson().toJsonTree(row.answer()).getAsJsonObject();
        }
        if ((row.payload() instanceof SmpRequest.AreaDraft || row.payload() instanceof SmpRequest.SpawnExceptionDraft)
                && row.outcome() != null) {
            return JsonParser.parseString(row.outcome()).getAsJsonObject();
        }
        if (row.payload() instanceof final BotRequest.PreviewPayload preview) {
            return Json.gson()
                    .toJsonTree(new PreviewTested(preview.language(), preview.revision(), preview.approval()))
                    .getAsJsonObject();
        }
        return null;
    }

    /** Returns the status of the announcement and the result for one language. */
    private CommandRun announced(final String name, final long id, final String language) {
        final Request<BotRequest> row = data.bot()
                .find(id)
                .filter(found -> found.payload() instanceof BotRequest.PostAnnouncement
                        || found.payload() instanceof BotRequest.PostAnnouncementLanguage
                        || found.payload() instanceof BotRequest.EditAnnouncement)
                .orElseThrow(() -> new RequestRefused(404, ANSWER.noAnnouncement(id)));
        return new CommandRun(
                name,
                AnnouncementDeliveryApi.status(row, language, data.announcements()),
                AnnouncementDeliveryApi.result(row, language, data.announcements())
                        .orElse(null),
                null,
                null);
    }
}
