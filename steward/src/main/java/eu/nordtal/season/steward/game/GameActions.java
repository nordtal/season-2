package eu.nordtal.season.steward.game;

import com.google.gson.JsonObject;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.JournalDetail;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.game.TrackResets;
import eu.nordtal.season.database.game.TrackStateStore;
import eu.nordtal.season.database.inbox.HungerGamesRequest;
import eu.nordtal.season.database.inbox.ServerRefusal;
import eu.nordtal.season.database.inbox.SmpRequest;
import eu.nordtal.season.database.registration.Game;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.Refusal;
import eu.nordtal.season.messages.Refused;
import eu.nordtal.season.steward.settings.SettingsApi;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;

/** The admin actions for the SMP and the Hunger Games, each written as a request through {@link CommandApi}. */
public final class GameActions {

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();

    private final DataSource dataSource;
    private final CommandApi commands;
    private final Supplier<TrackNames> names;
    private final @Nullable SettingsApi settingsApi;
    private final TrackResets resets;

    /** @param names the names of the milestones and objectives, read for every reading of the track */
    public GameActions(final DataSource dataSource, final CommandApi commands, final Supplier<TrackNames> names) {
        this(dataSource, commands, names, null);
    }

    public GameActions(
            final DataSource dataSource,
            final CommandApi commands,
            final Supplier<TrackNames> names,
            final @Nullable SettingsApi settingsApi) {
        this.dataSource = dataSource;
        this.commands = commands;
        this.names = names;
        this.settingsApi = settingsApi;
        this.resets = new TrackResets(dataSource);
    }

    /** {@code GET /api/smp/track} answers every milestone with its state and objectives. */
    public void track(final Context ctx) {
        ctx.json(readTrack());
    }

    /** {@code GET /api/smp/milestones-editor} answers saved settings, border regions, names and live track status. */
    public void milestonesEditor(final Context ctx) {
        ctx.json(readMilestonesEditor());
    }

    public MilestonesEditorRead.View readMilestonesEditor() {
        return MilestonesEditorRead.read(dataSource, settingsApi, names, resets, () -> readLiveMilestones(names.get()));
    }

    /**
     * Every milestone that has a row in {@code smp_milestone}, unlocked first, with reset and applied metadata.
     *
     * @param resetPending whether the SMP has yet to start over for the last reset, as while it is stopped
     */
    public record SmpTrack(
            List<SmpMilestone> milestones,
            boolean resetPending,
            long resetGeneration,
            @Nullable String appliedRevision,
            @Nullable String appliedBorderRevision,
            @Nullable String refusedRevision,
            @Nullable String refusedReason) {

        public SmpTrack(final List<SmpMilestone> milestones, final boolean resetPending) {
            this(milestones, resetPending, 0L, null, null, null, null);
        }
    }

    /**
     * One milestone. {@code state} is {@code LOCKED}, {@code ACTIVE} or {@code UNLOCKED}.
     *
     * @param name the English name the game shows, the key where no line names it
     */
    public record SmpMilestone(
            String key,
            String name,
            String nameDe,
            String state,
            @Nullable Instant unlocked,
            List<SmpObjective> objectives) {

        public SmpMilestone(
                final String key,
                final String name,
                final String state,
                final @Nullable Instant unlocked,
                final List<SmpObjective> objectives) {
            this(key, name, name, state, unlocked, objectives);
        }
    }

    /**
     * One objective. {@code type} is {@code HAND_IN}, {@code STATISTIC} or {@code ADVANCEMENT}.
     *
     * @param name the English name the game shows, the key where no line names it
     */
    public record SmpObjective(
            String key,
            String name,
            String nameDe,
            String type,
            long amount,
            long target,
            boolean completed,
            @Nullable Instant completedAt) {

        public SmpObjective(
                final String key,
                final String name,
                final String type,
                final long amount,
                final long target,
                final boolean completed,
                final @Nullable Instant completedAt) {
            this(key, name, name, type, amount, target, completed, completedAt);
        }
    }

    /** The state and registered player count of the open round, both {@code null} when no round is open. */
    public record HungerGamesRound(
            @Nullable String state, @Nullable Long registered) {}

    /** The id and status of a request in a server's inbox. */
    public record CommandAsked(String id, String status) {}

    public SmpTrack readTrack() {
        final TrackNames named = names.get();
        final List<SmpMilestone> milestones = readLiveMilestones(named);
        final TrackStateStore.TrackState state = Jdbis.over(dataSource).withHandle(TrackStateStore::readState);
        return new SmpTrack(
                milestones,
                resets.pending(),
                state.resetGeneration(),
                state.appliedRevision(),
                state.appliedBorderRevision(),
                state.refusedRevision(),
                state.refusedReason());
    }

    private List<SmpMilestone> readLiveMilestones(final TrackNames named) {
        final Map<String, SmpMilestone> milestones = new LinkedHashMap<>();
        try (Connection connection = dataSource.getConnection();
                PreparedStatement statement = connection.prepareStatement("""
                     SELECT milestone.key AS milestone, milestone.state, milestone.unlocked,
                            objective.key, objective.type, objective.amount, objective.target,
                            objective.completed
                     FROM smp_milestone milestone
                              LEFT JOIN smp_objective objective ON objective.milestone_key = milestone.key
                     ORDER BY CASE milestone.state WHEN 'UNLOCKED' THEN 0 WHEN 'ACTIVE' THEN 1 ELSE 2 END,
                              milestone.unlocked, milestone.key, objective.key
                     """);
                ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                final String key = rows.getString("milestone");
                final String state = rows.getString("state");
                final @Nullable Instant unlocked = instant(rows.getTimestamp("unlocked"));
                final SmpMilestone milestone = milestones.computeIfAbsent(key, fresh -> {
                    final TrackNames.ResolvedName resolved = named.resolveMilestone(fresh);
                    return new SmpMilestone(fresh, resolved.en(), resolved.de(), state, unlocked, new ArrayList<>());
                });
                if (rows.getString("key") == null) continue;
                final String objectiveKey = rows.getString("key");
                final TrackNames.ResolvedName resolvedObj = named.resolveObjective(key, objectiveKey);
                final @Nullable Instant completed = instant(rows.getTimestamp("completed"));
                milestone
                        .objectives()
                        .add(new SmpObjective(
                                objectiveKey,
                                resolvedObj.en(),
                                resolvedObj.de(),
                                rows.getString("type"),
                                rows.getLong("amount"),
                                rows.getLong("target"),
                                completed != null,
                                completed));
            }
        } catch (final SQLException failure) {
            throw new IllegalStateException("could not read the SMP's track", failure);
        }
        return List.copyOf(milestones.values());
    }

    private static @Nullable Instant instant(final java.sql.@Nullable Timestamp at) {
        return at == null ? null : at.toInstant();
    }

    /** {@code POST /api/smp/objective} completes an open objective bound to its active milestone and generation. */
    public void completeObjective(final Context ctx) {
        final JsonObject body = body(ctx);
        final String milestoneKey = requiredText(body, "milestoneKey", "milestoneKey names the active milestone.");
        final String key = requiredText(body, "key", "key is the one to act on.");
        final long resetGeneration = requiredGeneration(body);
        final TrackStateStore.TrackState state = Jdbis.over(dataSource).withHandle(TrackStateStore::readState);
        if (state.resetGeneration() != resetGeneration) {
            throw refused(ServerRefusal.TRACK_RESET_CHANGED.with());
        }
        final Optional<String> active = activeMilestone();
        if (active.isEmpty()) {
            throw refused(ServerRefusal.NO_ACTIVE_MILESTONE.with());
        }
        if (!active.get().equals(milestoneKey)) {
            throw refused(ServerRefusal.OBJECTIVE_PARENT_NOT_ACTIVE.with(milestoneKey, active.get()));
        }
        final Optional<Boolean> objectiveState = objectiveCompleted(milestoneKey, key);
        if (objectiveState.isEmpty()) {
            throw refused(ServerRefusal.NO_SUCH_OBJECTIVE.with(key));
        }
        if (objectiveState.get()) {
            throw refused(ServerRefusal.OBJECTIVE_ALREADY_COMPLETE.with(key));
        }
        answer(
                ctx,
                commands.submit(
                        ctx,
                        new SmpRequest.CompleteObjective(key, milestoneKey, resetGeneration),
                        JournalAction.COMPLETE_OBJECTIVE,
                        new JournalDetail.ObjectiveCompleted(milestoneKey, key)));
    }

    /** {@code POST /api/smp/milestone} with {@code {key, resetGeneration}} unlocks the active milestone. */
    public void unlockMilestone(final Context ctx) {
        final JsonObject body = body(ctx);
        final String key = requiredText(body, "key", "key is the one to act on.");
        final long resetGeneration = requiredGeneration(body);
        final TrackStateStore.TrackState state = Jdbis.over(dataSource).withHandle(TrackStateStore::readState);
        if (state.resetGeneration() != resetGeneration) {
            throw refused(ServerRefusal.TRACK_RESET_CHANGED.with());
        }
        final Optional<String> active = activeMilestone();
        if (active.isEmpty()) {
            throw refused(ServerRefusal.NO_ACTIVE_MILESTONE.with());
        }
        if (!active.get().equals(key)) {
            throw refused(ServerRefusal.MILESTONE_NOT_ACTIVE.with(key, active.get()));
        }
        answer(
                ctx,
                commands.submit(
                        ctx,
                        new SmpRequest.UnlockMilestone(key, resetGeneration),
                        JournalAction.UNLOCK_MILESTONE,
                        new JournalDetail.MilestoneUnlocked(key)));
    }

    /**
     * {@code POST /api/smp/track/reset} with an optional {@code {reason}} starts the track over.
     * The SMP clears every contribution, empties every objective and locks every milestone when it next looks, and
     * keeps the aura.
     */
    public void resetTrack(final Context ctx) {
        final JsonObject body = ctx.body().isBlank() ? new JsonObject() : body(ctx);
        final @Nullable String reason = body.has("reason") && body.get("reason").isJsonPrimitive()
                ? body.get("reason").getAsString()
                : null;
        resets.request(commands.asker(ctx), reason);
        ctx.json(readTrack());
    }

    /** The largest aura, up or down, an admin sets. */
    static final int MOST_AURA = 1_000_000;

    /** The most extra spins an admin sets. */
    static final int MOST_SPINS = 10_000;

    /** {@code POST /api/people/{id}/aura} with {@code {aura}} sets the person's aura on the SMP. */
    public void setAura(final Context ctx) {
        final DiscordId person = person(ctx);
        final int aura = number(ctx, "aura", -MOST_AURA, MOST_AURA, ANSWER.auraRange(MOST_AURA));
        answer(
                ctx,
                commands.submit(
                        ctx,
                        person,
                        new SmpRequest.SetAura(person, aura),
                        JournalAction.SET_AURA,
                        new JournalDetail.AuraSet(aura)));
    }

    /** {@code POST /api/people/{id}/spins} with {@code {spins}} sets the extra spins the person has left. */
    public void setSpins(final Context ctx) {
        final DiscordId person = person(ctx);
        final int spins = number(ctx, "spins", 0, MOST_SPINS, ANSWER.spinsRange(MOST_SPINS));
        answer(
                ctx,
                commands.submit(
                        ctx,
                        person,
                        new SmpRequest.SetSpins(person, spins),
                        JournalAction.SET_SPINS,
                        new JournalDetail.SpinsSet(spins)));
    }

    /** Returns the person the path names, refusing an id that names nobody. */
    DiscordId person(final Context ctx) {
        final String id = ctx.pathParam("id").trim();
        try {
            if (exists("SELECT 1 FROM discord_user WHERE discord_id = ?", id)) {
                return DiscordId.of(id);
            }
        } catch (final IllegalArgumentException notAnId) {
            // An id that is not a Discord id names nobody.
        }
        throw new RequestRefused(404, ANSWER.unknownPerson());
    }

    /** Returns the whole number {@code name} of the body, refusing one outside {@code least} to {@code most}. */
    private static int number(
            final Context ctx, final String name, final int least, final int most, final MessageRef range) {
        final JsonObject body = body(ctx);
        try {
            final long value =
                    body.get(name).getAsJsonPrimitive().getAsBigDecimal().longValueExact();
            if (value >= least && value <= most) {
                return (int) value;
            }
        } catch (final RuntimeException notWhole) {
            // A missing, fractional or non-numeric value is out of range too.
        }
        throw new RequestRefused(400, range);
    }

    private static Refused refused(final Refusal refusal) {
        return new Refused(refusal.reason(), refusal.message());
    }

    /**
     * {@code GET /api/hunger-games/round} answers the open round.
     * The count covers members in state OWNER or ACCEPTED.
     */
    public void round(final Context ctx) {
        ctx.json(readRound());
    }

    /** Returns the open round. Its state is the game's state while a game runs, else {@code REGISTRATION}. */
    public HungerGamesRound readRound() {
        try (Connection connection = dataSource.getConnection();
                PreparedStatement statement = connection.prepareStatement("""
                     SELECT coalesce(game.state, CASE round.state WHEN 'OPEN' THEN 'REGISTRATION' ELSE round.state END)
                                AS state,
                            (SELECT count(*) FROM team_member member
                             WHERE member.registration_id = round.id
                               AND member.state IN ('OWNER', 'ACCEPTED')) AS registered
                     FROM registration round
                              LEFT JOIN hg_game game
                                        ON game.registration_id = round.id AND game.state IN ('COUNTDOWN', 'RUNNING')
                     WHERE round.game = ? AND round.state <> 'ENDED'
                     """)) {
            statement.setString(1, Game.HUNGER_GAMES.key());
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next()
                        ? new HungerGamesRound(rows.getString("state"), rows.getLong("registered"))
                        : new HungerGamesRound(null, null);
            }
        } catch (final SQLException failure) {
            throw new IllegalStateException("could not read the hunger games round", failure);
        }
    }

    /** {@code POST /api/hunger-games/start} with {@code {confirm}} starts the game. */
    public void startRound(final Context ctx) {
        final JsonObject body = body(ctx);
        final boolean confirm = body.has("confirm")
                && body.get("confirm").isJsonPrimitive()
                && body.get("confirm").getAsBoolean();
        answer(ctx, commands.submit(ctx, new HungerGamesRequest.StartGame(confirm), JournalAction.START_GAME, null));
    }

    /** Answers with status 202 and the pending request {@code id}. */
    public static void answer(final Context ctx, final String id) {
        ctx.status(202).json(new CommandAsked(id, "PENDING"));
    }

    private static JsonObject body(final Context ctx) {
        try {
            return eu.nordtal.season.common.json.Json.tree(ctx.body()).getAsJsonObject();
        } catch (final RuntimeException malformed) {
            throw new RequestRefused(400, ANSWER.notJson());
        }
    }

    private static String requiredText(final JsonObject body, final String field, final String message) {
        if (!body.has(field)
                || !body.get(field).isJsonPrimitive()
                || !body.get(field).getAsJsonPrimitive().isString()
                || body.get(field).getAsString().isBlank()) {
            throw new BadRequestResponse(message);
        }
        return body.get(field).getAsString().trim();
    }

    private static long requiredGeneration(final JsonObject body) {
        if (!body.has("resetGeneration")
                || !body.get("resetGeneration").isJsonPrimitive()
                || !body.get("resetGeneration").getAsJsonPrimitive().isNumber()) {
            throw new BadRequestResponse("resetGeneration is required.");
        }
        try {
            final long generation = body.get("resetGeneration")
                    .getAsJsonPrimitive()
                    .getAsBigDecimal()
                    .longValueExact();
            if (generation >= 0L) {
                return generation;
            }
        } catch (final RuntimeException malformed) {
            // Answered below.
        }
        throw new BadRequestResponse("resetGeneration must be a non-negative integer.");
    }

    private Optional<Boolean> objectiveCompleted(final String milestoneKey, final String key) {
        try (Connection connection = dataSource.getConnection();
                PreparedStatement statement =
                        connection.prepareStatement("SELECT completed IS NOT NULL AS done FROM smp_objective"
                                + " WHERE milestone_key = ? AND key = ?")) {
            statement.setString(1, milestoneKey);
            statement.setString(2, key);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? Optional.of(rows.getBoolean("done")) : Optional.empty();
            }
        } catch (final SQLException failure) {
            throw new IllegalStateException("could not read the SMP's track", failure);
        }
    }

    private Optional<String> activeMilestone() {
        try (Connection connection = dataSource.getConnection();
                PreparedStatement statement =
                        connection.prepareStatement("SELECT key FROM smp_milestone WHERE state = 'ACTIVE'");
                ResultSet rows = statement.executeQuery()) {
            return rows.next() ? Optional.of(rows.getString("key")) : Optional.empty();
        } catch (final SQLException failure) {
            throw new IllegalStateException("could not read the SMP's track", failure);
        }
    }

    private boolean exists(final String sql, final String parameter) {
        try (Connection connection = dataSource.getConnection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, parameter);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next();
            }
        } catch (final SQLException failure) {
            throw new IllegalStateException("could not read " + sql, failure);
        }
    }
}
