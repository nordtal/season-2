package eu.nordtal.season.database.update;

import static eu.nordtal.season.database.DatabaseMessages.MESSAGES;

import com.google.gson.JsonObject;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.Outcome;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.database.inbox.Schedule;
import eu.nordtal.season.database.inbox.StewardRequest;
import eu.nordtal.season.messages.Refused;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.jdbi.v3.core.Jdbi;
import org.jspecify.annotations.Nullable;

final class JdbiUpdateDirectory implements UpdateDirectory {

    /** The unique index that allows one open run. */
    private static final String ONE_OPEN = "steward_inbox_one_open";

    private final Jdbi jdbi;
    private final UpdateDao dao;
    private final JdbiRunRecorder recorder;
    private final RunStepDao steps;
    private final Inbox<StewardRequest> inbox;
    private final RunKeysetReader keyset;

    JdbiUpdateDirectory(final DataSource dataSource, final BooleanSupplier current) {
        Objects.requireNonNull(dataSource, "dataSource");
        this.jdbi = Jdbis.over(dataSource);
        this.dao = jdbi.onDemand(UpdateDao.class);
        this.steps = jdbi.onDemand(RunStepDao.class);
        this.recorder = new JdbiRunRecorder(dataSource, Objects.requireNonNull(current, "current"));
        this.inbox = Inbox.over(dataSource, StewardRequest.TABLE);
        this.keyset = new RunKeysetReader(jdbi, recorder);
    }

    /**
     * Writes a request only when no other run is open and none of its services is held.
     * The unique index refuses a second open run. Holds change only while a run is open.
     */
    @Override
    public UpdateRequest submit(
            final StewardRequest request,
            final @Nullable List<String> services,
            final Actor actor,
            final @Nullable Duration delay) {
        return submit(request, services, actor, delay, ignored -> {});
    }

    @Override
    public UpdateRequest submit(
            final StewardRequest request,
            final @Nullable List<String> services,
            final Actor actor,
            final @Nullable Duration delay,
            final java.util.function.LongConsumer beforeCommit) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(beforeCommit, "beforeCommit");
        final List<String> scope = UpdateDirectory.cleaned(services);
        if (request instanceof StewardRequest.RemovePlugin && scope.size() != 1) {
            throw new IllegalArgumentException("a plugin is removed from exactly one server, not " + scope);
        }
        if (request instanceof StewardRequest.Down && !scope.isEmpty()) {
            final List<String> held = dao.holds().stream()
                    .map(ServiceHold::service)
                    .filter(scope::contains)
                    .toList();
            if (!held.isEmpty()) {
                throw new Refused(UpdateRefusal.ALREADY_HELD, MESSAGES.update().alreadyHeld(List.copyOf(held)));
            }
        }
        // A negative delay means now.
        final Duration wait = delay == null || delay.isNegative() ? Duration.ZERO : delay;
        try {
            // The services are written with the row, so the agent never claims a run without its scope.
            return run(jdbi.inTransaction(handle -> {
                final long id = inbox.submitWithin(handle, request, actor, Schedule.after(wait))
                        .id();
                handle.attach(UpdateDao.class).named(id, scope.toArray(String[]::new));
                beforeCommit.accept(id);
                return id;
            }));
        } catch (final RuntimeException refused) {
            if (!String.valueOf(refused.getMessage()).contains(ONE_OPEN)) {
                throw refused;
            }
            final UpdateRequest open = dao.open().orElseThrow(() -> refused);
            throw new Refused(UpdateRefusal.RUN_OPEN, MESSAGES.update().runOpen(open.id(), open.kind(), open.status()));
        }
    }

    @Override
    public UpdateRequest record(
            final StewardRequest request,
            final List<String> services,
            final Actor actor,
            final UpdateStatus status,
            final Duration took) {
        if (status != UpdateStatus.DONE && status != UpdateStatus.FAILED) {
            throw new IllegalArgumentException("A run is written as DONE or FAILED, not as " + status);
        }
        final Outcome outcome = status == UpdateStatus.DONE ? Outcome.done(null) : Outcome.failed(null);
        final Duration elapsed = took.isNegative() ? Duration.ZERO : took;
        final String[] scope = UpdateDirectory.cleaned(services).toArray(String[]::new);
        final String stage = (status == UpdateStatus.DONE ? RunStage.DONE : RunStage.FAILED).name();
        return run(jdbi.inTransaction(handle -> {
            final long id =
                    inbox.recordWithin(handle, request, actor, outcome, elapsed).id();
            final UpdateDao txDao = handle.attach(UpdateDao.class);
            txDao.named(id, scope);
            txDao.recorded(id, stage);
            return id;
        }));
    }

    private UpdateRequest run(final long id) {
        return dao.find(id).orElseThrow(() -> new IllegalStateException("run " + id + " is gone"));
    }

    @Override
    public List<String> scopeOf(final long id) {
        return dao.scope(id);
    }

    @Override
    public Map<Long, List<String>> scopesOf(final Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        final Map<Long, List<String>> grouped = new HashMap<>();
        for (final UpdateDao.ScopeRow row : dao.scopes(ids.toArray(Long[]::new))) {
            grouped.computeIfAbsent(row.run(), ignored -> new ArrayList<>()).add(row.service());
        }
        return grouped;
    }

    @Override
    public List<String> recordedServicesOf(final long id) {
        return recordedServicesOf(List.of(id)).getOrDefault(id, List.of());
    }

    @Override
    public Map<Long, List<String>> recordedServicesOf(final Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        final List<Long> list = List.copyOf(ids);
        return jdbi.withHandle(handle -> RunKeysetReader.recordedServices(handle, list));
    }

    @Override
    public RunQuery.KeysetPage queryRuns(final RunQuery query) {
        return keyset.read(Objects.requireNonNull(query, "query"));
    }

    @Override
    public List<ServiceHold> holds() {
        return dao.holds();
    }

    @Override
    public void hold(final String service, final Actor heldBy, final @Nullable Long requestId) {
        dao.hold(service, heldBy.kind().name(), heldBy.id(), requestId);
    }

    @Override
    public void release(final String service) {
        dao.release(service);
    }

    @Override
    public Optional<StewardRequest> requestOf(final long id) {
        return inbox.find(id).map(Request::payload);
    }

    @Override
    public Optional<UpdateRequest> find(final long id) {
        return dao.find(id);
    }

    @Override
    public Optional<UpdateRequest> lastFailed(final String service) {
        final String sql = UpdateDao.RUN + "WHERE r.status = 'FAILED' AND "
                + RecordedServices.existsService("r", "service") + " ORDER BY r.id DESC LIMIT 1";
        return jdbi.withHandle(handle -> handle.createQuery(sql)
                .bind("service", Objects.requireNonNull(service, "service"))
                .map(new UpdateRequestMapper())
                .findOne());
    }

    @Override
    public List<UpdateRequest> recent(final int limit) {
        return dao.recent(Math.max(1, limit));
    }

    @Override
    public List<UpdateRequest> recent(final Set<UpdateKind> kinds, final @Nullable Long before, final int limit) {
        return searchRuns(kinds, before, "", false, limit);
    }

    @Override
    public List<UpdateRequest> searchRuns(
            final Set<UpdateKind> kinds,
            final @Nullable Long cursor,
            final String search,
            final boolean ascending,
            final int limit) {
        final String @Nullable [] names =
                kinds.isEmpty() ? null : kinds.stream().map(Enum::name).toArray(String[]::new);
        final @Nullable String pattern = search.isBlank()
                ? null
                : "%" + search.trim().replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        return dao.searchRuns(names, cursor, pattern, ascending, Math.max(1, limit));
    }

    @Override
    public boolean hasRunSince(final UpdateKind kind, final Instant since) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(since, "since");
        return dao.hasRunSince(kind.name(), since);
    }

    @Override
    public Map<String, CataloguedArchive> cataloguedArchives(final Collection<String> files) {
        return recorder.cataloguedArchives(files);
    }

    @Override
    public List<UpdateRequest> since(final long id) {
        return dao.since(id);
    }

    @Override
    public long latestId() {
        return dao.latestId();
    }

    @Override
    public List<UpdateRequest> finishedWithin(final Duration window) {
        Objects.requireNonNull(window, "window");
        return dao.finishedWithin(Math.max(0L, window.toSeconds()));
    }

    @Override
    public Optional<UpdateRequest> lastSuccessfulBackup(final Duration within) {
        Objects.requireNonNull(within, "within");
        return dao.lastSavingBackup(Math.max(0L, within.toSeconds()));
    }

    @Override
    public Optional<UpdateRequest> claimNext() {
        return inbox.claim().map(request -> run(request.id()));
    }

    /** Settles a running request atomically with its final stage so concurrent takeover settles at most once. */
    @Override
    public Optional<UpdateRequest> finish(final long id, final RunStage stage) {
        if (!Objects.requireNonNull(stage, "stage").isFinished() || stage == RunStage.CANCELLED) {
            throw new IllegalArgumentException(
                    "A claimed request finishes done, with nothing to do or failed, not " + stage);
        }
        final String status = stage == RunStage.FAILED ? UpdateStatus.FAILED.name() : UpdateStatus.DONE.name();
        final Optional<Long> settled =
                jdbi.inTransaction(handle -> handle.attach(UpdateDao.class).finish(id, status, stage.name()));
        return settled.map(this::run);
    }

    @Override
    public boolean progress(final long id, final RunStage stage) {
        return dao.progress(id, Objects.requireNonNull(stage, "stage").name()).isPresent();
    }

    @Override
    public Optional<UpdateRequest> startCountdown(
            final long id, final Duration length, final java.util.Collection<String> moving) {
        Objects.requireNonNull(length, "length");
        return dao.startCountdown(id, Math.max(0L, length.toSeconds()), moving.toArray(String[]::new))
                .map(this::run);
    }

    @Override
    public boolean commitCountdown(final long id) {
        return dao.commitCountdown(id).isPresent();
    }

    @Override
    public Optional<UpdateRequest> countingDown() {
        return dao.countingDown();
    }

    @Override
    public Optional<UpdateRequest> cancelCountdown() {
        return dao.cancelCountdown(null).map(this::run);
    }

    @Override
    public Optional<UpdateRequest> cancelCountdown(final long id) {
        return dao.cancelCountdown(id).map(this::run);
    }

    @Override
    public Optional<UpdateRequest> running() {
        return dao.running();
    }

    @Override
    public Optional<UpdateRequest> lastSwitch() {
        return dao.lastSwitch();
    }

    @Override
    public Optional<UpdateRequest> lastStartedSwitch() {
        return dao.lastStartedSwitch();
    }

    @Override
    public Optional<UpdateRequest> lastHandStart(final String service, final @Nullable Instant since) {
        return dao.lastHandStart(Objects.requireNonNull(service, "service"), since);
    }

    @Override
    public Optional<UpdateRequest> open() {
        return dao.open();
    }

    @Override
    public Optional<Instant> nextDue() {
        return inbox.nextDue();
    }

    @Override
    public int settleOrphans(final java.util.function.Predicate<String> stillRunning) {
        Objects.requireNonNull(stillRunning, "stillRunning");
        final List<Long> spared = dao.handed().stream()
                .filter(handed -> stillRunning.test(handed.runner()))
                .map(UpdateDao.Handed::id)
                .toList();
        return jdbi.inTransaction(handle -> {
            final int settled = handle.attach(UpdateDao.class).settleOrphans(spared.toArray(Long[]::new));
            recorder.failed(handle);
            return settled;
        });
    }

    @Override
    public boolean handOver(final long id, final String runner) {
        return dao.handOver(id, Objects.requireNonNull(runner, "runner")) == 1;
    }

    @Override
    public Optional<String> runnerOf(final long id) {
        return dao.runnerOf(id);
    }

    @Override
    public Optional<String> handedTo() {
        return dao.handed().stream().map(UpdateDao.Handed::runner).findFirst();
    }

    @Override
    public Optional<String> carry(final long id) {
        return inbox.carry(id).map(row -> {
            final JsonObject carried = new JsonObject();
            carried.add("row", Json.tree(row));
            carried.add("services", Json.tree(steps.services(id)));
            return carried.toString();
        });
    }

    @Override
    public void putBack(final String carried) {
        final JsonObject row =
                Json.tree(Objects.requireNonNull(carried, "carried")).getAsJsonObject();
        final String inboxRow = row.get("row").toString();
        final String services = row.get("services").toString();
        jdbi.useTransaction(handle -> {
            inbox.putBackWithin(handle, inboxRow);
            handle.attach(RunStepDao.class).services(services);
            recorder.failed(handle);
        });
    }

    @Override
    public RunRecorder recorder() {
        return recorder;
    }

    @Override
    public RunRecord recordOf(final long run) {
        return recorder.record(run);
    }

    @Override
    public Map<Long, List<RunStep.Row>> stepSummariesOf(final Collection<Long> ids) {
        return recorder.stepSummaries(ids);
    }

    @Override
    public List<RunProgress.Step> stepsOf(final UpdateRequest run) {
        return recorder.steps(run.id());
    }
}
