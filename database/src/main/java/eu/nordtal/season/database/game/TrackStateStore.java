package eu.nordtal.season.database.game;

import eu.nordtal.season.database.Jdbis;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javax.sql.DataSource;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jspecify.annotations.Nullable;

/**
 * Stores the SMP milestone track's applied snapshot, reset generation, refusal state and bootable pair overrides.
 * All writes run on the caller's transaction handle under {@link TrackLock}.
 */
public final class TrackStateStore {

    public static final String GROUP_MILESTONES = "milestones";
    public static final String GROUP_CUSTOM_BORDER = "custom-border";

    /** The singleton state of the SMP milestone track. */
    public record TrackState(
            long resetGeneration,
            @Nullable String appliedRevision,
            @Nullable String appliedBorderRevision,
            @Nullable Instant appliedAt,
            @Nullable String refusedRevision,
            @Nullable String refusedBorderRevision,
            @Nullable String refusedReason,
            boolean reconcilePending,
            @Nullable String reconcileMilestoneKey,
            @Nullable String registryIdentity) {

        public static final TrackState EMPTY =
                new TrackState(0L, null, null, null, null, null, null, false, null, null);
    }

    /** One applied objective declaration as last committed by Paper. */
    public record AppliedObjective(
            int ordinal,
            String key,
            String nameEn,
            String nameDe,
            String type,
            long target,
            int auraBudget,
            int spinBudget) {

        public AppliedObjective {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(nameEn, "nameEn");
            Objects.requireNonNull(nameDe, "nameDe");
            Objects.requireNonNull(type, "type");
        }
    }

    /** One applied milestone declaration as last committed by Paper. */
    public record AppliedMilestone(
            int ordinal,
            String key,
            String nameEn,
            String nameDe,
            String unlocks,
            boolean adminUnlocked,
            List<String> borderRegions,
            List<AppliedObjective> objectives) {

        public AppliedMilestone {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(nameEn, "nameEn");
            Objects.requireNonNull(nameDe, "nameDe");
            Objects.requireNonNull(unlocks, "unlocks");
            borderRegions = List.copyOf(borderRegions);
            objectives = List.copyOf(objectives);
        }
    }

    /** The track state and ordered applied milestones committed by Paper. */
    public record AppliedSnapshot(TrackState state, List<AppliedMilestone> milestones) {

        public AppliedSnapshot {
            Objects.requireNonNull(state, "state");
            milestones = List.copyOf(milestones);
        }
    }

    /** One stored row from {@code smp_milestone}. */
    public record StoredMilestoneRow(
            String key, String state, @Nullable Instant unlocked) {}

    /** One stored row from {@code smp_objective}. */
    public record StoredObjectiveRow(
            String milestoneKey,
            String key,
            String type,
            long amount,
            long target,
            @Nullable Instant completed) {}

    private final Jdbi jdbi;

    public TrackStateStore(final DataSource dataSource) {
        this.jdbi = Jdbis.over(Objects.requireNonNull(dataSource, "dataSource"));
    }

    /** Reads the current track state and applied milestone snapshot. */
    public AppliedSnapshot readSnapshot() {
        return jdbi.withHandle(TrackStateStore::readSnapshot);
    }

    /** Reads the current track state row on {@code handle}, or {@link TrackState#EMPTY} when absent. */
    public static TrackState readState(final Handle handle) {
        Objects.requireNonNull(handle, "handle");
        return handle.createQuery("""
                        SELECT reset_generation, applied_revision, applied_border_revision, applied_at,
                               refused_revision, refused_border_revision, refused_reason,
                               reconcile_pending, reconcile_milestone_key, registry_identity
                        FROM smp_track_state WHERE id""").map((rs, ctx) -> stateOf(rs)).findOne().orElse(TrackState.EMPTY);
    }

    /** Reads the full applied track snapshot on {@code handle}. */
    public static AppliedSnapshot readSnapshot(final Handle handle) {
        final TrackState state = readState(handle);
        final Map<String, List<String>> regionsByMilestone = new LinkedHashMap<>();
        handle.createQuery("""
                        SELECT milestone_key, region
                        FROM smp_applied_milestone_region
                        ORDER BY milestone_key, ordinal""")
                .map((rs, ctx) -> Map.entry(rs.getString("milestone_key"), rs.getString("region")))
                .forEach(entry -> regionsByMilestone
                        .computeIfAbsent(entry.getKey(), ignored -> new ArrayList<>())
                        .add(entry.getValue()));
        final Map<String, List<AppliedObjective>> objectivesByMilestone = new LinkedHashMap<>();
        handle.createQuery("""
                        SELECT milestone_key, ordinal, key, name_en, name_de, type, target, aura_budget, spin_budget
                        FROM smp_applied_objective
                        ORDER BY milestone_key, ordinal""")
                .map((rs, ctx) -> Map.entry(
                        rs.getString("milestone_key"),
                        new AppliedObjective(
                                rs.getInt("ordinal"),
                                rs.getString("key"),
                                rs.getString("name_en"),
                                rs.getString("name_de"),
                                rs.getString("type"),
                                rs.getLong("target"),
                                rs.getInt("aura_budget"),
                                rs.getInt("spin_budget"))))
                .forEach(entry -> objectivesByMilestone
                        .computeIfAbsent(entry.getKey(), ignored -> new ArrayList<>())
                        .add(entry.getValue()));
        final List<AppliedMilestone> milestones = handle.createQuery("""
                        SELECT ordinal, key, name_en, name_de, unlocks, admin_unlocked
                        FROM smp_applied_milestone
                        ORDER BY ordinal""")
                .map((rs, ctx) -> {
                    final String key = rs.getString("key");
                    return new AppliedMilestone(
                            rs.getInt("ordinal"),
                            key,
                            rs.getString("name_en"),
                            rs.getString("name_de"),
                            rs.getString("unlocks"),
                            rs.getBoolean("admin_unlocked"),
                            regionsByMilestone.getOrDefault(key, List.of()),
                            objectivesByMilestone.getOrDefault(key, List.of()));
                })
                .list();
        return new AppliedSnapshot(state, milestones);
    }

    /** Records a committed applied Border and Track pair and clears any reload refusal. */
    public static void recordApplied(
            final Handle handle,
            final long resetGeneration,
            final String appliedRevision,
            final String appliedBorderRevision,
            final List<AppliedMilestone> milestones,
            final Map<String, String> milestoneOverrides,
            final Map<String, String> borderOverrides) {
        recordApplied(
                handle,
                resetGeneration,
                appliedRevision,
                appliedBorderRevision,
                milestones,
                milestoneOverrides,
                borderOverrides,
                null);
    }

    /** Records a committed applied Border and Track pair with its runtime registry identity and clears any refusal. */
    public static void recordApplied(
            final Handle handle,
            final long resetGeneration,
            final String appliedRevision,
            final String appliedBorderRevision,
            final List<AppliedMilestone> milestones,
            final Map<String, String> milestoneOverrides,
            final Map<String, String> borderOverrides,
            final @Nullable String registryIdentity) {
        Objects.requireNonNull(handle, "handle");
        Objects.requireNonNull(appliedRevision, "appliedRevision");
        Objects.requireNonNull(appliedBorderRevision, "appliedBorderRevision");
        handle.createUpdate("""
                        INSERT INTO smp_track_state (
                            id, reset_generation, applied_revision, applied_border_revision, applied_at,
                            refused_revision, refused_border_revision, refused_reason, registry_identity)
                        VALUES (true, :generation, :trackRev, :borderRev, now(), NULL, NULL, NULL, :registryIdentity)
                        ON CONFLICT (id) DO UPDATE
                            SET reset_generation = excluded.reset_generation,
                                applied_revision = excluded.applied_revision,
                                applied_border_revision = excluded.applied_border_revision,
                                applied_at = excluded.applied_at,
                                refused_revision = NULL,
                                refused_border_revision = NULL,
                                refused_reason = NULL,
                                registry_identity = COALESCE(excluded.registry_identity, smp_track_state.registry_identity)""")
                .bind("generation", resetGeneration)
                .bind("trackRev", appliedRevision)
                .bind("borderRev", appliedBorderRevision)
                .bind("registryIdentity", registryIdentity)
                .execute();
        replaceAppliedMilestones(handle, milestones);
        replaceBootableOverrides(handle, GROUP_MILESTONES, milestoneOverrides);
        replaceBootableOverrides(handle, GROUP_CUSTOM_BORDER, borderOverrides);
    }

    /** Records a refused Border and Track pair without altering the last applied snapshot. */
    public static void recordRefused(
            final Handle handle,
            final String refusedRevision,
            final String refusedBorderRevision,
            final String refusedReason) {
        Objects.requireNonNull(handle, "handle");
        Objects.requireNonNull(refusedRevision, "refusedRevision");
        Objects.requireNonNull(refusedBorderRevision, "refusedBorderRevision");
        Objects.requireNonNull(refusedReason, "refusedReason");
        handle.createUpdate("""
                        INSERT INTO smp_track_state (
                            id, refused_revision, refused_border_revision, refused_reason)
                        VALUES (true, :trackRev, :borderRev, :reason)
                        ON CONFLICT (id) DO UPDATE
                            SET refused_revision = excluded.refused_revision,
                                refused_border_revision = excluded.refused_border_revision,
                                refused_reason = excluded.refused_reason""")
                .bind("trackRev", refusedRevision)
                .bind("borderRev", refusedBorderRevision)
                .bind("reason", refusedReason)
                .execute();
    }

    /** Marks or clears pending milestone completion reconciliation after an objective payout commit. */
    public static void setReconcilePending(
            final Handle handle, final boolean pending, final @Nullable String milestoneKey) {
        Objects.requireNonNull(handle, "handle");
        handle.createUpdate("""
                        INSERT INTO smp_track_state (id, reconcile_pending, reconcile_milestone_key)
                        VALUES (true, :pending, :milestoneKey)
                        ON CONFLICT (id) DO UPDATE
                            SET reconcile_pending = excluded.reconcile_pending,
                                reconcile_milestone_key = excluded.reconcile_milestone_key""")
                .bind("pending", pending)
                .bind("milestoneKey", pending ? milestoneKey : null)
                .execute();
    }

    /** Increments {@code reset_generation} on {@code handle} and returns the new generation. */
    public static long bumpResetGeneration(final Handle handle) {
        Objects.requireNonNull(handle, "handle");
        return handle.createQuery("""
                        INSERT INTO smp_track_state (id, reset_generation)
                        VALUES (true, 1)
                        ON CONFLICT (id) DO UPDATE
                            SET reset_generation = smp_track_state.reset_generation + 1
                        RETURNING reset_generation""").mapTo(Long.class).one();
    }

    /** Reads the last known bootable override JSON values by path for {@code groupName}. */
    public static Map<String, String> readBootableOverrides(final Handle handle, final String groupName) {
        Objects.requireNonNull(handle, "handle");
        Objects.requireNonNull(groupName, "groupName");
        final Map<String, String> values = new LinkedHashMap<>();
        handle.createQuery("""
                        SELECT path, smp_applied_setting_value(group_name, path)::text AS value
                        FROM smp_applied_setting_node
                        WHERE group_name = :groupName AND node = 0
                        ORDER BY path""")
                .bind("groupName", groupName)
                .map((rs, ctx) -> Map.entry(rs.getString("path"), rs.getString("value")))
                .forEach(entry -> values.put(entry.getKey(), entry.getValue()));
        return values;
    }

    /** Reads all rows from {@code smp_milestone} on {@code handle}. */
    public static List<StoredMilestoneRow> readStoredMilestones(final Handle handle) {
        Objects.requireNonNull(handle, "handle");
        return handle.createQuery("SELECT key, state, unlocked FROM smp_milestone ORDER BY key")
                .map((rs, ctx) -> new StoredMilestoneRow(
                        rs.getString("key"), rs.getString("state"), instant(rs.getTimestamp("unlocked"))))
                .list();
    }

    /** Reads all rows from {@code smp_objective} on {@code handle}. */
    public static List<StoredObjectiveRow> readStoredObjectives(final Handle handle) {
        Objects.requireNonNull(handle, "handle");
        return handle.createQuery("""
                        SELECT milestone_key, key, type, amount, target, completed
                        FROM smp_objective
                        ORDER BY milestone_key, key""")
                .map((rs, ctx) -> new StoredObjectiveRow(
                        rs.getString("milestone_key"),
                        rs.getString("key"),
                        rs.getString("type"),
                        rs.getLong("amount"),
                        rs.getLong("target"),
                        instant(rs.getTimestamp("completed"))))
                .list();
    }

    private static void replaceAppliedMilestones(final Handle handle, final List<AppliedMilestone> milestones) {
        handle.execute("DELETE FROM smp_applied_milestone");
        for (final AppliedMilestone milestone : milestones) {
            handle.createUpdate("""
                            INSERT INTO smp_applied_milestone (key, ordinal, name_en, name_de, unlocks, admin_unlocked)
                            VALUES (:key, :ordinal, :nameEn, :nameDe, :unlocks, :adminUnlocked)""")
                    .bind("key", milestone.key())
                    .bind("ordinal", milestone.ordinal())
                    .bind("nameEn", milestone.nameEn())
                    .bind("nameDe", milestone.nameDe())
                    .bind("unlocks", milestone.unlocks())
                    .bind("adminUnlocked", milestone.adminUnlocked())
                    .execute();
            for (int i = 0; i < milestone.borderRegions().size(); i++) {
                handle.createUpdate("""
                                INSERT INTO smp_applied_milestone_region (milestone_key, ordinal, region)
                                VALUES (:milestoneKey, :ordinal, :region)""")
                        .bind("milestoneKey", milestone.key())
                        .bind("ordinal", i)
                        .bind("region", milestone.borderRegions().get(i))
                        .execute();
            }
            for (final AppliedObjective objective : milestone.objectives()) {
                handle.createUpdate("""
                                INSERT INTO smp_applied_objective (
                                    milestone_key, key, ordinal, name_en, name_de, type, target, aura_budget, spin_budget)
                                VALUES (:milestoneKey, :key, :ordinal, :nameEn, :nameDe, :type, :target, :aura, :spin)""")
                        .bind("milestoneKey", milestone.key())
                        .bind("key", objective.key())
                        .bind("ordinal", objective.ordinal())
                        .bind("nameEn", objective.nameEn())
                        .bind("nameDe", objective.nameDe())
                        .bind("type", objective.type())
                        .bind("target", objective.target())
                        .bind("aura", objective.auraBudget())
                        .bind("spin", objective.spinBudget())
                        .execute();
            }
        }
    }

    private static void replaceBootableOverrides(
            final Handle handle, final String groupName, final Map<String, String> overrides) {
        handle.createUpdate("DELETE FROM smp_applied_setting_node WHERE group_name = :groupName")
                .bind("groupName", groupName)
                .execute();
        for (final Map.Entry<String, String> entry : overrides.entrySet()) {
            handle.createUpdate("""
                            INSERT INTO smp_applied_setting_node
                                (group_name, path, node, parent, field, ordinal, kind, string, number, flag)
                            SELECT :groupName, :path, n.* FROM setting_override_nodes(CAST(:value AS jsonb)) AS n""")
                    .bind("groupName", groupName)
                    .bind("path", entry.getKey())
                    .bind("value", entry.getValue())
                    .execute();
        }
    }

    private static TrackState stateOf(final ResultSet rs) throws SQLException {
        return new TrackState(
                rs.getLong("reset_generation"),
                rs.getString("applied_revision"),
                rs.getString("applied_border_revision"),
                instant(rs.getTimestamp("applied_at")),
                rs.getString("refused_revision"),
                rs.getString("refused_border_revision"),
                rs.getString("refused_reason"),
                rs.getBoolean("reconcile_pending"),
                rs.getString("reconcile_milestone_key"),
                rs.getString("registry_identity"));
    }

    private static @Nullable Instant instant(final @Nullable Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
