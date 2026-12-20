package eu.nordtal.season.steward.season;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.season.SeasonOpening;
import eu.nordtal.season.common.season.SeasonState;
import eu.nordtal.season.database.access.AccessReader;
import eu.nordtal.season.database.access.AccessState;
import eu.nordtal.season.database.online.OnlinePlayer;
import eu.nordtal.season.database.season.MaintenanceSpan;
import eu.nordtal.season.database.season.SeasonChange;
import eu.nordtal.season.internalapi.agent.ProxyStatusWire;
import eu.nordtal.season.steward.auth.DiscordAuth;
import eu.nordtal.season.steward.auth.Gate;
import eu.nordtal.season.steward.data.Data;
import eu.nordtal.season.steward.journal.Unjournaled;
import eu.nordtal.season.steward.stack.ServicesApi;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.config.JavalinConfig;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/** {@code /api/season}: the launch date and maintenance that the router follows. */
public final class SeasonRoutes {

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();

    /** The subject of the whole player list. */
    private static final String NETWORK = "proxy";

    private final Data data;
    private final Function<Context, DiscordAuth.Account> accounts;
    private final Supplier<ServicesApi.Online> online;
    private final Supplier<ProxyStatusWire.@Nullable ProxyStatuses> proxyStatuses;
    private final Consumer<Context> stepUp;
    private final Clock clock;

    /** @param online the players online by service, read fresh */
    public SeasonRoutes(
            final Data data,
            final Function<Context, DiscordAuth.Account> accounts,
            final Supplier<ServicesApi.Online> online,
            final Consumer<Context> stepUp,
            final Clock clock) {
        this(data, accounts, online, () -> null, stepUp, clock);
    }

    /** @param proxyStatuses reads live proxy-applied gate and scoped presence snapshots from steward-agent */
    public SeasonRoutes(
            final Data data,
            final Function<Context, DiscordAuth.Account> accounts,
            final Supplier<ServicesApi.Online> online,
            final Supplier<ProxyStatusWire.@Nullable ProxyStatuses> proxyStatuses,
            final Consumer<Context> stepUp,
            final Clock clock) {
        this.data = data;
        this.accounts = accounts;
        this.online = online;
        this.proxyStatuses = proxyStatuses;
        this.stepUp = stepUp;
        this.clock = clock;
    }

    /**
     * The answer to {@code GET /api/season}.
     *
     * @param launch the launch date, {@code null} while the season is closed
     * @param anchoredGrants how many access periods move with the launch date
     */
    public record Router(
            @Nullable Instant launch,
            SeasonOpening opening,
            boolean maintenance,
            int anchoredGrants,
            @Nullable Maintenance lastMaintenance) {}

    /** The last time maintenance was on, with {@code off} {@code null} while it still is. */
    public record Maintenance(Instant on, @Nullable Instant off, Actor.Kind byKind, String byId) {

        static Maintenance of(final MaintenanceSpan span) {
            return new Maintenance(
                    span.on(),
                    span.off(),
                    span.by().kind(),
                    Objects.requireNonNullElse(span.by().id(), ""));
        }
    }

    /**
     * The players online whom a change moves, for its dialog.
     *
     * @param members the players online who are no admins
     * @param withoutAccess the members among them without an active access period
     */
    public record Players(int members, int admins, int withoutAccess) {}

    public void summary(final Context ctx) {
        ctx.json(read());
    }

    public void gate(final Context ctx) {
        ctx.json(readGate());
    }

    /** Evaluates proxy-applied gate state and scoped presence counts. */
    public GateEvaluator.GateStatus readGate() {
        final SeasonState state = data.season().state();
        ProxyStatusWire.@Nullable ProxyStatuses statuses;
        try {
            statuses = proxyStatuses.get();
        } catch (final RuntimeException unreachable) {
            statuses = null;
        }
        return GateEvaluator.evaluate(state, statuses, clock.instant());
    }

    public Router read() {
        final SeasonState state = data.season().state();
        return new Router(
                state.launch(),
                state.opening(clock.instant()),
                state.maintenance(),
                data.season().anchoredGrants(),
                data.season().lastMaintenance().map(Maintenance::of).orElse(null));
    }

    /** Counts the players a change moves. It reads each player's access, so only dialogs ask for it. */
    public void players(final Context ctx) {
        ctx.json(players(online.get()));
    }

    Players players(final ServicesApi.Online now) {
        final List<OnlinePlayer> everyone = now.roster().getOrDefault(NETWORK, List.of());
        final AccessReader access = data.access();
        final Set<UUID> admins = access.adminMinecraftAccounts();
        int adminCount = 0;
        final List<UUID> members = new ArrayList<>();
        for (final OnlinePlayer player : everyone) {
            if (admins.contains(player.uuid())) {
                adminCount++;
            } else {
                members.add(player.uuid());
            }
        }
        final Map<UUID, AccessState> states = access.accessStates(members);
        int withoutAccess = 0;
        for (final UUID member : members) {
            final AccessState state = states.get(member);
            if (state == null || !state.accessActive()) {
                withoutAccess++;
            }
        }
        return new Players(members.size(), adminCount, withoutAccess);
    }

    /** Sets the launch date to a future instant. {@code SeasonDirectory} writes the journal entry. */
    public void launch(final Context ctx) {
        final Change ask = body(ctx);
        if (ask.at() == null || ask.at().isBlank()) {
            throw new BadRequestResponse("at is the launch date as an ISO-8601 instant");
        }
        final Instant at;
        try {
            at = Instant.parse(ask.at().trim());
        } catch (DateTimeParseException e) {
            throw new BadRequestResponse(ask.at() + " is not an ISO-8601 instant");
        }
        answer(ctx, data.season().setLaunch(at, actor(ctx), reason(ask)));
    }

    public void launchNow(final Context ctx) {
        final Change ask = body(ctx);
        answer(ctx, data.season().launchNow(actor(ctx), reason(ask)));
    }

    public void close(final Context ctx) {
        final Change ask = body(ctx);
        answer(ctx, data.season().closeSeason(actor(ctx), reason(ask)));
    }

    public void maintenance(final Context ctx) {
        final Change ask = body(ctx);
        if (ask.on() == null) {
            throw new BadRequestResponse("on is true to start maintenance and false to end it");
        }
        if (ask.on()) {
            stepUp.accept(ctx);
        }
        answer(ctx, data.season().setMaintenance(ask.on(), actor(ctx), reason(ask)));
    }

    private static Change body(final Context ctx) {
        final Change ask = ctx.bodyAsClass(Change.class);
        if (ask == null) {
            throw new RequestRefused(400, ANSWER.empty());
        }
        return ask;
    }

    private Actor actor(final Context ctx) {
        return accounts.apply(ctx).actor();
    }

    private static @Nullable String reason(final Change ask) {
        return ask.reason() == null || ask.reason().isBlank()
                ? null
                : ask.reason().trim();
    }

    private static void answer(final Context ctx, final SeasonChange change) {
        ctx.json(change);
    }

    /** The body of every change: the fields one change reads, and an optional reason for the journal. */
    public record Change(
            @Nullable String at,
            @Nullable Boolean on,
            @Nullable String reason) {}

    public void register(final JavalinConfig cfg) {
        cfg.routes.get("/api/season", this::summary, Gate.KEY_HELD);
        cfg.routes.get("/api/season/gate", this::gate, Gate.KEY_HELD);
        cfg.routes.get("/api/season/players", this::players, Gate.KEY_HELD);
        cfg.routes.post("/api/season/launch", this::launch, Gate.KEY_FRESH, Unjournaled.IN_THE_CHANGE);
        cfg.routes.post("/api/season/launch-now", this::launchNow, Gate.KEY_FRESH, Unjournaled.IN_THE_CHANGE);
        cfg.routes.post("/api/season/close", this::close, Gate.KEY_FRESH, Unjournaled.IN_THE_CHANGE);
        cfg.routes.post("/api/season/maintenance", this::maintenance, Gate.KEY_HELD, Unjournaled.IN_THE_CHANGE);
    }
}
