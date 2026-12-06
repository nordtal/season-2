package eu.nordtal.season.steward.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.game.TrackResets;
import eu.nordtal.season.database.game.TrackStateStore;
import eu.nordtal.season.steward.settings.SettingsApi;
import eu.nordtal.season.steward.settings.SettingsDocument;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Assembles the composite {@code GET /api/smp/milestones-editor} payload with explicit live-read status. */
public final class MilestonesEditorRead {

    private static final Logger log = LoggerFactory.getLogger(MilestonesEditorRead.class);

    private MilestonesEditorRead() {}

    /** Composite editor payload combining saved settings, border regions, resolved EN/DE names and live progress. */
    public record View(
            SettingsDocument.@Nullable Document settings,
            @Nullable String borderRevision,
            String overworldName,
            List<String> borderRegions,
            Map<String, TrackNames.ResolvedName> milestoneNames,
            Map<String, TrackNames.ResolvedName> objectiveNames,
            LiveTrack live) {}

    /** Live track state and last applied snapshot, or an explicit read failure when unavailable. */
    public record LiveTrack(
            boolean available,
            @Nullable String error,
            boolean resetPending,
            long resetGeneration,
            @Nullable String appliedRevision,
            @Nullable String appliedBorderRevision,
            @Nullable Instant appliedAt,
            @Nullable String refusedRevision,
            @Nullable String refusedBorderRevision,
            @Nullable String refusedReason,
            List<GameActions.SmpMilestone> milestones,
            List<AppliedMilestone> appliedMilestones) {}

    /** One milestone from the last applied Paper track snapshot. */
    public record AppliedMilestone(
            String key,
            String name,
            String nameDe,
            String unlock,
            List<String> borderRegions,
            List<AppliedObjective> objectives) {}

    /** One objective from the last applied Paper track snapshot. */
    public record AppliedObjective(
            String key, String name, String nameDe, String type, long target, int auraBudget, int spinBudget) {}

    static View read(
            final DataSource dataSource,
            final @Nullable SettingsApi settingsApi,
            final Supplier<TrackNames> namesSupplier,
            final TrackResets resets,
            final Supplier<List<GameActions.SmpMilestone>> liveMilestonesReader) {
        final TrackNames named = namesSupplier.get();
        final SettingsDocument.@Nullable Document settings = settingsApi == null
                ? null
                : settingsApi.readGroup("smp", "milestones").orElse(null);
        final Optional<SettingsDocument.Document> border =
                settingsApi == null ? Optional.empty() : settingsApi.readGroup("smp", "custom-border");
        final Optional<SettingsDocument.Document> worlds =
                settingsApi == null ? Optional.empty() : settingsApi.readGroup("smp", "worlds");
        final String overworldName = worlds.map(
                        doc -> stringOf(doc.values(), "world-nordtal").strip())
                .filter(name -> !name.isEmpty())
                .orElse("nordtal");
        final @Nullable String borderRevision =
                border.map(SettingsDocument.Document::revision).orElse(null);
        final List<String> borderRegions =
                border.map(doc -> polygonNames(doc.values(), overworldName)).orElse(List.of());

        final LiveTrack live = readLive(dataSource, named, resets, liveMilestonesReader);
        final Map<String, TrackNames.ResolvedName> milestoneNames = new LinkedHashMap<>();
        final Map<String, TrackNames.ResolvedName> objectiveNames = new LinkedHashMap<>();
        collectSavedNames(settings, named, milestoneNames, objectiveNames);
        collectLiveNames(live, named, milestoneNames, objectiveNames);

        return new View(
                settings,
                borderRevision,
                overworldName,
                borderRegions,
                Map.copyOf(milestoneNames),
                Map.copyOf(objectiveNames),
                live);
    }

    private static LiveTrack readLive(
            final DataSource dataSource,
            final TrackNames named,
            final TrackResets resets,
            final Supplier<List<GameActions.SmpMilestone>> liveMilestonesReader) {
        try {
            final List<GameActions.SmpMilestone> liveMilestones = liveMilestonesReader.get();
            final boolean resetPending = resets.pending();
            return Jdbis.over(dataSource).withHandle(handle -> {
                final TrackStateStore.AppliedSnapshot snapshot = TrackStateStore.readSnapshot(handle);
                final TrackStateStore.TrackState state = snapshot.state();
                return new LiveTrack(
                        true,
                        null,
                        resetPending,
                        state.resetGeneration(),
                        state.appliedRevision(),
                        state.appliedBorderRevision(),
                        state.appliedAt(),
                        state.refusedRevision(),
                        state.refusedBorderRevision(),
                        state.refusedReason(),
                        liveMilestones,
                        assembleApplied(snapshot.milestones(), named));
            });
        } catch (final RuntimeException failure) {
            log.warn("live milestones track read failed: cause={}", failure.toString());
            final String reason =
                    failure.getMessage() == null || failure.getMessage().isBlank()
                            ? "Could not read live milestone progress."
                            : failure.getMessage();
            return new LiveTrack(false, reason, false, 0L, null, null, null, null, null, null, List.of(), List.of());
        }
    }

    private static List<AppliedMilestone> assembleApplied(
            final List<TrackStateStore.AppliedMilestone> milestones, final TrackNames named) {
        final List<AppliedMilestone> out = new ArrayList<>(milestones.size());
        for (final TrackStateStore.AppliedMilestone milestone : milestones) {
            final TrackNames.ResolvedName resolved =
                    named.resolveMilestone(milestone.key(), milestone.nameEn(), milestone.nameDe());
            final List<AppliedObjective> objectives =
                    new ArrayList<>(milestone.objectives().size());
            for (final TrackStateStore.AppliedObjective obj : milestone.objectives()) {
                final TrackNames.ResolvedName resolvedObj =
                        named.resolveObjective(milestone.key(), obj.key(), obj.nameEn(), obj.nameDe());
                objectives.add(new AppliedObjective(
                        obj.key(),
                        resolvedObj.en(),
                        resolvedObj.de(),
                        obj.type(),
                        obj.target(),
                        obj.auraBudget(),
                        obj.spinBudget()));
            }
            out.add(new AppliedMilestone(
                    milestone.key(),
                    resolved.en(),
                    resolved.de(),
                    milestone.unlocks(),
                    milestone.borderRegions(),
                    List.copyOf(objectives)));
        }
        return List.copyOf(out);
    }

    private static void collectSavedNames(
            final SettingsDocument.@Nullable Document settings,
            final TrackNames named,
            final Map<String, TrackNames.ResolvedName> milestoneNames,
            final Map<String, TrackNames.ResolvedName> objectiveNames) {
        if (settings == null || !(settings.values().get("milestones") instanceof final JsonArray list)) {
            return;
        }
        for (final JsonElement element : list) {
            if (!(element instanceof final JsonObject milestone)) {
                continue;
            }
            final String mKey = stringOf(milestone, "key");
            if (mKey.isEmpty()) {
                continue;
            }
            milestoneNames.put(
                    mKey, named.resolveMilestone(mKey, stringOf(milestone, "name"), stringOf(milestone, "name-de")));
            if (milestone.get("objectives") instanceof final JsonArray objectives) {
                for (final JsonElement objEl : objectives) {
                    if (objEl instanceof final JsonObject obj) {
                        final String oKey = stringOf(obj, "key");
                        if (!oKey.isEmpty()) {
                            objectiveNames.put(
                                    mKey + ":" + oKey,
                                    named.resolveObjective(
                                            mKey, oKey, stringOf(obj, "name"), stringOf(obj, "name-de")));
                        }
                    }
                }
            }
        }
    }

    private static void collectLiveNames(
            final LiveTrack live,
            final TrackNames named,
            final Map<String, TrackNames.ResolvedName> milestoneNames,
            final Map<String, TrackNames.ResolvedName> objectiveNames) {
        for (final AppliedMilestone milestone : live.appliedMilestones()) {
            milestoneNames.putIfAbsent(
                    milestone.key(), new TrackNames.ResolvedName(milestone.name(), milestone.nameDe(), false, false));
            for (final AppliedObjective obj : milestone.objectives()) {
                objectiveNames.putIfAbsent(
                        milestone.key() + ":" + obj.key(),
                        new TrackNames.ResolvedName(obj.name(), obj.nameDe(), false, false));
            }
        }
        for (final GameActions.SmpMilestone milestone : live.milestones()) {
            milestoneNames.computeIfAbsent(milestone.key(), named::resolveMilestone);
            for (final GameActions.SmpObjective obj : milestone.objectives()) {
                objectiveNames.computeIfAbsent(
                        milestone.key() + ":" + obj.key(),
                        ignored -> named.resolveObjective(milestone.key(), obj.key()));
            }
        }
    }

    private static List<String> polygonNames(final JsonObject borderValues, final String overworldName) {
        final Set<String> names = new LinkedHashSet<>();
        if (borderValues.get("worlds") instanceof final JsonArray worlds) {
            for (final JsonElement worldEl : worlds) {
                if (!(worldEl instanceof final JsonObject world)) {
                    continue;
                }
                final String worldName = stringOf(world, "world").strip();
                if (!worldName.equals(overworldName)) {
                    continue;
                }
                if (world.get("polygons") instanceof final JsonArray polygons) {
                    for (final JsonElement polyEl : polygons) {
                        if (polyEl instanceof final JsonObject poly) {
                            final String name = stringOf(poly, "name").strip();
                            if (!name.isEmpty()) {
                                names.add(name);
                            }
                        }
                    }
                }
            }
        }
        return List.copyOf(names);
    }

    private static String stringOf(final JsonObject obj, final String field) {
        final @Nullable JsonElement value = obj.get(field);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }
}
