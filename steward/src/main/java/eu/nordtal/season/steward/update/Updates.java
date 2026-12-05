package eu.nordtal.season.steward.update;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.JournalDetail;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.inbox.StewardRequest;
import eu.nordtal.season.database.update.RunLines;
import eu.nordtal.season.database.update.RunRecord;
import eu.nordtal.season.database.update.RunStage;
import eu.nordtal.season.database.update.RunStep;
import eu.nordtal.season.database.update.RunSummary;
import eu.nordtal.season.database.update.UpdateDirectory;
import eu.nordtal.season.database.update.UpdateKind;
import eu.nordtal.season.database.update.UpdateRequest;
import eu.nordtal.season.database.update.UpdateStatus;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.steward.QueryLimit;
import eu.nordtal.season.steward.auth.ActorRef;
import eu.nordtal.season.steward.auth.DiscordAuth;
import eu.nordtal.season.steward.auth.Gate;
import eu.nordtal.season.steward.data.Data;
import eu.nordtal.season.steward.journal.Journaled;
import eu.nordtal.season.steward.journal.Journaling;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.config.JavalinConfig;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The {@code /api/updates} family: asking for a run, cancelling one, and reading rows back. */
public final class Updates {

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();

    private static final Logger log = LoggerFactory.getLogger(Updates.class);

    private final Data data;
    private final ActorRef.Resolver actors;
    private final Function<Context, DiscordAuth.Account> accounts;
    private final Consumer<Context> stepUp;

    /** @param stepUp refuses a request whose session's step-up has ended, for the kinds that need one */
    public Updates(
            final Data data,
            final Function<Context, DiscordAuth.Account> accounts,
            final Consumer<Context> stepUp,
            final ActorRef.Resolver actors) {
        this.data = data;
        this.actors = actors;
        this.accounts = accounts;
        this.stepUp = stepUp;
    }

    public void list(final Context ctx) {
        final int limit = QueryLimit.of(ctx, 20, 200);
        final Set<UpdateKind> kinds = parseKinds(ctx.queryParams("kind"));
        final @Nullable Long before = parseBefore(ctx.queryParam("before"));
        final String search = ctx.queryParamAsClass("q", String.class).getOrDefault("");
        final boolean ascending = "asc".equals(ctx.queryParam("dir"));
        final List<UpdateRequest> fetched = data.updates().searchRuns(kinds, before, search, ascending, limit + 1);
        final boolean hasMore = fetched.size() > limit;
        final List<UpdateRequest> page = hasMore ? fetched.subList(0, limit) : fetched;
        if (hasMore && !page.isEmpty()) {
            ctx.header("X-Next-Cursor", String.valueOf(page.getLast().id()));
        }
        if (page.isEmpty()) {
            ctx.json(List.of());
            return;
        }
        final List<Long> ids = page.stream().map(UpdateRequest::id).toList();
        final Map<Long, List<String>> scopes = data.updates().scopesOf(ids);
        final Map<Long, List<RunStep.Row>> steps = data.updates().stepSummariesOf(ids);
        final Function<Actor, ActorRef> resolveActor = actors.forPage();
        ctx.json(page.stream()
                .map(run -> describeSummary(
                        run,
                        resolveActor.apply(run.actor()),
                        scopes.getOrDefault(run.id(), List.of()),
                        steps.getOrDefault(run.id(), List.of())))
                .toList());
    }

    private static Set<UpdateKind> parseKinds(final List<String> raw) {
        final Set<UpdateKind> parsed = EnumSet.noneOf(UpdateKind.class);
        for (final String param : raw) {
            for (final String token : param.split(",", -1)) {
                final String trimmed = token.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                try {
                    parsed.add(UpdateKind.valueOf(trimmed.toUpperCase(Locale.ROOT)));
                } catch (final IllegalArgumentException unknown) {
                    throw new BadRequestResponse(trimmed + " is not a kind of run");
                }
            }
        }
        return parsed;
    }

    private static @Nullable Long parseBefore(final @Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            final long value = Long.parseLong(raw.trim());
            if (value <= 0) {
                throw new BadRequestResponse("before must be a positive run id");
            }
            return value;
        } catch (final NumberFormatException malformed) {
            throw new BadRequestResponse(raw + " is not a run id");
        }
    }

    public void active(final Context ctx) {
        ctx.json(new ActiveRun(data.updates().open().map(this::describe).orElse(null)));
    }

    public void lookup(final Context ctx) {
        final UpdateRequest run = requestedRun(ctx);
        final var updates = data.updates();
        final String restoreArchive = run.kind() == UpdateKind.RESTORE
                        && run.status() == UpdateStatus.FAILED
                        && updates.requestOf(run.id()).orElse(null) instanceof StewardRequest.Restore restore
                ? restore.archive()
                : null;
        ctx.json(describe(
                run,
                updates.scopeOf(run.id()),
                updates.recordOf(run.id()),
                restoreArchive,
                actors.resolve(run.actor())));
    }

    private UpdateRequest requestedRun(final Context ctx) {
        final String raw = ctx.pathParam("id");
        final long id;
        try {
            id = Long.parseLong(raw);
        } catch (final NumberFormatException malformed) {
            throw new BadRequestResponse(raw + " is not a run id");
        }
        return data.updates().find(id).orElseThrow(() -> new RequestRefused(404, ANSWER.noRequest(raw)));
    }

    /** Submits the original request again with the current admin as its actor. */
    public void retry(final Context ctx) {
        final UpdateRequest source = requestedRun(ctx);
        final UpdateDirectory updates = data.updates();
        final boolean supersededSwitch = source.kind() == UpdateKind.SWITCH_MODE
                && updates.lastSwitch().filter(last -> last.id() == source.id()).isEmpty();
        if (source.status() != UpdateStatus.FAILED
                || source.kind() == UpdateKind.INSTALL
                || source.kind() == UpdateKind.RESTORE
                || supersededSwitch) {
            throw new RequestRefused(409, ANSWER.cannotRunAgain());
        }
        final List<String> scope = updates.scopeOf(source.id());
        if (needsStepUp(source.kind(), scope)) {
            stepUp.accept(ctx);
        }
        final StewardRequest request =
                updates.requestOf(source.id()).orElseThrow(() -> new RequestRefused(409, ANSWER.cannotRunAgain()));
        final UpdateRequest written =
                updates.submit(request, scope, accounts.apply(ctx).actor(), Duration.ZERO);
        Journaling.line(ctx, new JournalDetail.RunAsked(written.id(), written.kind(), scope));
        ctx.status(202).json(describe(written, scope, RunRecord.EMPTY, null, actors.resolve(written.actor())));
    }

    /** The last failure and the published versions it can roll back to, if any. */
    public record Incident(@Nullable Run failed, List<RunStep.Change> rollback) {}

    public void incident(final Context ctx) {
        final String service = ctx.pathParam("service");
        ctx.json(data.updates()
                .lastFailed(service)
                .map(run -> new Incident(describe(run), rollbackChanges(run, service)))
                .orElseGet(() -> new Incident(null, List.of())));
    }

    private List<RunStep.Change> rollbackChanges(final UpdateRequest source, final String service) {
        final List<RunStep.Change> changes =
                data.updates().recordOf(source.id()).installedByFailure(source, service);
        return changes.stream()
                        .allMatch(change ->
                                eu.nordtal.season.internalapi.agent.Topology.SEASON_JARS.contains(change.artefact()))
                ? changes
                : List.of();
    }

    /** Asks the agent to restore the previous published jars on one service. */
    public void rollback(final Context ctx) {
        stepUp.accept(ctx);
        final UpdateRequest source = requestedRun(ctx);
        final String service = ctx.pathParam("service");
        final UpdateDirectory updates = data.updates();
        if (rollbackChanges(source, service).isEmpty()) {
            throw new RequestRefused(409, ANSWER.cannotRunAgain());
        }
        final List<String> scope = List.of(service);
        final Actor actor = accounts.apply(ctx).actor();
        final UpdateRequest written =
                updates.submit(new StewardRequest.Rollback(source.id()), scope, actor, Duration.ZERO);
        Journaling.line(ctx, new JournalDetail.RunAsked(written.id(), written.kind(), scope));
        ctx.status(202).json(describe(written, scope, RunRecord.EMPTY, null, actors.resolve(actor)));
    }

    /** Writes a request row for a run. Kinds that need a step-up require one. It touches no container. */
    public void ask(final Context ctx) {
        final Ask ask = ctx.bodyAsClass(Ask.class);
        if (ask == null || ask.kind() == null) {
            throw new BadRequestResponse("kind is UPDATE, BACKUP, RESTART, DOWN, START, RECREATE, DEPLOY or LIVE_SWAP");
        }
        final UpdateKind kind;
        try {
            kind = UpdateKind.valueOf(ask.kind().trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BadRequestResponse(ask.kind() + " is not a kind of run");
        }
        if (kind == UpdateKind.SWITCH_MODE) {
            throw new BadRequestResponse("a mode switch is asked for at /api/season/switch");
        }
        if (needsStepUp(kind, ask.services())) {
            stepUp.accept(ctx);
        }
        if ((kind == UpdateKind.DOWN || kind == UpdateKind.RECREATE)
                && (ask.services() == null || ask.services().isEmpty())) {
            throw new BadRequestResponse("a " + kind + " has to name the services it is for");
        }
        final DiscordAuth.Account who = accounts.apply(ctx);
        final Duration delay = ask.delaySeconds() == null || ask.delaySeconds() <= 0
                ? Duration.ZERO
                : Duration.ofSeconds(ask.delaySeconds());
        final boolean replaceLocal = Boolean.TRUE.equals(ask.replaceLocal());
        if (replaceLocal && kind != UpdateKind.UPDATE) {
            throw new BadRequestResponse("replaceLocal is for an UPDATE only, the one run that replaces a build");
        }
        final UpdateRequest written;
        try {
            written = replaceLocal
                    ? data.updates().submit(new StewardRequest.Update(true), ask.services(), who.actor(), delay)
                    : data.updates().submit(kind, who.actor(), delay, ask.services());
        } catch (final IllegalArgumentException named) {
            throw new BadRequestResponse(named.getMessage());
        }
        log.info(
                "run submitted: actor=\"{}\" kind={} request={} services=\"{}\"",
                who.name(),
                kind,
                written.id(),
                ask.services() == null ? "" : String.join(", ", ask.services()));
        final List<String> scope = data.updates().scopeOf(written.id());
        Journaling.line(ctx, new JournalDetail.RunAsked(written.id(), written.kind(), scope));
        ctx.status(202).json(describe(written, scope, RunRecord.EMPTY, null, actors.resolve(written.actor())));
    }

    /** Returns whether a run replaces, stops or destroys something without undo, or restarts the whole network. */
    static boolean needsStepUp(final UpdateKind kind, final @Nullable List<String> services) {
        return switch (kind) {
            case UPDATE, DOWN, RECREATE, DEPLOY, RESTORE, REMOVE_PLUGIN, INSTALL, SWITCH_MODE, ROLLBACK -> true;
            case RESTART -> services == null || services.isEmpty();
            case START, BACKUP, LIVE_SWAP -> false;
        };
    }

    /** Cancels the earliest run in its countdown and refuses with 409 when none is counting down. */
    public void cancel(final Context ctx) {
        final DiscordAuth.Account who = accounts.apply(ctx);
        final Cancel body = ctx.body().isBlank() ? null : ctx.bodyAsClass(Cancel.class);
        final Long id = body == null ? null : body.runId();
        final var cancelled =
                id == null ? data.updates().cancelCountdown() : data.updates().cancelCountdown(id);
        if (cancelled.isEmpty()) {
            throw new RequestRefused(409, ANSWER.tooLate());
        }
        Journaling.line(
                ctx,
                new JournalDetail.RunCancelled(
                        cancelled.get().id(), cancelled.get().kind()));
        log.info(
                "run cancelled: actor=\"{}\" kind={} request={}",
                who.name(),
                cancelled.get().kind(),
                cancelled.get().id());
        ctx.json(describe(cancelled.get()));
    }

    /**
     * One run with its steps.
     *
     * @param scope the services of the run, and empty means the whole network
     * @param moving the services the run stops
     * @param stage {@code null} before the run wrote one
     * @param summary what the run did, as the Journal shows it too
     */
    public record Run(
            long id,
            UpdateKind kind,
            UpdateStatus status,
            Actor.Kind actorKind,
            String actorId,
            List<String> scope,
            Instant requested,
            Instant scheduledFor,
            @Nullable Instant countdownEnd,
            List<String> moving,
            @Nullable Instant started,
            @Nullable Instant finished,
            @Nullable RunStage stage,
            List<Step> steps,
            RunSummary summary,
            @Nullable String restoreArchive,
            @Nullable ActorRef actor) {}

    /**
     * A step of a run, with its facts in words and as the typed values the run page's pills count.
     *
     * @param lines the facts of the step in words, the same lines the terminal prints
     * @param cacheFreed the bytes a cleanup freed in the build cache
     */
    public record Step(
            int seq,
            RunStep.Kind step,
            @Nullable String service,
            @Nullable Instant started,
            @Nullable Instant finished,
            RunStep.@Nullable Outcome outcome,
            RunStep.@Nullable Reason reason,
            List<MessageRef> lines,
            List<RunStep.Change> changes,
            List<RunStep.Move> players,
            List<RunStep.ImageRemoved> imagesRemoved,
            @Nullable Long cacheFreed,
            RunStep.@Nullable Offsite offsite,
            List<RunStep.Archive> saved,
            List<RunStep.Archive> pruned) {

        static Step of(final RunStep.Row row) {
            return build(row, true);
        }

        static Step summaryOf(final RunStep.Row row) {
            return build(row, false);
        }

        private static Step build(final RunStep.Row row, final boolean detailed) {
            return new Step(
                    row.seq(),
                    row.step(),
                    row.service(),
                    row.started(),
                    row.finished(),
                    row.outcome(),
                    row.reason(),
                    detailed ? RunLines.of(row) : List.of(),
                    row.changes(),
                    detailed ? row.players() : List.of(),
                    detailed ? row.imagesRemoved() : List.of(),
                    detailed ? row.cacheFreed() : null,
                    detailed ? row.offsite() : null,
                    row.saved(),
                    detailed ? row.pruned() : List.of());
        }
    }

    /** The answer of {@code GET /api/updates/active}, with {@code null} when no run is open. */
    public record ActiveRun(@Nullable Run run) {}

    private static Run describeSummary(
            final UpdateRequest request,
            final ActorRef actor,
            final List<String> scope,
            final List<RunStep.Row> steps) {
        return describeRun(
                request,
                scope,
                request.stage(),
                steps.stream().map(Step::summaryOf).toList(),
                RunSummary.of(request.status(), steps),
                null,
                actor);
    }

    Run describe(final UpdateRequest request) {
        final UpdateDirectory updates = data.updates();
        return describe(
                request,
                updates.scopeOf(request.id()),
                updates.recordOf(request.id()),
                null,
                actors.resolve(request.actor()));
    }

    /** Returns the run with its scope and its steps as {@code updates} holds them. */
    public static Run describe(final UpdateDirectory updates, final UpdateRequest request) {
        return describe(request, updates.scopeOf(request.id()), updates.recordOf(request.id()));
    }

    /** Returns the run for {@code scope}, and an empty scope means the whole network. */
    public static Run describe(final UpdateRequest request, final List<String> scope, final RunRecord record) {
        return describe(request, scope, record, null, ActorRef.unnamed(request.actor()));
    }

    private static Run describe(
            final UpdateRequest request,
            final List<String> scope,
            final RunRecord record,
            final @Nullable String restoreArchive,
            final ActorRef actor) {
        return describeRun(
                request,
                scope,
                record.stage(),
                record.steps().stream().map(Step::of).toList(),
                RunSummary.of(request.status(), record.steps()),
                restoreArchive,
                actor);
    }

    private static Run describeRun(
            final UpdateRequest request,
            final List<String> scope,
            final @Nullable RunStage stage,
            final List<Step> steps,
            final RunSummary summary,
            final @Nullable String restoreArchive,
            final ActorRef actor) {
        return new Run(
                request.id(),
                request.kind(),
                request.status(),
                request.actor().kind(),
                java.util.Objects.requireNonNullElse(request.actor().id(), ""),
                scope,
                request.requested(),
                request.scheduledFor(),
                request.countdownEnd(),
                request.moving(),
                request.started(),
                request.finished(),
                stage,
                steps,
                summary,
                restoreArchive,
                actor);
    }

    /**
     * The body of {@code POST /api/updates}.
     *
     * @param replaceLocal for an update, true confirms that the update replaces builds made on the host
     */
    public record Ask(
            @Nullable String kind,
            @Nullable Long delaySeconds,
            @Nullable List<String> services,
            @Nullable Boolean replaceLocal) {}

    record Cancel(@Nullable Long runId) {}

    /** Registers the update runs. Steward's own /api/updates/available comes first, before /api/updates/{id}. */
    public void register(final JavalinConfig cfg) {
        cfg.routes.get("/api/updates", this::list, Gate.KEY_HELD);
        cfg.routes.get("/api/updates/active", this::active, Gate.KEY_HELD);
        cfg.routes.get("/api/updates/failed/{service}", this::incident, Gate.KEY_HELD);
        cfg.routes.get("/api/updates/{id}", this::lookup, Gate.KEY_HELD);
        cfg.routes.post("/api/updates", this::ask, Gate.KEY_HELD, Journaled.as(JournalAction.REQUEST_RUN));
        cfg.routes.post("/api/updates/{id}/retry", this::retry, Gate.KEY_HELD, Journaled.as(JournalAction.REQUEST_RUN));
        cfg.routes.post(
                "/api/updates/{id}/rollback/{service}",
                this::rollback,
                Gate.KEY_HELD,
                Journaled.as(JournalAction.REQUEST_RUN));
        cfg.routes.post("/api/updates/cancel", this::cancel, Gate.KEY_HELD, Journaled.as(JournalAction.CANCEL_RUN));
    }
}
