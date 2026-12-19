package eu.nordtal.season.steward.settings;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.nordtal.season.common.Sha256;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.PackSaveReceipt;
import eu.nordtal.season.database.inbox.SettingsChange;
import eu.nordtal.season.database.message.MessageOverrideStore;
import eu.nordtal.season.database.setting.RestartMarkStore;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.internalapi.agent.AgentClient;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.steward.PackagedCatalog;
import eu.nordtal.season.steward.pack.PackWatch;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;

/**
 * Serves the setting groups of every process and saves changed values as rows.
 * The running server of the group tries a change first. It takes a change at once when its group is live, else at
 * its next start.
 */
public final class SettingsApi {

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();

    /** Records a pending container restart after a non-live setting or plugin file save commits. */
    @FunctionalInterface
    public interface RestartMarker {

        RestartMarker NOOP = (service, kind, key, actor) -> {};

        void mark(String service, RestartMarkStore.SourceKind kind, String key, Actor actor);
    }

    private final SettingStore store;
    private final PackagedCatalog catalog;
    private final MessageOverrideStore overrides;
    private final ServerTrial trial;
    private final RestartMarker restartMarker;
    private volatile @Nullable DataSource trackDataSource;

    public SettingsApi(
            final SettingStore store,
            final AgentClient agent,
            final MessageOverrideStore overrides,
            final ServerTrial trial) {
        this(store, PackagedCatalog.uncached(agent), overrides, trial, null, RestartMarker.NOOP);
    }

    public SettingsApi(
            final SettingStore store,
            final PackagedCatalog catalog,
            final MessageOverrideStore overrides,
            final ServerTrial trial) {
        this(store, catalog, overrides, trial, null, RestartMarker.NOOP);
    }

    public SettingsApi(
            final SettingStore store,
            final PackagedCatalog catalog,
            final MessageOverrideStore overrides,
            final ServerTrial trial,
            final @Nullable DataSource trackDataSource) {
        this(store, catalog, overrides, trial, trackDataSource, RestartMarker.NOOP);
    }

    public SettingsApi(
            final SettingStore store,
            final PackagedCatalog catalog,
            final MessageOverrideStore overrides,
            final ServerTrial trial,
            final @Nullable DataSource trackDataSource,
            final RestartMarker restartMarker) {
        this.store = store;
        this.catalog = catalog;
        this.overrides = overrides;
        this.trial = trial;
        this.trackDataSource = trackDataSource;
        this.restartMarker = java.util.Objects.requireNonNull(restartMarker, "restartMarker");
    }

    /** Binds the database used to validate coupled milestone saves against stored live track rows. */
    public void bindTrackDataSource(final @Nullable DataSource dataSource) {
        this.trackDataSource = dataSource;
    }

    /** Reads one published setting group as its typed form document, or empty when unpublished. */
    public java.util.Optional<SettingsDocument.Document> readGroup(final String service, final String name) {
        return store.group(service, name).map(group -> documentOf(group).document());
    }

    /** Answers every group with its changed values, read in one query, so a search or an index asks nothing else. */
    public void list(final Context ctx) {
        ctx.json(summaries());
    }

    /** Returns every group with its changed values and environment-pinned paths. */
    public List<SettingsDocument.Location> summaries() {
        final List<SettingStore.Group> groups = store.groups();
        final Map<String, List<SettingStore.Value>> stored = overridesByGroup(groups);
        return groups.stream()
                .map(group -> SettingsDocument.of(
                                group,
                                stored.getOrDefault(group.service() + "/" + group.name(), List.of()),
                                key -> null)
                        .location())
                .toList();
    }

    /** Fingerprint of one setting group for the live settings topic, covering stored rows, secrets and env locks. */
    public record GroupVersion(
            String service,
            String name,
            boolean live,
            @Nullable String problem,
            String revision,
            List<String> environment,
            String environmentHash,
            String schemaHash,
            String defaultsHash) {}

    /**
     * Returns the live version snapshot of every setting group.
     * Covers each group's full stored-row revision (secrets included), schema and default hashes, problem state and
     * merged consumer environment locks.
     */
    public List<GroupVersion> liveVersions() {
        final List<SettingStore.Group> groups = store.groups();
        final Map<String, List<SettingStore.Value>> stored = overridesByGroup(groups);
        return groups.stream()
                .map(group -> new GroupVersion(
                        group.service(),
                        group.name(),
                        group.live(),
                        group.problem(),
                        SettingsDocument.revisionOf(
                                stored.getOrDefault(group.service() + "/" + group.name(), List.of())),
                        group.environment().stream().sorted().toList(),
                        Sha256.hex(group.environmentOverrides().toString()),
                        Sha256.hex(group.schema()),
                        Sha256.hex(group.defaults())))
                .toList();
    }

    private Map<String, List<SettingStore.Value>> overridesByGroup(final List<SettingStore.Group> groups) {
        final Map<String, List<SettingStore.Value>> stored = new HashMap<>();
        for (final SettingStore.Value value : store.overrides(
                groups.stream().map(SettingStore.Group::service).distinct().toList())) {
            stored.computeIfAbsent(value.service() + "/" + value.group(), key -> new ArrayList<>())
                    .add(value);
        }
        return stored;
    }

    public void one(final Context ctx) {
        ctx.json(documentOf(groupOf(ctx)).document());
    }

    /** Returns the default Discord announcement channel per language tag from {@code discord-bot/access}. */
    public Map<String, String> announcementChannels() {
        final SettingStore.Group group = store.group("discord-bot", "access").orElse(null);
        if (group == null) {
            return Map.of();
        }
        final var languages = documentOf(group).document().values().get("languages");
        if (languages == null || !languages.isJsonArray()) {
            return Map.of();
        }
        final Map<String, String> result = new LinkedHashMap<>();
        for (final var element : languages.getAsJsonArray()) {
            if (!element.isJsonObject()) {
                continue;
            }
            final JsonObject entry = element.getAsJsonObject();
            final String tag = textField(entry, "tag");
            final String channel = textField(entry, "announcement-channel");
            if (!tag.isEmpty() && !channel.isEmpty()) {
                result.put(tag, channel);
            }
        }
        return Map.copyOf(result);
    }

    private static String textField(final JsonObject object, final String key) {
        final var value = object.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString().trim() : "";
    }

    /** The answer of a save: stored group, reload status, optional pack watch, and generated keys. */
    public record Saved(
            SettingsDocument.Document document,
            Reloading reload,
            @Nullable PackWatch packWatch,
            @Nullable Map<String, String> generatedKeys) {

        public Saved(final SettingsDocument.Document document, final Reloading reload) {
            this(document, reload, null, null);
        }

        public Saved(
                final SettingsDocument.Document document, final Reloading reload, final @Nullable PackWatch packWatch) {
            this(document, reload, packWatch, null);
        }
    }

    /** One group inside a batch save request. */
    public record GroupSaveRequest(
            String service,
            String name,
            String revision,
            JsonObject changes,
            @Nullable String counterpartRevision) {

        public GroupSaveRequest(
                final String service, final String name, final String revision, final JsonObject changes) {
            this(service, name, revision, changes, null);
        }
    }

    /** Atomic batch save request for several setting groups at once. */
    public record BatchSaveRequest(List<GroupSaveRequest> groups) {}

    /** Answer of an atomic batch save: every saved group in request order and optional pack watch receipt. */
    public record BatchSaved(List<Saved> groups, @Nullable PackWatch packWatch) {

        public BatchSaved(final List<Saved> groups) {
            this(groups, null);
        }
    }

    /** Writes the changed values as rows when the revision matches, and answers {@link Saved}. */
    public void save(final Context ctx, final Actor actor) {
        final SettingStore.Group group = groupOf(ctx);
        final JsonObject body = bodyOf(ctx.body());
        final JsonElement revision = body.get("revision");
        final JsonElement changes = body.get("changes");
        if (revision == null || !revision.isJsonPrimitive() || changes == null || !changes.isJsonObject()) {
            throw new BadRequestResponse("a save sends the revision it read and its changes");
        }
        if (CoupledTrackSave.isCoupled(group.service(), group.name())) {
            final JsonElement counterpart = body.get("counterpartRevision");
            final @Nullable String counterpartRev =
                    counterpart != null && counterpart.isJsonPrimitive() ? counterpart.getAsString() : null;
            final BatchSaved coupled = CoupledTrackSave.execute(
                    List.of(new GroupSaveRequest(
                            group.service(),
                            group.name(),
                            revision.getAsString(),
                            changes.getAsJsonObject(),
                            counterpartRev)),
                    actor,
                    store,
                    trackDataSource,
                    trial,
                    this::documentOf,
                    SettingsApi::outcomeOf);
            if (!changes.getAsJsonObject().isEmpty()) {
                markRestartIfNeeded(store.group(group.service(), group.name()).orElse(group), actor);
            }
            ctx.json(coupled.groups().getFirst());
            return;
        }
        final SettingsDocument document = documentOf(group);
        if (!document.revision().equals(revision.getAsString())) {
            throw new RequestRefused(409, ANSWER.settingsChanged(group.service(), group.name()));
        }
        final Map<String, @Nullable String> rows = document.rowsFor(changes.getAsJsonObject());
        final JsonObject merged = document.requireRules(rows);
        GroupChecks.check(group, merged, store);
        final ServerTrial.Verdict verdict = trial.ask(group.service(), changeOf(group, rows), actor);
        if (verdict.kind() == ServerTrial.Verdict.Kind.REFUSED) {
            throw verdict.refusal() == null
                    ? new RequestRefused(422, ANSWER.settingsRefused(""))
                    : SettingsRefusal.ofServer(verdict.refusal());
        }
        final @Nullable PackWatch packWatch = commitSingle(group, rows, revision.getAsString(), actor);
        final SettingStore.Group now =
                store.group(group.service(), group.name()).orElse(group);
        if (!rows.isEmpty()) {
            markRestartIfNeeded(now, actor);
        }
        ctx.json(new Saved(
                documentOf(now).document(),
                outcomeOf(now, verdict.kind() == ServerTrial.Verdict.Kind.UNANSWERED),
                packWatch));
    }

    private @Nullable PackWatch commitSingle(
            final SettingStore.Group group,
            final Map<String, @Nullable String> rows,
            final String revision,
            final Actor actor) {
        if ("smp".equals(group.service()) && "wheel".equals(group.name())) {
            final java.util.Optional<PackSaveReceipt> receipt = store.changeWithReceipt(
                    group.service(),
                    group.name(),
                    rows,
                    actor,
                    held -> SettingsDocument.revisionOf(held).equals(revision));
            if (receipt.isEmpty()) {
                throw new RequestRefused(409, ANSWER.settingsChanged(group.service(), group.name()));
            }
            return PackWatch.of(receipt.get());
        }
        final boolean written = store.change(
                group.service(),
                group.name(),
                rows,
                actor,
                held -> SettingsDocument.revisionOf(held).equals(revision));
        if (!written) {
            throw new RequestRefused(409, ANSWER.settingsChanged(group.service(), group.name()));
        }
        return null;
    }

    /** Parses the groups of an atomic batch save request. */
    public List<GroupSaveRequest> parseBatch(final String rawBody) {
        final JsonObject body = bodyOf(rawBody);
        final JsonElement groupsEl = body.get("groups");
        if (groupsEl == null
                || !groupsEl.isJsonArray()
                || groupsEl.getAsJsonArray().isEmpty()) {
            throw new BadRequestResponse("a batch save sends a non-empty groups array");
        }
        final List<GroupSaveRequest> items = new ArrayList<>();
        final Set<String> seen = new HashSet<>();
        for (final JsonElement element : groupsEl.getAsJsonArray()) {
            if (!element.isJsonObject()) {
                throw new BadRequestResponse("each entry of groups must be a JSON object");
            }
            final JsonObject obj = element.getAsJsonObject();
            final JsonElement service = obj.get("service");
            final JsonElement name = obj.get("name");
            final JsonElement revision = obj.get("revision");
            final JsonElement changes = obj.get("changes");
            if (service == null
                    || !service.isJsonPrimitive()
                    || name == null
                    || !name.isJsonPrimitive()
                    || revision == null
                    || !revision.isJsonPrimitive()
                    || changes == null
                    || !changes.isJsonObject()) {
                throw new BadRequestResponse("each group save sends service, name, revision and changes");
            }
            final String serviceName = service.getAsString();
            final String groupName = name.getAsString();
            if (!seen.add(serviceName + "/" + groupName)) {
                throw new BadRequestResponse("duplicate group in batch save: " + serviceName + "/" + groupName);
            }
            final JsonElement counterpart = obj.get("counterpartRevision");
            final @Nullable String counterpartRev =
                    counterpart != null && counterpart.isJsonPrimitive() ? counterpart.getAsString() : null;
            items.add(new GroupSaveRequest(
                    serviceName, groupName, revision.getAsString(), changes.getAsJsonObject(), counterpartRev));
        }
        return items;
    }

    private record PreparedBatch(
            SettingStore.Group group, String revision, Map<String, @Nullable String> rows, JsonObject merged) {}

    /** Validates and commits every group in {@code items} atomically in one transaction. */
    public BatchSaved saveBatch(final List<GroupSaveRequest> items, final Actor actor) {
        if (CoupledTrackSave.involvesCoupled(items)) {
            return saveCoupledBatch(items, actor);
        }
        final Map<String, JsonObject> pending = new LinkedHashMap<>();
        final List<PreparedBatch> prepared = prepareBatch(items, pending);
        for (final PreparedBatch entry : prepared) {
            checkBatchGroup(entry.group(), entry.merged(), pending);
        }
        final List<ServerTrial.Verdict> verdicts = new ArrayList<>(prepared.size());
        for (final PreparedBatch entry : prepared) {
            verdicts.add(trialForBatch(entry.group(), entry.rows(), actor));
        }
        final List<SettingStore.BatchChange> batch = prepared.stream()
                .map(entry -> new SettingStore.BatchChange(
                        entry.group().service(),
                        entry.group().name(),
                        entry.rows(),
                        held -> SettingsDocument.revisionOf(held).equals(entry.revision())))
                .toList();
        final boolean packAffecting = prepared.stream()
                .anyMatch(entry -> "smp".equals(entry.group().service())
                        && "wheel".equals(entry.group().name()));
        final @Nullable PackWatch packWatch = commitBatch(batch, actor, packAffecting);
        final List<Saved> saved = new ArrayList<>(prepared.size());
        for (int index = 0; index < prepared.size(); index++) {
            final SettingStore.Group group = prepared.get(index).group();
            final SettingStore.Group now =
                    store.group(group.service(), group.name()).orElse(group);
            if (!prepared.get(index).rows().isEmpty()) {
                markRestartIfNeeded(now, actor);
            }
            final boolean unchecked = verdicts.get(index).kind() == ServerTrial.Verdict.Kind.UNANSWERED;
            final boolean isWheel = "smp".equals(group.service()) && "wheel".equals(group.name());
            saved.add(new Saved(documentOf(now).document(), outcomeOf(now, unchecked), isWheel ? packWatch : null));
        }
        return new BatchSaved(saved, packWatch);
    }

    private BatchSaved saveCoupledBatch(final List<GroupSaveRequest> items, final Actor actor) {
        final BatchSaved coupled = CoupledTrackSave.execute(
                items, actor, store, trackDataSource, trial, this::documentOf, SettingsApi::outcomeOf);
        for (final GroupSaveRequest item : items) {
            if (!item.changes().isEmpty()) {
                store.group(item.service(), item.name())
                        .ifPresent(savedGroup -> markRestartIfNeeded(savedGroup, actor));
            }
        }
        return coupled;
    }

    private List<PreparedBatch> prepareBatch(
            final List<GroupSaveRequest> items, final Map<String, JsonObject> pending) {
        final List<PreparedBatch> prepared = new ArrayList<>(items.size());
        for (final GroupSaveRequest item : items) {
            final SettingStore.Group group = store.group(item.service(), item.name())
                    .orElseThrow(() -> new RequestRefused(404, ANSWER.noSettings(item.service(), item.name()))
                            .inSettingGroup(item.service(), item.name()));
            final SettingsDocument document = documentOf(group);
            if (!document.revision().equals(item.revision())) {
                throw new RequestRefused(409, ANSWER.settingsChanged(group.service(), group.name()))
                        .inSettingGroup(group.service(), group.name());
            }
            final Map<String, @Nullable String> rows;
            final JsonObject merged;
            try {
                rows = document.rowsFor(item.changes());
                merged = document.requireRules(rows);
            } catch (final SettingsRefusal refused) {
                throw refused.inGroup(group.service(), group.name());
            } catch (final RequestRefused refused) {
                throw refused.inSettingGroup(group.service(), group.name());
            }
            prepared.add(new PreparedBatch(group, item.revision(), rows, merged));
            pending.put(group.service() + "/" + group.name(), merged);
        }
        return prepared;
    }

    private @Nullable PackWatch commitBatch(
            final List<SettingStore.BatchChange> batch, final Actor actor, final boolean packAffecting) {
        if (!packAffecting) {
            store.changeAll(batch, actor).ifPresent(conflict -> {
                throw changedGroup(conflict);
            });
            return null;
        }
        final SettingStore.BatchResult outcome = store.changeAllWithReceipt(batch, actor);
        if (outcome.conflict() != null) {
            throw changedGroup(outcome.conflict());
        }
        return outcome.receipt() == null ? null : PackWatch.of(outcome.receipt());
    }

    private void checkBatchGroup(
            final SettingStore.Group group, final JsonObject merged, final Map<String, JsonObject> pending) {
        try {
            GroupChecks.check(group, merged, store, pending);
        } catch (final SettingsRefusal refused) {
            throw refused.inGroup(group.service(), group.name());
        } catch (final RequestRefused refused) {
            throw refused.inSettingGroup(group.service(), group.name());
        }
    }

    /** Refuses a batch whose group, named {@code service/name}, changed since it was read. */
    private static RequestRefused changedGroup(final String key) {
        final String[] parts = key.split("/", 2);
        final String name = parts.length > 1 ? parts[1] : "";
        return new RequestRefused(409, ANSWER.settingsChanged(parts[0], name)).inSettingGroup(parts[0], name);
    }

    private ServerTrial.Verdict trialForBatch(
            final SettingStore.Group group, final Map<String, @Nullable String> rows, final Actor actor) {
        final ServerTrial.Verdict verdict = trial.ask(group.service(), changeOf(group, rows), actor);
        if (verdict.kind() == ServerTrial.Verdict.Kind.REFUSED) {
            throw verdict.refusal() == null
                    ? new RequestRefused(422, ANSWER.settingsRefused("")).inSettingGroup(group.service(), group.name())
                    : SettingsRefusal.ofServer(verdict.refusal()).inGroup(group.service(), group.name());
        }
        return verdict;
    }

    static SettingsChange changeOf(final SettingStore.Group group, final Map<String, @Nullable String> rows) {
        final Map<String, String> values = new LinkedHashMap<>();
        final List<String> resets = new ArrayList<>();
        rows.forEach((path, value) -> {
            if (value == null) {
                resets.add(path);
            } else {
                values.put(path, value);
            }
        });
        return new SettingsChange(group.name(), values, resets);
    }

    private SettingStore.Group groupOf(final Context ctx) {
        final String service = ctx.pathParam("service");
        final String name = ctx.pathParam("name");
        return store.group(service, name).orElseThrow(() -> new RequestRefused(404, ANSWER.noSettings(service, name)));
    }

    private SettingsDocument documentOf(final SettingStore.Group group) {
        final List<SettingStore.Value> stored = store.overrides(List.of(group.service())).stream()
                .filter(value -> value.group().equals(group.name()))
                .toList();
        return SettingsDocument.of(group, stored, PluginNames.of(catalog, overrides, group.service()));
    }

    private void markRestartIfNeeded(final SettingStore.Group group, final Actor actor) {
        if (group.live()) {
            return;
        }
        final String key = group.service() + "/" + group.name();
        if (SettingStore.NETWORK.equals(group.service())) {
            final List<String> consumers = store.consumers(group.service(), group.name());
            if (!consumers.isEmpty()) {
                for (final String consumer : consumers) {
                    restartMarker.mark(consumer, RestartMarkStore.SourceKind.SETTING, key, actor);
                }
                return;
            }
        }
        restartMarker.mark(group.service(), RestartMarkStore.SourceKind.SETTING, key, actor);
    }

    private static Reloading outcomeOf(final SettingStore.Group group, final boolean unchecked) {
        final StewardTexts.Steward.Said words = StewardTexts.TEXTS.steward().said();
        final MessageRef said = unchecked
                ? words.settingUnchecked(group.service(), group.live())
                : words.setting(SettingStore.NETWORK.equals(group.service()), group.service(), group.live());
        return group.live() ? Reloading.applied(said) : Reloading.restartRequired(said);
    }

    private static JsonObject bodyOf(final String body) {
        try {
            final JsonElement parsed = JsonParser.parseString(body);
            if (parsed.isJsonObject()) {
                return parsed.getAsJsonObject();
            }
        } catch (final RuntimeException notJson) {
            // Answered below.
        }
        throw new BadRequestResponse("the body is a JSON object");
    }
}
