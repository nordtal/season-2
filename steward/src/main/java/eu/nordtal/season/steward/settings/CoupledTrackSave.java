package eu.nordtal.season.steward.settings;

import com.google.gson.JsonObject;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.PackSaveReceipt;
import eu.nordtal.season.database.game.TrackLock;
import eu.nordtal.season.database.game.TrackStateStore;
import eu.nordtal.season.database.inbox.SettingsChange;
import eu.nordtal.season.database.setting.SettingRevisions;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.steward.pack.PackWatch;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.jdbi.v3.core.Handle;
import org.jspecify.annotations.Nullable;

/**
 * Coordinates coupled {@code smp/milestones} and {@code smp/custom-border} saves.
 * Allocates server-owned keys, trials the exact merged pair outside any database transaction, then locks both setting
 * groups and {@link TrackLock} in deterministic order for re-validation and atomic commit.
 */
final class CoupledTrackSave {

    static final String MILESTONES_ID = "smp/milestones";
    static final String BORDER_ID = "smp/custom-border";
    private static final List<String> COUPLED_LOCKS = List.of(BORDER_ID, MILESTONES_ID);

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();

    private CoupledTrackSave() {}

    static boolean involvesCoupled(final List<SettingsApi.GroupSaveRequest> items) {
        return items.stream().anyMatch(item -> isCoupled(item.service(), item.name()));
    }

    static boolean isCoupled(final String service, final String name) {
        final String id = service + "/" + name;
        return MILESTONES_ID.equals(id) || BORDER_ID.equals(id);
    }

    record PreparedGroup(
            SettingStore.Group group,
            String revision,
            @Nullable String counterpartRevision,
            Map<String, @Nullable String> rows,
            JsonObject merged,
            Map<String, String> generatedKeys) {

        String id() {
            return group.service() + "/" + group.name();
        }
    }

    record StoredSnapshot(
            List<TrackStateStore.StoredMilestoneRow> milestones, List<TrackStateStore.StoredObjectiveRow> objectives) {

        static final StoredSnapshot EMPTY = new StoredSnapshot(List.of(), List.of());
    }

    static SettingsApi.BatchSaved execute(
            final List<SettingsApi.GroupSaveRequest> items,
            final Actor actor,
            final SettingStore store,
            final @Nullable DataSource dataSource,
            final ServerTrial trial,
            final java.util.function.Function<SettingStore.Group, SettingsDocument> documentReader,
            final java.util.function.BiFunction<SettingStore.Group, Boolean, Reloading> outcomeReader) {
        final StoredSnapshot preStored = readStored(dataSource);
        final @Nullable String preBorderRev = currentRevision(store, "smp", "custom-border");
        final @Nullable String preMilestonesRev = currentRevision(store, "smp", "milestones");
        final List<PreparedGroup> prepared = new ArrayList<>(items.size());
        final Map<String, JsonObject> pending = new LinkedHashMap<>();
        final Map<String, String> allGeneratedKeys = new LinkedHashMap<>();

        for (final SettingsApi.GroupSaveRequest item : items) {
            final PreparedGroup entry = prepareOne(item, store, documentReader, preStored);
            prepared.add(entry);
            pending.put(entry.id(), entry.merged());
            allGeneratedKeys.putAll(entry.generatedKeys());
        }
        validatePreTx(prepared, pending, store, preStored, allGeneratedKeys);
        final Map<String, ServerTrial.Verdict> verdicts = runTrials(prepared, trial, actor, allGeneratedKeys);
        final boolean packAffecting = prepared.stream()
                .anyMatch(entry -> "smp".equals(entry.group().service())
                        && "wheel".equals(entry.group().name()));
        final @Nullable PackSaveReceipt receipt = commitLocked(
                prepared, actor, store, preBorderRev, preMilestonesRev, verdicts, allGeneratedKeys, packAffecting);
        final @Nullable PackWatch packWatch = receipt == null ? null : PackWatch.of(receipt);

        final List<SettingsApi.Saved> saved = new ArrayList<>(prepared.size());
        for (final PreparedGroup entry : prepared) {
            final SettingStore.Group now =
                    store.group(entry.group().service(), entry.group().name()).orElse(entry.group());
            final ServerTrial.Verdict verdict = verdicts.getOrDefault(entry.id(), ServerTrial.Verdict.UNASKED);
            final boolean unchecked = verdict.kind() == ServerTrial.Verdict.Kind.UNANSWERED;
            final Map<String, String> keys = entry.generatedKeys().isEmpty() ? null : entry.generatedKeys();
            final boolean isWheel = "smp".equals(entry.group().service())
                    && "wheel".equals(entry.group().name());
            saved.add(new SettingsApi.Saved(
                    documentReader.apply(now).document(),
                    outcomeReader.apply(now, unchecked),
                    isWheel ? packWatch : null,
                    keys));
        }
        return new SettingsApi.BatchSaved(saved, packWatch);
    }

    private static PreparedGroup prepareOne(
            final SettingsApi.GroupSaveRequest item,
            final SettingStore store,
            final java.util.function.Function<SettingStore.Group, SettingsDocument> documentReader,
            final StoredSnapshot preStored) {
        final SettingStore.Group group = store.group(item.service(), item.name())
                .orElseThrow(() -> new RequestRefused(404, ANSWER.noSettings(item.service(), item.name()))
                        .inSettingGroup(item.service(), item.name()));
        final SettingsDocument document = documentReader.apply(group);
        if (!document.revision().equals(item.revision())) {
            throw new RequestRefused(409, ANSWER.settingsChanged(group.service(), group.name()))
                    .inSettingGroup(group.service(), group.name());
        }
        final boolean isMilestones = MILESTONES_ID.equals(group.service() + "/" + group.name());
        final JsonObject cleanChanges;
        final Map<String, String> generatedKeys;
        if (isMilestones) {
            try {
                final MilestoneKeys.Prepared allocated = MilestoneKeys.prepare(
                        item.changes(), document.document().values(), preStored.milestones(), preStored.objectives());
                cleanChanges = allocated.cleanChanges();
                generatedKeys = allocated.generatedKeys();
            } catch (final SettingsRefusal refused) {
                throw refused.inGroup(group.service(), group.name());
            }
        } else {
            cleanChanges = item.changes();
            generatedKeys = Map.of();
        }
        try {
            final Map<String, @Nullable String> rows = document.rowsFor(cleanChanges);
            final JsonObject merged = document.requireRules(rows);
            return new PreparedGroup(group, item.revision(), item.counterpartRevision(), rows, merged, generatedKeys);
        } catch (final SettingsRefusal refused) {
            throw refused.inGroup(group.service(), group.name()).withGeneratedKeys(generatedKeys);
        } catch (final RequestRefused refused) {
            throw refused.inSettingGroup(group.service(), group.name());
        }
    }

    private static void validatePreTx(
            final List<PreparedGroup> prepared,
            final Map<String, JsonObject> pending,
            final SettingStore store,
            final StoredSnapshot stored,
            final Map<String, String> generatedKeys) {
        final @Nullable JsonObject mergedMilestones =
                pending.getOrDefault(MILESTONES_ID, currentMerged(store, "smp", "milestones"));
        final @Nullable JsonObject mergedBorder =
                pending.getOrDefault(BORDER_ID, currentMerged(store, "smp", "custom-border"));
        final String overworldName =
                overworldNameOf(pending.getOrDefault("smp/worlds", currentMerged(store, "smp", "worlds")));
        for (final PreparedGroup entry : prepared) {
            if (MILESTONES_ID.equals(entry.id())) {
                MilestoneRules.validate(
                        entry.merged(),
                        mergedBorder,
                        overworldName,
                        stored.milestones(),
                        stored.objectives(),
                        generatedKeys);
            } else if (BORDER_ID.equals(entry.id())) {
                MilestoneRules.validateBorderAgainstMilestones(mergedMilestones, entry.merged(), overworldName);
            } else {
                try {
                    GroupChecks.check(entry.group(), entry.merged(), store, pending);
                } catch (final SettingsRefusal refused) {
                    throw refused.inGroup(entry.group().service(), entry.group().name());
                } catch (final RequestRefused refused) {
                    throw refused.inSettingGroup(
                            entry.group().service(), entry.group().name());
                }
            }
        }
    }

    private static Map<String, ServerTrial.Verdict> runTrials(
            final List<PreparedGroup> prepared,
            final ServerTrial trial,
            final Actor actor,
            final Map<String, String> generatedKeys) {
        final Map<String, ServerTrial.Verdict> verdicts = new LinkedHashMap<>();
        PreparedGroup milestones = null;
        PreparedGroup border = null;
        for (final PreparedGroup entry : prepared) {
            if (MILESTONES_ID.equals(entry.id())) {
                milestones = entry;
            } else if (BORDER_ID.equals(entry.id())) {
                border = entry;
            }
        }
        if (milestones != null || border != null) {
            final PreparedGroup primary = milestones != null ? milestones : java.util.Objects.requireNonNull(border);
            final SettingsChange primaryChange = SettingsApi.changeOf(primary.group(), primary.rows());
            final List<SettingsChange> paired = new ArrayList<>();
            if (milestones != null && border != null) {
                paired.add(SettingsApi.changeOf(border.group(), border.rows()));
            } else if (milestones != null) {
                paired.add(new SettingsChange("custom-border", Map.of(), List.of()));
            } else {
                paired.add(new SettingsChange("milestones", Map.of(), List.of()));
            }
            final ServerTrial.Verdict verdict = trial.askPaired("smp", primaryChange, paired, actor);
            if (verdict.kind() == ServerTrial.Verdict.Kind.REFUSED) {
                throw refusedFromServer(primary, verdict, generatedKeys);
            }
            if (milestones != null) {
                verdicts.put(MILESTONES_ID, verdict);
            }
            if (border != null) {
                verdicts.put(BORDER_ID, verdict);
            }
        }
        for (final PreparedGroup entry : prepared) {
            if (MILESTONES_ID.equals(entry.id()) || BORDER_ID.equals(entry.id())) {
                continue;
            }
            final ServerTrial.Verdict verdict =
                    trial.ask(entry.group().service(), SettingsApi.changeOf(entry.group(), entry.rows()), actor);
            if (verdict.kind() == ServerTrial.Verdict.Kind.REFUSED) {
                throw refusedFromServer(entry, verdict, Map.of());
            }
            verdicts.put(entry.id(), verdict);
        }
        return verdicts;
    }

    private static RuntimeException refusedFromServer(
            final PreparedGroup entry, final ServerTrial.Verdict verdict, final Map<String, String> generatedKeys) {
        if (verdict.refusal() == null) {
            return new RequestRefused(422, ANSWER.settingsRefused(""))
                    .inSettingGroup(entry.group().service(), entry.group().name());
        }
        return SettingsRefusal.ofServer(verdict.refusal())
                .inGroup(entry.group().service(), entry.group().name())
                .withGeneratedKeys(generatedKeys);
    }

    private static @Nullable PackSaveReceipt commitLocked(
            final List<PreparedGroup> prepared,
            final Actor actor,
            final SettingStore store,
            final @Nullable String preBorderRev,
            final @Nullable String preMilestonesRev,
            final Map<String, ServerTrial.Verdict> verdicts,
            final Map<String, String> generatedKeys,
            final boolean packAffecting) {
        final List<SettingStore.BatchChange> batch = prepared.stream()
                .map(entry -> new SettingStore.BatchChange(
                        entry.group().service(),
                        entry.group().name(),
                        entry.rows(),
                        held -> SettingRevisions.of(held).equals(entry.revision())))
                .toList();
        final AtomicReference<@Nullable PackSaveReceipt> receipt = new AtomicReference<>();
        final Optional<RuntimeException> failed = store.changeAllIf(
                batch,
                COUPLED_LOCKS,
                actor,
                tx -> verifyInsideTransaction(
                        tx, prepared, preBorderRev, preMilestonesRev, verdicts, generatedKeys, packAffecting, receipt));
        if (failed.isPresent()) {
            throw failed.get();
        }
        return receipt.get();
    }

    private static Optional<RuntimeException> verifyInsideTransaction(
            final SettingStore.LockedTransaction tx,
            final List<PreparedGroup> prepared,
            final @Nullable String preBorderRev,
            final @Nullable String preMilestonesRev,
            final Map<String, ServerTrial.Verdict> verdicts,
            final Map<String, String> generatedKeys,
            final boolean packAffecting,
            final AtomicReference<@Nullable PackSaveReceipt> receipt) {
        final @Nullable Handle handle = tx.handle();
        final StoredSnapshot stored;
        final @Nullable String liveRegistryIdentity;
        if (handle != null) {
            TrackLock.acquire(handle);
            liveRegistryIdentity = TrackStateStore.readState(handle).registryIdentity();
            stored = new StoredSnapshot(
                    TrackStateStore.readStoredMilestones(handle), TrackStateStore.readStoredObjectives(handle));
        } else {
            liveRegistryIdentity = null;
            stored = StoredSnapshot.EMPTY;
        }
        final Map<String, PreparedGroup> byId = new LinkedHashMap<>();
        for (final PreparedGroup entry : prepared) {
            byId.put(entry.id(), entry);
            final String liveRev = SettingRevisions.of(
                    tx.overrides(entry.group().service(), entry.group().name()));
            if (!liveRev.equals(entry.revision())) {
                return Optional.of(new RequestRefused(
                                409,
                                ANSWER.settingsChanged(
                                        entry.group().service(), entry.group().name()))
                        .inSettingGroup(entry.group().service(), entry.group().name()));
            }
        }
        final Optional<RuntimeException> registryConflict = checkRegistryIdentity(verdicts, byId, liveRegistryIdentity);
        if (registryConflict.isPresent()) {
            return registryConflict;
        }
        final Optional<RuntimeException> counterpartConflict =
                checkCounterpartRevisions(tx, byId, preBorderRev, preMilestonesRev);
        if (counterpartConflict.isPresent()) {
            return counterpartConflict;
        }
        try {
            final @Nullable JsonObject mergedMilestones =
                    mergeInsideTx(tx, "smp", "milestones", byId.get(MILESTONES_ID));
            final @Nullable JsonObject mergedBorder = mergeInsideTx(tx, "smp", "custom-border", byId.get(BORDER_ID));
            final String overworldName = overworldNameOf(mergeInsideTx(tx, "smp", "worlds", byId.get("smp/worlds")));
            if (byId.containsKey(MILESTONES_ID) && mergedMilestones != null) {
                MilestoneRules.validate(
                        mergedMilestones,
                        mergedBorder,
                        overworldName,
                        stored.milestones(),
                        stored.objectives(),
                        generatedKeys);
            }
            if (byId.containsKey(BORDER_ID) && mergedBorder != null) {
                MilestoneRules.validateBorderAgainstMilestones(mergedMilestones, mergedBorder, overworldName);
            }
            if (packAffecting) {
                receipt.set(handle != null ? PackSaveReceipt.readWithin(handle) : new PackSaveReceipt("0", null, null));
            }
            return Optional.empty();
        } catch (final SettingsRefusal | RequestRefused refused) {
            return Optional.of(refused);
        }
    }

    private static Optional<RuntimeException> checkRegistryIdentity(
            final Map<String, ServerTrial.Verdict> verdicts,
            final Map<String, PreparedGroup> byId,
            final @Nullable String liveRegistryIdentity) {
        final ServerTrial.Verdict coupledVerdict = verdicts.getOrDefault(MILESTONES_ID, verdicts.get(BORDER_ID));
        if (coupledVerdict == null
                || coupledVerdict.kind() != ServerTrial.Verdict.Kind.TAKEN
                || coupledVerdict.registryIdentity() == null
                || liveRegistryIdentity == null
                || coupledVerdict.registryIdentity().equals(liveRegistryIdentity)) {
            return Optional.empty();
        }
        final PreparedGroup primary = byId.containsKey(MILESTONES_ID) ? byId.get(MILESTONES_ID) : byId.get(BORDER_ID);
        final String service = primary != null ? primary.group().service() : "smp";
        final String name = primary != null ? primary.group().name() : "milestones";
        return Optional.of(
                new RequestRefused(409, ANSWER.settingsChanged(service, name)).inSettingGroup(service, name));
    }

    private static Optional<RuntimeException> checkCounterpartRevisions(
            final SettingStore.LockedTransaction tx,
            final Map<String, PreparedGroup> byId,
            final @Nullable String preBorderRev,
            final @Nullable String preMilestonesRev) {
        final PreparedGroup milestones = byId.get(MILESTONES_ID);
        final PreparedGroup border = byId.get(BORDER_ID);
        if (milestones != null && border == null) {
            final @Nullable String expectedBorder =
                    milestones.counterpartRevision() != null ? milestones.counterpartRevision() : preBorderRev;
            if (expectedBorder != null) {
                final String liveBorder = SettingRevisions.of(tx.overrides("smp", "custom-border"));
                if (!liveBorder.equals(expectedBorder)) {
                    return Optional.of(new RequestRefused(409, ANSWER.settingsChanged("smp", "custom-border"))
                            .inSettingGroup("smp", "custom-border"));
                }
            }
        }
        if (border != null && milestones == null) {
            final @Nullable String expectedMilestones =
                    border.counterpartRevision() != null ? border.counterpartRevision() : preMilestonesRev;
            if (expectedMilestones != null) {
                final String liveMilestones = SettingRevisions.of(tx.overrides("smp", "milestones"));
                if (!liveMilestones.equals(expectedMilestones)) {
                    return Optional.of(new RequestRefused(409, ANSWER.settingsChanged("smp", "milestones"))
                            .inSettingGroup("smp", "milestones"));
                }
            }
        }
        return Optional.empty();
    }

    private static @Nullable JsonObject mergeInsideTx(
            final SettingStore.LockedTransaction tx,
            final String service,
            final String name,
            final @Nullable PreparedGroup edited) {
        final Optional<SettingStore.Group> published = tx.group(service, name);
        if (published.isEmpty()) {
            return null;
        }
        final SettingsDocument doc = SettingsDocument.of(published.get(), tx.overrides(service, name), key -> null);
        if (edited == null) {
            return doc.requireRules(Map.of());
        }
        try {
            doc.requireUnpinned(edited.rows().keySet());
            return doc.requireRules(edited.rows());
        } catch (final SettingsRefusal refused) {
            throw refused.inGroup(service, name).withGeneratedKeys(edited.generatedKeys());
        }
    }

    private static String overworldNameOf(final @Nullable JsonObject worlds) {
        if (worlds != null
                && worlds.get("world-nordtal") != null
                && worlds.get("world-nordtal").isJsonPrimitive()) {
            final String configured = worlds.get("world-nordtal").getAsString().strip();
            if (!configured.isEmpty()) {
                return configured;
            }
        }
        return "nordtal";
    }

    private static @Nullable JsonObject currentMerged(
            final SettingStore store, final String service, final String name) {
        return store.group(service, name)
                .map(group -> {
                    final List<SettingStore.Value> rows = store.overrides(List.of(service)).stream()
                            .filter(value -> name.equals(value.group()))
                            .toList();
                    return SettingsDocument.of(group, rows, key -> null)
                            .document()
                            .values();
                })
                .orElse(null);
    }

    private static @Nullable String currentRevision(final SettingStore store, final String service, final String name) {
        if (store.group(service, name).isEmpty()) {
            return null;
        }
        final List<SettingStore.Value> rows = store.overrides(List.of(service)).stream()
                .filter(value -> name.equals(value.group()))
                .toList();
        return SettingRevisions.of(rows);
    }

    private static StoredSnapshot readStored(final @Nullable DataSource dataSource) {
        if (dataSource == null) {
            return StoredSnapshot.EMPTY;
        }
        return Jdbis.over(dataSource)
                .withHandle(handle -> new StoredSnapshot(
                        TrackStateStore.readStoredMilestones(handle), TrackStateStore.readStoredObjectives(handle)));
    }
}
