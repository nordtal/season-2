package eu.nordtal.season.steward.update;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.JournalDetail;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.inbox.StewardRequest;
import eu.nordtal.season.database.pack.PublishedPackStore.PublishedPack;
import eu.nordtal.season.database.update.RecordedServices;
import eu.nordtal.season.database.update.RunLines;
import eu.nordtal.season.database.update.RunQuery;
import eu.nordtal.season.database.update.RunRecord;
import eu.nordtal.season.database.update.RunStage;
import eu.nordtal.season.database.update.RunStep;
import eu.nordtal.season.database.update.RunSummary;
import eu.nordtal.season.database.update.UpdateDirectory;
import eu.nordtal.season.database.update.UpdateKind;
import eu.nordtal.season.database.update.UpdateRequest;
import eu.nordtal.season.database.update.UpdateStatus;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.internalapi.agent.UpdatePreviewWire;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.steward.QueryLimit;
import eu.nordtal.season.steward.auth.ActorRef;
import eu.nordtal.season.steward.auth.DiscordAuth;
import eu.nordtal.season.steward.auth.Gate;
import eu.nordtal.season.steward.data.Data;
import eu.nordtal.season.steward.journal.Journaled;
import eu.nordtal.season.steward.journal.Journaling;
import eu.nordtal.season.steward.pack.PackApi;
import eu.nordtal.season.steward.pack.PackEligibility;
import eu.nordtal.season.steward.pack.PackOfferView;
import eu.nordtal.season.steward.texts.GameTexts;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.config.JavalinConfig;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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

    /** Verifies, reserves, binds and releases update preconditions with steward-agent. */
    public interface PreconditionVerifier {

        UpdatePreviewWire.PreconditionResult reserve(UpdatePreviewWire.PreconditionCheck check);

        void bind(String token, long runId);

        void release(String token);

        /** Clears a bound precondition when its queued run is cancelled before execution. */
        default void clearRun(final long runId) {}

        /** Stores a freshly evaluated conflict preview in Steward's cache and returns the stamped preview. */
        default AgentWire.UpdatePreview recordFresh(
                final @Nullable String service, final AgentWire.UpdatePreview preview) {
            return preview;
        }

        /** Wires precondition checks to {@code agent} and refreshes Steward's cache through {@code recorder}. */
        static PreconditionVerifier using(
                final eu.nordtal.season.internalapi.agent.AgentClient agent,
                final java.util.function.BiFunction<@Nullable String, AgentWire.UpdatePreview, AgentWire.UpdatePreview>
                        recorder) {
            return UpdatePreconditions.using(agent, recorder);
        }
    }

    /** Structured 409 conflict response returned when a submitted update precondition no longer matches the plan. */
    public record PreconditionConflict(
            String error,
            String code,
            UpdatePreviewWire.PreconditionConflictReason conflictReason,
            AgentWire.UpdatePreview preview) {}

    private final Data data;
    private final ActorRef.Resolver actors;
    private final Function<Context, DiscordAuth.Account> accounts;
    private final Consumer<Context> stepUp;
    private final Clock clock;
    private final @Nullable PackEligibility packEligibility;
    private final @Nullable PreconditionVerifier preconditions;

    /** @param stepUp refuses a request whose session's step-up has ended, for the kinds that need one */
    public Updates(
            final Data data,
            final Function<Context, DiscordAuth.Account> accounts,
            final Consumer<Context> stepUp,
            final ActorRef.Resolver actors,
            final Clock clock,
            final PackEligibility packEligibility) {
        this(data, accounts, stepUp, actors, clock, Objects.requireNonNull(packEligibility, "packEligibility"), null);
    }

    /** Creates the updates routes with precondition verification before enqueueing Web UI update runs. */
    public Updates(
            final Data data,
            final Function<Context, DiscordAuth.Account> accounts,
            final Consumer<Context> stepUp,
            final ActorRef.Resolver actors,
            final @Nullable PreconditionVerifier preconditions) {
        this(data, accounts, stepUp, actors, Clock.systemUTC(), null, preconditions);
    }

    /** Creates the updates routes with precondition verification and clock for keyset paging. */
    public Updates(
            final Data data,
            final Function<Context, DiscordAuth.Account> accounts,
            final Consumer<Context> stepUp,
            final ActorRef.Resolver actors,
            final Clock clock,
            final @Nullable PreconditionVerifier preconditions) {
        this(data, accounts, stepUp, actors, clock, null, preconditions);
    }

    /** Creates the updates routes wired directly to {@code agent} and a fresh-preview cache recorder. */
    public static Updates forWeb(
            final Data data,
            final Function<Context, DiscordAuth.Account> accounts,
            final Consumer<Context> stepUp,
            final ActorRef.Resolver actors,
            final Clock clock,
            final PackEligibility packEligibility,
            final eu.nordtal.season.internalapi.agent.AgentClient agent,
            final java.util.function.BiFunction<@Nullable String, AgentWire.UpdatePreview, AgentWire.UpdatePreview>
                    recorder) {
        return new Updates(
                data,
                accounts,
                stepUp,
                actors,
                clock,
                Objects.requireNonNull(packEligibility, "packEligibility"),
                PreconditionVerifier.using(agent, recorder));
    }

    /** Creates the updates routes with pack eligibility, precondition verification and clock for keyset paging. */
    public Updates(
            final Data data,
            final Function<Context, DiscordAuth.Account> accounts,
            final Consumer<Context> stepUp,
            final ActorRef.Resolver actors,
            final Clock clock,
            final @Nullable PackEligibility packEligibility,
            final @Nullable PreconditionVerifier preconditions) {
        this.data = data;
        this.actors = actors;
        this.accounts = accounts;
        this.stepUp = stepUp;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.packEligibility = packEligibility;
        this.preconditions = preconditions;
    }

    public void list(final Context ctx) {
        final @Nullable String paginate = blankToNull(ctx.queryParam("paginate"));
        final @Nullable String rawBefore = blankToNull(ctx.queryParam("before"));
        if (paginate != null) {
            if (!"keyset".equals(paginate)) {
                throw new BadRequestResponse("paginate must be keyset.");
            }
            if (rawBefore != null) {
                throw new BadRequestResponse("before cannot be combined with paginate=keyset.");
            }
            listKeyset(ctx);
            return;
        }
        if (rawBefore != null && hasKeysetParams(ctx)) {
            throw new BadRequestResponse(
                    "before cannot be combined with keyset pagination, sorting, search or filters.");
        }
        listLegacy(ctx, rawBefore);
    }

    private static boolean hasKeysetParams(final Context ctx) {
        return blankToNull(ctx.queryParam("after")) != null
                || blankToNull(ctx.queryParam("sort")) != null
                || blankToNull(ctx.queryParam("dir")) != null
                || blankToNull(ctx.queryParam("q")) != null
                || blankToNull(ctx.queryParam("status")) != null
                || blankToNull(ctx.queryParam("service")) != null;
    }

    private void listLegacy(final Context ctx, final @Nullable String rawBefore) {
        final int limit = QueryLimit.of(ctx, 20, 200);
        final Set<UpdateKind> kinds = parseKinds(ctx.queryParams("kind"));
        final @Nullable Long before = parseBefore(rawBefore);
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
        final Map<Long, List<String>> recorded = data.updates().recordedServicesOf(ids);
        final Map<Long, List<RunStep.Row>> steps = data.updates().stepSummariesOf(ids);
        final List<Long> swapIds = page.stream()
                .filter(run -> run.kind() == UpdateKind.LIVE_SWAP)
                .map(UpdateRequest::id)
                .toList();
        final Map<Long, PackOfferView> packOffers = PackOfferView.forRuns(swapIds, data.updates(), data.packOffers());
        final Function<Actor, ActorRef> resolveActor = actors.forPage();
        ctx.json(page.stream()
                .map(run -> describeSummary(
                        run,
                        resolveActor.apply(run.actor()),
                        scopes.getOrDefault(run.id(), List.of()),
                        recorded.getOrDefault(run.id(), List.of()),
                        steps.getOrDefault(run.id(), List.of()),
                        packOffers.get(run.id())))
                .toList());
    }

    private void listKeyset(final Context ctx) {
        final int limit = QueryLimit.of(ctx, 20, 200);
        final @Nullable UpdateKind kind = parseSingleKind(ctx.queryParams("kind"));
        final @Nullable UpdateStatus status = parseSingleStatus(ctx.queryParams("status"));
        final @Nullable String service = parseSingleService(ctx.queryParams("service"));
        final RunQuery.Sort sort = parseSort(ctx.queryParam("sort"));
        final boolean ascending = parseDirection(ctx.queryParam("dir"));
        final String q =
                ctx.queryParamAsClass("q", String.class).getOrDefault("").trim();
        final @Nullable String rawAfter = blankToNull(ctx.queryParam("after"));
        final RunCursor.@Nullable Decoded decoded =
                rawAfter == null ? null : RunCursor.decode(rawAfter, sort, ascending, q, kind, status, service, limit);
        final @Nullable Instant asOf = sort == RunQuery.Sort.DURATION
                ? (decoded != null ? decoded.asOf() : clock.instant().truncatedTo(ChronoUnit.MILLIS))
                : null;
        final RunQuery query = new RunQuery(
                kind,
                status,
                service,
                RunSearchResolver.resolve(q, actors),
                sort,
                ascending,
                limit,
                asOf,
                decoded == null ? null : decoded.boundary());
        final RunQuery.KeysetPage page;
        try {
            page = data.updates().queryRuns(query);
        } catch (final RunQuery.StaleCursorException stale) {
            throw new RequestRefused(409, ANSWER.staleRunsCursor(), "STALE_RUNS_CURSOR", false);
        }
        ctx.header("X-Runs-Offset", String.valueOf(page.offset()));
        if (page.nextBoundary() != null) {
            ctx.header(
                    "X-Next-Cursor",
                    RunCursor.encode(sort, ascending, q, kind, status, service, asOf, limit, page.nextBoundary()));
        }
        final List<Long> swapIds = page.items().stream()
                .filter(run -> run.kind() == UpdateKind.LIVE_SWAP)
                .map(UpdateRequest::id)
                .toList();
        final Map<Long, PackOfferView> packOffers = PackOfferView.forRuns(swapIds, data.updates(), data.packOffers());
        final Function<Actor, ActorRef> resolveActor = actors.forPage();
        ctx.json(page.items().stream()
                .map(run -> describeSummary(
                        run,
                        resolveActor.apply(run.actor()),
                        page.scopes().getOrDefault(run.id(), List.of()),
                        page.recordedServices().getOrDefault(run.id(), List.of()),
                        page.steps().getOrDefault(run.id(), List.of()),
                        packOffers.get(run.id())))
                .toList());
    }

    private static @Nullable String blankToNull(final @Nullable String value) {
        if (value == null) {
            return null;
        }
        final String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static @Nullable String singleValue(final List<String> raw, final String name) {
        final List<String> values =
                raw.stream().map(Updates::blankToNull).filter(Objects::nonNull).toList();
        if (values.isEmpty()) {
            return null;
        }
        if (values.size() > 1 || values.getFirst().contains(",")) {
            throw new BadRequestResponse(name + " accepts a single value in keyset mode.");
        }
        return values.getFirst();
    }

    private static @Nullable UpdateKind parseSingleKind(final List<String> raw) {
        final @Nullable String value = singleValue(raw, "kind");
        if (value == null) {
            return null;
        }
        try {
            return UpdateKind.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (final IllegalArgumentException unknown) {
            throw new BadRequestResponse(value + " is not a kind of run.");
        }
    }

    private static @Nullable UpdateStatus parseSingleStatus(final List<String> raw) {
        final @Nullable String value = singleValue(raw, "status");
        if (value == null) {
            return null;
        }
        try {
            return UpdateStatus.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (final IllegalArgumentException unknown) {
            throw new BadRequestResponse(value + " is not a run status.");
        }
    }

    private static @Nullable String parseSingleService(final List<String> raw) {
        return singleValue(raw, "service");
    }

    private static RunQuery.Sort parseSort(final @Nullable String raw) {
        final @Nullable String value = blankToNull(raw);
        if (value == null) {
            return RunQuery.Sort.WHEN;
        }
        return RunQuery.Sort.fromWire(value)
                .orElseThrow(() -> new BadRequestResponse(value + " is not a valid runs sort key."));
    }

    private static boolean parseDirection(final @Nullable String raw) {
        final @Nullable String value = blankToNull(raw);
        if (value == null || "desc".equalsIgnoreCase(value)) {
            return false;
        }
        if ("asc".equalsIgnoreCase(value)) {
            return true;
        }
        throw new BadRequestResponse(value + " is not a valid sort direction.");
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
        final @Nullable PackOfferView packOffer =
                run.kind() == UpdateKind.LIVE_SWAP ? PackOfferView.forRun(run.id(), updates, data.packOffers()) : null;
        ctx.json(describe(
                run,
                updates.scopeOf(run.id()),
                updates.recordedServicesOf(run.id()),
                updates.recordOf(run.id()),
                restoreArchive,
                actors.resolve(run.actor()),
                packOffer));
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
                || source.kind() == UpdateKind.LIVE_SWAP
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
        ctx.status(202)
                .json(describe(written, scope, scope, RunRecord.EMPTY, null, actors.resolve(written.actor()), null));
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
        ctx.status(202).json(describe(written, scope, scope, RunRecord.EMPTY, null, actors.resolve(actor), null));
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
        final @Nullable String precondition = ask.precondition();
        if (precondition != null && kind != UpdateKind.UPDATE) {
            throw new BadRequestResponse("precondition is for an UPDATE only");
        }
        if (precondition != null && precondition.isBlank()) {
            throw new BadRequestResponse("precondition must not be blank");
        }
        final UpdateRequest written;
        if (kind == UpdateKind.LIVE_SWAP) {
            written = submitLiveSwap(ask, who.actor(), delay);
        } else {
            final @Nullable String reservationToken = UpdatePreconditions.reserveOrConflict(
                    preconditions, ctx, precondition, ask.services(), replaceLocal, who.actor());
            if (precondition != null && reservationToken == null) {
                return;
            }
            written = UpdatePreconditions.submitRun(
                    data.updates(),
                    preconditions,
                    kind,
                    ask.services(),
                    replaceLocal,
                    who.actor(),
                    delay,
                    reservationToken);
        }
        log.info(
                "run submitted: actor=\"{}\" kind={} request={} services=\"{}\"",
                who.name(),
                kind,
                written.id(),
                ask.services() == null ? "" : String.join(", ", ask.services()));
        final List<String> scope = data.updates().scopeOf(written.id());
        Journaling.line(ctx, new JournalDetail.RunAsked(written.id(), written.kind(), scope));
        final @Nullable PackOfferView packOffer = kind == UpdateKind.LIVE_SWAP
                ? PackOfferView.forRun(written.id(), data.updates(), data.packOffers())
                : null;
        ctx.status(202)
                .json(describe(
                        written, scope, scope, RunRecord.EMPTY, null, actors.resolve(written.actor()), packOffer));
    }

    private UpdateRequest submitLiveSwap(final Ask ask, final Actor actor, final Duration delay) {
        if (ask.packPublicationId() == null
                || ask.packSha1() == null
                || ask.packSha1().isBlank()) {
            throw new BadRequestResponse("LIVE_SWAP requires packPublicationId and packSha1");
        }
        final PackEligibility eligibility = Objects.requireNonNull(packEligibility, "packEligibility");
        final Optional<PublishedPack> current = eligibility.mainPublication();
        if (current.isPresent()
                && current.get().publicationId() != null
                && (!ask.packPublicationId().equals(current.get().publicationId())
                        || !ask.packSha1().equalsIgnoreCase(current.get().sha1()))) {
            throw new RequestRefused(409, ANSWER.packChanged(), "PACK_CHANGED", false);
        }
        final PackEligibility.ActionEligibility check = eligibility.apply();
        if (!check.eligible() || current.isEmpty() || current.get().publicationId() == null) {
            final GameTexts.PackBlockReason reason = check.reasons().isEmpty()
                    ? GameTexts.PackBlockReason.NO_PUBLISHED_PACK
                    : PackApi.toTextReason(check.reasons().getFirst());
            throw new RequestRefused(409, ANSWER.packIneligible(reason), "PACK_INELIGIBLE", false);
        }
        final PublishedPack target = current.get();
        return data.updates()
                .submit(
                        StewardRequest.LiveSwap.manual(Objects.requireNonNull(target.publicationId()), target.sha1()),
                        List.of("smp"),
                        actor,
                        delay);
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
        if (cancelled.get().kind() == UpdateKind.UPDATE) {
            UpdatePreconditions.clearRun(preconditions, cancelled.get().id());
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
     * @param recordedServices every service recorded on the run across {@code run_service} and service-bearing steps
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
            List<String> recordedServices,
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
            @Nullable ActorRef actor,
            @Nullable PackOfferView packOffer) {}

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
            final List<String> recordedServices,
            final List<RunStep.Row> steps,
            final @Nullable PackOfferView packOffer) {
        return describeRun(
                request,
                scope,
                recordedServices,
                request.stage(),
                steps.stream().map(Step::summaryOf).toList(),
                RunSummary.of(request.status(), steps),
                null,
                actor,
                packOffer);
    }

    Run describe(final UpdateRequest request) {
        final UpdateDirectory updates = data.updates();
        final @Nullable PackOfferView packOffer = request.kind() == UpdateKind.LIVE_SWAP
                ? PackOfferView.forRun(request.id(), updates, data.packOffers())
                : null;
        return describe(
                request,
                updates.scopeOf(request.id()),
                updates.recordedServicesOf(request.id()),
                updates.recordOf(request.id()),
                null,
                actors.resolve(request.actor()),
                packOffer);
    }

    /** Returns the run with its scope and its steps as {@code updates} holds them. */
    public static Run describe(final UpdateDirectory updates, final UpdateRequest request) {
        return describe(
                request,
                updates.scopeOf(request.id()),
                updates.recordedServicesOf(request.id()),
                updates.recordOf(request.id()),
                null,
                ActorRef.unnamed(request.actor()),
                null);
    }

    /** Returns the run for {@code scope}, and an empty scope means the whole network. */
    public static Run describe(final UpdateRequest request, final List<String> scope, final RunRecord record) {
        final List<String> runServices = new ArrayList<>(scope);
        runServices.addAll(request.moving());
        return describe(
                request,
                scope,
                RecordedServices.of(request.kind(), runServices, record.steps()),
                record,
                null,
                ActorRef.unnamed(request.actor()),
                null);
    }

    private static Run describe(
            final UpdateRequest request,
            final List<String> scope,
            final List<String> recordedServices,
            final RunRecord record,
            final @Nullable String restoreArchive,
            final ActorRef actor,
            final @Nullable PackOfferView packOffer) {
        return describeRun(
                request,
                scope,
                recordedServices,
                record.stage(),
                record.steps().stream().map(Step::of).toList(),
                RunSummary.of(request.status(), record.steps()),
                restoreArchive,
                actor,
                packOffer);
    }

    private static Run describeRun(
            final UpdateRequest request,
            final List<String> scope,
            final List<String> recordedServices,
            final @Nullable RunStage stage,
            final List<Step> steps,
            final RunSummary summary,
            final @Nullable String restoreArchive,
            final ActorRef actor,
            final @Nullable PackOfferView packOffer) {
        return new Run(
                request.id(),
                request.kind(),
                request.status(),
                request.actor().kind(),
                Objects.requireNonNullElse(request.actor().id(), ""),
                scope,
                recordedServices,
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
                actor,
                packOffer);
    }

    /**
     * The body of {@code POST /api/updates}.
     *
     * @param replaceLocal for an update, true confirms that the update replaces builds made on the host
     * @param packPublicationId for a live swap, exact published main pack publication id approved by the admin
     * @param packSha1 for a live swap, exact published main pack SHA-1 approved by the admin
     * @param precondition for an update, opaque reviewed plan precondition revalidated before enqueue and execution
     */
    public record Ask(
            @Nullable String kind,
            @Nullable Long delaySeconds,
            @Nullable List<String> services,
            @Nullable Boolean replaceLocal,
            @Nullable Long packPublicationId,
            @Nullable String packSha1,
            @Nullable String precondition) {

        public Ask(
                final @Nullable String kind,
                final @Nullable Long delaySeconds,
                final @Nullable List<String> services,
                final @Nullable Boolean replaceLocal) {
            this(kind, delaySeconds, services, replaceLocal, null, null, null);
        }
    }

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
