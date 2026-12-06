package eu.nordtal.season.smp.milestone;

import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.common.language.MilestoneNameResolver;
import eu.nordtal.season.messagerendering.MessageRenderer;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.messages.value.Example;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/** Resolves literal English and German names for milestones and objectives, with legacy document fallback. */
public final class MilestoneNames {

    record Name(@Example("foothold") String milestone) {}

    record ObjectiveName(
            @Example("foothold") String milestone,
            @Example("logs") String objective) {}

    static final DocumentSpec<Name> NAME = DocumentSpec.game(
                    "smp", "milestone-name", "Milestones", DocumentSpec.Shape.BOSS_BAR, Name.class)
            .titled("Milestone names");

    static final DocumentSpec<ObjectiveName> OBJECTIVE_NAME = DocumentSpec.game(
                    "smp", "objective-name", "Milestones", DocumentSpec.Shape.BOSS_BAR, ObjectiveName.class)
            .titled("Objective names");

    private MilestoneNames() {}

    /** Returns the name of the milestone in {@code locale}, or {@code key} when no line names it. */
    public static String of(final MessageRenderer renderer, final @Nullable Locale locale, final String key) {
        return MilestoneNameResolver.forLocale(
                locale,
                key,
                "",
                "",
                () -> renderer.plainLineExact(Locales.DEFAULT, NAME.with(new Name(key))),
                () -> renderer.plainLineExact(Locale.GERMAN, NAME.with(new Name(key))));
    }

    /** Returns the resolved literal name of {@code milestone} in {@code locale}. */
    public static String of(final MessageRenderer renderer, final @Nullable Locale locale, final Milestone milestone) {
        return MilestoneNameResolver.forLocale(
                locale,
                milestone.key(),
                milestone.name(),
                milestone.nameDe(),
                () -> renderer.plainLineExact(Locales.DEFAULT, NAME.with(new Name(milestone.key()))),
                () -> renderer.plainLineExact(Locale.GERMAN, NAME.with(new Name(milestone.key()))));
    }

    /** Returns the resolved literal name of {@code key} from {@code track} in {@code locale}. */
    public static String of(
            final MessageRenderer renderer,
            final @Nullable Locale locale,
            final MilestoneTrack track,
            final String key) {
        return track.milestone(key)
                .map(milestone -> of(renderer, locale, milestone))
                .orElseGet(() -> of(renderer, locale, key));
    }

    /** Returns the name of the objective of the milestone in {@code locale}, or {@code key} when no line names it. */
    public static String objective(
            final MessageRenderer renderer, final @Nullable Locale locale, final String milestone, final String key) {
        return MilestoneNameResolver.forLocale(
                locale,
                key,
                "",
                "",
                () -> renderer.plainLineExact(Locales.DEFAULT, OBJECTIVE_NAME.with(new ObjectiveName(milestone, key))),
                () -> renderer.plainLineExact(Locale.GERMAN, OBJECTIVE_NAME.with(new ObjectiveName(milestone, key))));
    }

    /** Returns the resolved literal name of {@code objective} in {@code locale}. */
    public static String objective(
            final MessageRenderer renderer,
            final @Nullable Locale locale,
            final String milestone,
            final Objective objective) {
        return MilestoneNameResolver.forLocale(
                locale,
                objective.key(),
                objective.name(),
                objective.nameDe(),
                () -> renderer.plainLineExact(
                        Locales.DEFAULT, OBJECTIVE_NAME.with(new ObjectiveName(milestone, objective.key()))),
                () -> renderer.plainLineExact(
                        Locale.GERMAN, OBJECTIVE_NAME.with(new ObjectiveName(milestone, objective.key()))));
    }

    /** Returns the resolved literal name of objective {@code key} under {@code milestone} in {@code locale}. */
    public static String objective(
            final MessageRenderer renderer,
            final @Nullable Locale locale,
            final MilestoneTrack track,
            final String milestone,
            final String key) {
        return track.milestone(milestone)
                .flatMap(found -> found.objective(key))
                .map(objective -> objective(renderer, locale, milestone, objective))
                .orElseGet(() -> objective(renderer, locale, milestone, key));
    }
}
