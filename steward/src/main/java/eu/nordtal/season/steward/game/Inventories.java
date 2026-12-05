package eu.nordtal.season.steward.game;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.id.PlayerId;
import eu.nordtal.season.common.time.Waiting;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.inbox.HungerGamesRequest;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.database.inbox.ServerRefusal;
import eu.nordtal.season.database.inbox.SmpRequest;
import eu.nordtal.season.database.mode.InventoryRemovals;
import eu.nordtal.season.database.mode.ModeStateStore;
import eu.nordtal.season.database.mode.ModeStateStore.Container;
import eu.nordtal.season.database.mode.ModeStateStore.Mode;
import eu.nordtal.season.database.mode.ModeStateStore.Status;
import eu.nordtal.season.database.online.OnlinePlayer;
import eu.nordtal.season.internalapi.agent.Topology;
import eu.nordtal.season.messages.Refusal;
import eu.nordtal.season.messages.Refused;
import eu.nordtal.season.steward.auth.DiscordAuth;
import eu.nordtal.season.steward.auth.Gate;
import eu.nordtal.season.steward.data.Data;
import eu.nordtal.season.steward.journal.Journaled;
import eu.nordtal.season.steward.journal.Journaling;
import eu.nordtal.season.steward.journal.Unjournaled;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.config.JavalinConfig;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import io.javalin.http.ForbiddenResponse;
import io.javalin.http.NotFoundResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * Shows a player's Survival and Creative states on every server, and removes stacks from them.
 * It also opens a Survival state in the game for an admin to edit.
 * Steward removes stacks from stored states in the database.
 */
public final class Inventories {

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();

    /** How long Steward waits for the server that holds a state. */
    private static final Duration PATIENCE = Duration.ofSeconds(5);

    private final Data data;
    private final GameActions games;
    private final Function<Context, DiscordAuth.Account> accounts;
    private final Waiting clock;

    public Inventories(
            final Data data,
            final GameActions games,
            final Function<Context, DiscordAuth.Account> accounts,
            final Waiting clock) {
        this.data = data;
        this.games = games;
        this.accounts = accounts;
        this.clock = clock;
    }

    public void register(final JavalinConfig cfg) {
        cfg.routes.get("/api/people/{id}/inventories", this::read, Gate.KEY_HELD);
        cfg.routes.post(
                "/api/people/{id}/inventories/refresh", this::refresh, Gate.KEY_HELD, Unjournaled.SHOWN_TO_ONESELF);
        cfg.routes.post("/api/people/{id}/inventories/remove", this::remove, Gate.KEY_FRESH, Unjournaled.IN_THE_CHANGE);
        cfg.routes.get("/api/inventory-removals/{entry}", this::receipt, Gate.KEY_HELD);
        cfg.routes.post(
                "/api/people/{id}/inventories/open",
                this::open,
                Gate.KEY_FRESH,
                Journaled.as(JournalAction.OPEN_INVENTORY));
    }

    private InventoryRemovals removals() {
        return new InventoryRemovals(data.dataSource());
    }

    /** One enchantment entry on an item stack. */
    public record Enchantment(String id, int level) {}

    /** One stack. Slots 0 to 8 of the inventory are the hotbar, 9 to 35 the rest, 36 to 39 armour, 40 the offhand. */
    public record InventoryStack(
            Container container,
            int slot,
            String item,
            int amount,
            @Nullable String displayName,
            List<Enchantment> enchantments,
            List<String> lore,
            @Nullable Integer damage,
            @Nullable Integer maxDamage,
            @Nullable Integer contentsCount,
            @Nullable List<ContainedStack> contents,
            String fingerprint) {}

    /** A stack stored inside an item, which can itself contain stacks. */
    public record ContainedStack(
            String item,
            int amount,
            @Nullable String displayName,
            @Nullable List<ContainedStack> contents) {}

    /**
     * One state of a player on one server.
     *
     * @param progress the progress towards the next level, from 0 to 1
     * @param saved when the row was written; a held state may have changed since
     * @param editable whether Steward can ask this server to open a live in-game editor for this state
     */
    public record InventoryState(
            String server,
            Mode mode,
            Status status,
            int level,
            double progress,
            Instant saved,
            boolean editable,
            UUID revision,
            List<InventoryStack> stacks) {}

    /** @param online the server the player is on, absent while they are on none */
    public record PlayerInventories(
            boolean linked,
            @Nullable UUID binding,
            @Nullable String online,
            boolean present,
            List<InventoryState> states,
            boolean operatorLinked,
            List<RemovalReceipt> removals) {}

    /** The physical slot and observed revisions named at confirmation. */
    public record StackRemoval(
            UUID operation,
            UUID binding,
            UUID revision,
            String server,
            Mode mode,
            Container container,
            int slot,
            String fingerprint) {}

    /** A committed removal displayed in Inventories and Journal. */
    public record RemovalReceipt(UUID entry, String server, Mode mode, InventoryStack stack, Instant settled) {
        public static RemovalReceipt of(final InventoryRemovals.Receipt receipt) {
            return new RemovalReceipt(
                    receipt.entry(),
                    receipt.target().server(),
                    receipt.target().mode(),
                    Inventories.stack(receipt.stack()),
                    receipt.settled());
        }
    }

    /** The selected snapshot refreshed through the current holder. */
    public record InventoryRefresh(
            UUID binding, String server, @Nullable Mode mode) {}

    /** The Survival container of the player on {@code server} that an admin opens in the game. */
    public record InventoryOpening(String server, Container container) {}

    /** {@code GET /api/people/{id}/inventories} reads every stored state directly from PostgreSQL. */
    public void read(final Context ctx) {
        ctx.json(snapshot(ctx, games.person(ctx)));
    }

    private PlayerInventories snapshot(final Context ctx, final DiscordId person) {
        final Instant now = clock.now();
        final List<RemovalReceipt> recent = removals().recent(person, now.minus(Duration.ofMinutes(5))).stream()
                .map(RemovalReceipt::of)
                .toList();
        return removals()
                .observe(person)
                .map(observed -> new PlayerInventories(
                        true,
                        observed.binding().revision(),
                        observed.server(),
                        observed.present(),
                        observed.states().stream().map(Inventories::state).toList(),
                        operatorLinked(ctx),
                        recent))
                .orElseGet(() -> new PlayerInventories(false, null, null, false, List.of(), false, recent));
    }

    /** Refreshes the selected held snapshot and refuses an answer from a changed holder or mode. */
    public void refresh(final Context ctx) {
        final DiscordId person = games.person(ctx);
        final InventoryRefresh selection = ctx.bodyAsClass(InventoryRefresh.class);
        if (selection.binding() == null || selection.server() == null) {
            throw new BadRequestResponse("a refresh names the observed binding and server");
        }
        final InventoryRemovals.Observation before =
                removals().observe(person).orElseThrow(() -> new RequestRefused(409, ANSWER.inventoryUnlinked()));
        if (!isAsked(selection.server()) || !matches(before, selection)) {
            throw refused(ServerRefusal.NOT_HERE.with());
        }
        final PlayerId player = before.binding().player();
        final Request<?> answer = ask(
                        ctx,
                        selection.server(),
                        new SmpRequest.StoreModeState(player, selection.mode()),
                        new HungerGamesRequest.StoreModeState(player, selection.mode()))
                .orElseThrow(() -> new RequestRefused(409, ANSWER.serverSilent(selection.server())));
        answer.refusal().ifPresent(refusal -> {
            throw refused(refusal);
        });
        final PlayerInventories after = snapshot(ctx, person);
        final ModeStateStore.Captured receipt = answer.answer(SmpRequest.StoreModeState.Answer.class)
                .flatMap(SmpRequest.StoreModeState.Answer::capture)
                .or(() -> answer.answer(HungerGamesRequest.StoreModeState.Answer.class)
                        .flatMap(HungerGamesRequest.StoreModeState.Answer::capture))
                .orElseThrow(() -> refused(ServerRefusal.NOT_HERE.with()));
        if ((selection.mode() != null && selection.mode() != receipt.mode())
                || !selection.binding().equals(after.binding())
                || !selection.server().equals(after.online())
                || after.states().stream()
                        .noneMatch(row -> row.server().equals(selection.server())
                                && row.mode() == receipt.mode()
                                && row.status() == Status.HELD
                                && row.revision().equals(receipt.revision())
                                && row.saved().equals(receipt.saved()))) {
            throw refused(ServerRefusal.NOT_HERE.with());
        }
        ctx.json(after);
    }

    private static boolean matches(final InventoryRemovals.Observation observed, final InventoryRefresh selection) {
        return selection.binding().equals(observed.binding().revision())
                && selection.server().equals(observed.server())
                && (selection.mode() == null
                        ? observed.states().stream()
                                .noneMatch(row -> row.server().equals(selection.server()))
                        : observed.states().stream()
                                .anyMatch(row -> row.server().equals(selection.server())
                                        && row.mode() == selection.mode()
                                        && row.status() == Status.HELD));
    }

    /** Removes only a stack in the stored snapshot the operator confirmed. */
    public void remove(final Context ctx) {
        final DiscordId person = games.person(ctx);
        final StackRemoval body = body(ctx);
        final var target = new InventoryRemovals.Target(
                body.operation(),
                body.binding(),
                body.revision(),
                body.server(),
                body.mode(),
                body.container(),
                body.slot(),
                body.fingerprint());
        switch (removals().remove(person, accounts.apply(ctx).actor(), target)) {
            case InventoryRemovals.Result.Confirmed confirmed -> ctx.json(RemovalReceipt.of(confirmed.receipt()));
            case InventoryRemovals.Result.Refused refused -> {
                throw switch (refused.reason()) {
                    case HELD -> new RequestRefused(409, ANSWER.inventoryHeld());
                    case CHANGED -> refused(ServerRefusal.STACK_CHANGED.with());
                    case FORBIDDEN -> new ForbiddenResponse();
                };
            }
        }
    }

    private void receipt(final Context ctx) {
        final UUID entry;
        try {
            entry = UUID.fromString(ctx.pathParam("entry"));
        } catch (final IllegalArgumentException malformed) {
            throw new BadRequestResponse("an inventory receipt is named by its Journal entry");
        }
        ctx.json(removals().entry(entry).map(RemovalReceipt::of).orElseThrow(NotFoundResponse::new));
    }

    /**
     * {@code POST /api/people/{id}/inventories/open} asks a server to open a Survival state in an editor.
     * The editor opens for the admin's own player, who has to be on that server.
     */
    public void open(final Context ctx) {
        final DiscordId person = games.person(ctx);
        final @Nullable InventoryOpening body = ctx.bodyAsClass(InventoryOpening.class);
        if (body == null || body.server() == null || body.container() == null) {
            throw new BadRequestResponse("an opening names the server and the container");
        }
        final PlayerId player = PlayerId.of(data.access()
                .linkedMinecraftAccount(person)
                .orElseThrow(() -> new RequestRefused(409, ANSWER.inventoryUnlinked())));
        final UUID admin = data.access()
                .linkedMinecraftAccount(DiscordId.of(accounts.apply(ctx).id()))
                .orElseThrow(() -> new RequestRefused(409, ANSWER.previewUnlinked()));
        if (!isAsked(body.server()) || !body.server().equals(server(admin))) {
            throw new RequestRefused(409, ANSWER.editorAway(body.server()));
        }
        final Request<?> answer = ask(
                        ctx,
                        body.server(),
                        new SmpRequest.OpenInventory(PlayerId.of(admin), player, body.container()),
                        new HungerGamesRequest.OpenInventory(PlayerId.of(admin), player, body.container()))
                .orElseThrow(() -> new RequestRefused(409, ANSWER.editorSilent(body.server())));
        answer.refusal().ifPresent(refusal -> {
            throw refused(refusal);
        });
        Journaling.line(ctx, person, null);
        ctx.status(204);
    }

    private boolean operatorLinked(final Context ctx) {
        final DiscordId operator = DiscordId.of(accounts.apply(ctx).id());
        return data.access().linkedMinecraftAccount(operator).isPresent();
    }

    private static StackRemoval body(final Context ctx) {
        final @Nullable StackRemoval body = ctx.bodyAsClass(StackRemoval.class);
        if (body == null
                || body.server() == null
                || body.mode() == null
                || body.container() == null
                || body.binding() == null
                || body.revision() == null
                || body.operation() == null
                || body.fingerprint() == null
                || !body.fingerprint().matches("[0-9a-f]{64}")
                || body.slot() < 0
                || body.slot() > (body.container() == Container.INVENTORY ? 40 : 26)) {
            throw new BadRequestResponse("a removal names the observed binding, snapshot and slot");
        }
        return body;
    }

    /** Returns the server the roster has the player on. */
    private @Nullable String server(final UUID player) {
        return data.roster().current().stream()
                .filter(online -> online.uuid().equals(player))
                .map(OnlinePlayer::subject)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    /** Whether Steward can ask {@code server}; limbo has no inbox. */
    private static boolean isAsked(final @Nullable String server) {
        return Topology.SMP.equals(server) || Topology.HUNGER_GAMES.equals(server);
    }

    /** Asks {@code server} and returns its answer, empty when Steward cannot ask it or it did not answer in time. */
    private Optional<? extends Request<?>> ask(
            final Context ctx,
            final @Nullable String server,
            final SmpRequest smp,
            final HungerGamesRequest hungerGames) {
        if (!isAsked(server)) {
            return Optional.empty();
        }
        final Actor who = accounts.apply(ctx).actor();
        return Topology.SMP.equals(server)
                ? data.smp().ask(smp, who, PATIENCE, clock)
                : data.hungerGames().ask(hungerGames, who, PATIENCE, clock);
    }

    private static InventoryState state(final ModeStateStore.Stored stored) {
        return new InventoryState(
                stored.server(),
                stored.mode(),
                stored.status(),
                stored.state().level(),
                stored.state().experience(),
                stored.saved(),
                stored.mode() == Mode.SURVIVAL && isAsked(stored.server()),
                stored.revision(),
                stored.state().stacks().stream().map(Inventories::stack).toList());
    }

    private static InventoryStack stack(final ModeStateStore.Stack stack) {
        final ItemNbt.Metadata meta = ItemNbt.decode(stack.data());
        final @Nullable List<ContainedStack> contents = meta.contents();
        return new InventoryStack(
                stack.container(),
                stack.slot(),
                stack.item(),
                stack.amount(),
                meta.displayName(),
                meta.enchantments(),
                meta.lore(),
                meta.damage(),
                meta.maxDamage(),
                contents == null ? null : contents.size(),
                contents,
                InventoryRemovals.fingerprint(stack.data()));
    }

    private static Refused refused(final Refusal refusal) {
        return new Refused(refusal.reason(), refusal.message());
    }
}
