package eu.nordtal.season.steward.game;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import eu.nordtal.season.common.language.MilestoneNameResolver;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Names milestones and objectives from literal declarations, exact-language legacy documents and finally keys.
 *
 * @param milestones draws the English milestone document from its values, blank where no line holds
 * @param objectives draws the English objective document from its values, blank where no line holds
 * @param milestonesDe draws the exact German milestone document from its values, blank where no German line holds
 * @param objectivesDe draws the exact German objective document from its values, blank where no German line holds
 * @param literalMilestones literal EN/DE names from the current {@code smp/milestones} setting
 * @param literalObjectives literal EN/DE names by {@code milestone:objective} from {@code smp/milestones}
 */
public record TrackNames(
        Function<Map<String, Object>, String> milestones,
        Function<Map<String, Object>, String> objectives,
        Function<Map<String, Object>, String> milestonesDe,
        Function<Map<String, Object>, String> objectivesDe,
        Map<String, RawName> literalMilestones,
        Map<String, RawName> literalObjectives) {

    private static final Logger log = LoggerFactory.getLogger(TrackNames.class);

    /** Literal configured names before fallback resolution. */
    public record RawName(String en, String de) {
        static final RawName BLANK = new RawName("", "");
    }

    /** Resolved literal English and German names with flags indicating legacy document fallback. */
    public record ResolvedName(String en, String de, boolean enFromLegacy, boolean deFromLegacy) {}

    /** Names every milestone and objective by its id. */
    public static final TrackNames IDS =
            new TrackNames(values -> "", values -> "", values -> "", values -> "", Map.of(), Map.of());

    public TrackNames(
            final Function<Map<String, Object>, String> milestones,
            final Function<Map<String, Object>, String> objectives) {
        this(milestones, objectives, values -> "", values -> "", Map.of(), Map.of());
    }

    public String milestone(final String key) {
        return resolveMilestone(key).en();
    }

    public String objective(final String milestone, final String key) {
        return resolveObjective(milestone, key).en();
    }

    /** Resolves English and German names for {@code key}, preferring configured literal fields over legacy docs. */
    public ResolvedName resolveMilestone(final String key) {
        final RawName raw = literalMilestones.getOrDefault(key, RawName.BLANK);
        return resolveMilestone(key, raw.en(), raw.de());
    }

    /** Resolves English and German names for {@code key} using explicit literal fields {@code en} and {@code de}. */
    public ResolvedName resolveMilestone(final String key, final String en, final String de) {
        final MilestoneNameResolver.Resolved resolved = MilestoneNameResolver.resolve(
                key,
                en,
                de,
                () -> safeDraw(milestones, Map.of("milestone", key)),
                () -> safeDraw(milestonesDe, Map.of("milestone", key)));
        return new ResolvedName(resolved.en(), resolved.de(), resolved.enFromLegacy(), resolved.deFromLegacy());
    }

    /** Resolves English and German names for objective {@code key} under {@code milestone}. */
    public ResolvedName resolveObjective(final String milestone, final String key) {
        final RawName raw = literalObjectives.getOrDefault(milestone + ":" + key, RawName.BLANK);
        return resolveObjective(milestone, key, raw.en(), raw.de());
    }

    /** Resolves English and German names for objective {@code key} using explicit literal fields. */
    public ResolvedName resolveObjective(final String milestone, final String key, final String en, final String de) {
        final Map<String, Object> args = Map.of("milestone", milestone, "objective", key);
        final MilestoneNameResolver.Resolved resolved = MilestoneNameResolver.resolve(
                key, en, de, () -> safeDraw(objectives, args), () -> safeDraw(objectivesDe, args));
        return new ResolvedName(resolved.en(), resolved.de(), resolved.enFromLegacy(), resolved.deFromLegacy());
    }

    /** Extracts literal milestone and objective name declarations from a {@code smp/milestones} JSON tree. */
    public static TrackNames withLiterals(
            final Function<Map<String, Object>, String> milestonesEn,
            final Function<Map<String, Object>, String> objectivesEn,
            final Function<Map<String, Object>, String> milestonesDe,
            final Function<Map<String, Object>, String> objectivesDe,
            final @Nullable JsonObject milestonesValues) {
        final Map<String, RawName> literalM = new HashMap<>();
        final Map<String, RawName> literalO = new HashMap<>();
        if (milestonesValues != null && milestonesValues.get("milestones") instanceof final JsonArray list) {
            for (final JsonElement element : list) {
                if (!(element instanceof final JsonObject milestone)) {
                    continue;
                }
                final String mKey = text(milestone, "key");
                if (mKey.isEmpty()) {
                    continue;
                }
                literalM.put(mKey, new RawName(text(milestone, "name"), text(milestone, "name-de")));
                if (milestone.get("objectives") instanceof final JsonArray objectives) {
                    for (final JsonElement objEl : objectives) {
                        if (objEl instanceof final JsonObject obj) {
                            final String oKey = text(obj, "key");
                            if (!oKey.isEmpty()) {
                                literalO.put(mKey + ":" + oKey, new RawName(text(obj, "name"), text(obj, "name-de")));
                            }
                        }
                    }
                }
            }
        }
        return new TrackNames(
                milestonesEn, objectivesEn, milestonesDe, objectivesDe, Map.copyOf(literalM), Map.copyOf(literalO));
    }

    private static String text(final JsonObject obj, final String field) {
        final @Nullable JsonElement value = obj.get(field);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    private static String safeDraw(final Function<Map<String, Object>, String> drawer, final Map<String, Object> args) {
        try {
            final String value = drawer.apply(args);
            return value == null ? "" : value;
        } catch (final RuntimeException unreadable) {
            return "";
        }
    }

    /**
     * Returns the names {@code read} answers, read again once {@code fresh} has passed.
     * Kept for callers that want bounded caching; live reads assemble names directly.
     */
    public static Supplier<TrackNames> cached(
            final Clock clock, final Duration fresh, final Supplier<TrackNames> read) {
        return new Supplier<>() {
            private @Nullable TrackNames last;
            private Instant readAt = Instant.MIN;

            @Override
            public synchronized TrackNames get() {
                final Instant now = clock.instant();
                if (last == null || !now.isBefore(readAt.plus(fresh))) {
                    last = readOrIds(read);
                    readAt = now;
                }
                return last;
            }
        };
    }

    /** Reads names from {@code read}, falling back to ids when the catalog is unreachable. */
    public static TrackNames readOrIds(final Supplier<TrackNames> read) {
        try {
            return read.get();
        } catch (final RuntimeException unread) {
            log.warn("milestone names unreadable, ids shown: cause={}", unread.toString());
            return IDS;
        }
    }
}
