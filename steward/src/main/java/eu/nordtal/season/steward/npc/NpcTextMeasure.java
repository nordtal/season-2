package eu.nordtal.season.steward.npc;

import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.database.npc.Dialogue;
import eu.nordtal.season.messagerendering.text.DialogueRoom;
import eu.nordtal.season.messagerendering.text.Letters;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;
import org.jspecify.annotations.Nullable;

/**
 * Measures an NPC text exactly as the dialogue panel draws it.
 * A body wraps to {@link DialogueRoom#BODY} and fits within its page's line limit; a name and an answer stay on one
 * line, set in bold, and fit when that line keeps to its room.
 */
public final class NpcTextMeasure {

    /** The most texts one measurement takes. */
    static final int MOST = 64;

    /** The longest text one measurement takes, in characters. */
    static final int LONGEST = 2_000;

    private NpcTextMeasure() {}

    /** The place of a measured text on the panel. */
    public enum Kind {
        NAME,
        BODY,
        ANSWER
    }

    /** A text to measure; for a body, {@code answers} says whether the page holds six lines or four. */
    public record Request(
            String text, Kind kind, int answers, @Nullable String language) {

        /** Creates a measurement request in the default language. */
        public Request(final String text, final Kind kind, final int answers) {
            this(text, kind, answers, null);
        }
    }

    /**
     * What the panel draws of a text, and whether it fits.
     * These are all wrapped lines, the lines fitted to the panel with ellipsis on overflow, the widest line, the room
     * of a line, the page's line limit and whether it fits both width and line count.
     */
    public record Measurement(
            List<String> lines, List<String> fitted, int width, int room, int lineLimit, boolean fits) {
        public Measurement {
            lines = List.copyOf(lines);
            fitted = List.copyOf(fitted);
        }
    }

    public static Measurement measure(final Request request) {
        return measure(request, (locale, text) -> text);
    }

    /** Measures {@code request} after resolving any building blocks through {@code resolver}. */
    public static Measurement measure(final Request request, final BiFunction<Locale, String, String> resolver) {
        if (request == null || request.text() == null || request.kind() == null) {
            throw new IllegalArgumentException("a text measurement names its text and kind");
        }
        if (request.text().length() > LONGEST) {
            throw new IllegalArgumentException("a measured text has at most " + LONGEST + " characters");
        }
        if (request.answers() < 0 || request.answers() > 3) {
            throw new IllegalArgumentException("a panel holds at most 3 answers");
        }
        final Locale locale = request.language() == null || request.language().isBlank()
                ? Locales.DEFAULT
                : Locales.parse(request.language());
        final String resolved = resolver.apply(locale, request.text());
        final int room = switch (request.kind()) {
            case NAME -> DialogueRoom.NAME;
            case BODY -> DialogueRoom.BODY;
            case ANSWER -> DialogueRoom.LABEL;
        };
        final List<String> lines = request.kind() == Kind.BODY ? DialogueRoom.wrap(resolved) : List.of(resolved);
        final int width = lines.stream()
                .mapToInt(line ->
                        request.kind() == Kind.BODY ? Letters.visibleWidth(line) : Letters.boldVisibleWidth(line))
                .max()
                .orElse(0);
        final int limit = request.kind() == Kind.BODY ? bodyLimit(request.answers() > 0) : 1;
        final List<String> fitted = switch (request.kind()) {
            case BODY -> DialogueRoom.fit(resolved, limit);
            case NAME -> List.of(Letters.boldCut(resolved, DialogueRoom.NAME));
            case ANSWER -> List.of(Letters.boldCut(resolved, DialogueRoom.LABEL));
        };
        final boolean fits = width <= room && lines.size() <= limit;
        return new Measurement(lines, fitted, width, room, limit, fits);
    }

    /** Checks page height in both languages, skipping unchanged text when a previous resolver is supplied. */
    public static List<Dialogue.Problem> pageHeightProblems(
            final Dialogue dialogue,
            final BiFunction<Locale, String, String> resolver,
            final @Nullable BiFunction<Locale, String, String> previous) {
        final List<Dialogue.Problem> problems = new ArrayList<>();
        final List<Dialogue.Step> steps = dialogue.steps();
        for (int stepIndex = 0; stepIndex < steps.size(); stepIndex++) {
            final Dialogue.Step step = steps.get(stepIndex);
            final List<Dialogue.Words> pages = step.pages();
            for (int i = 0; i < pages.size(); i++) {
                final int limit =
                        bodyLimit(i == pages.size() - 1 && !step.answers().isEmpty());
                final String label =
                        pages.size() == 1 ? "Step " + step.id() : "Page " + (i + 1) + " of step " + step.id();
                final Dialogue.Words page = pages.get(i);
                if (overflows(page.en(), Locale.ENGLISH, limit, resolver, previous)) {
                    problems.add(new Dialogue.Problem(
                            stepIndex, "pages[" + i + "].en", label + " exceeds " + limit + " lines in English."));
                }
                if (overflows(page.de(), Locale.GERMAN, limit, resolver, previous)) {
                    problems.add(new Dialogue.Problem(
                            stepIndex, "pages[" + i + "].de", label + " exceeds " + limit + " lines in German."));
                }
            }
        }
        return problems;
    }

    private static boolean overflows(
            final String text,
            final Locale locale,
            final int limit,
            final BiFunction<Locale, String, String> resolver,
            final @Nullable BiFunction<Locale, String, String> previous) {
        final String resolved = resolver.apply(locale, text);
        return (previous == null || !resolved.equals(previous.apply(locale, text)))
                && DialogueRoom.wrap(resolved).size() > limit;
    }

    private static int bodyLimit(final boolean hasAnswers) {
        return hasAnswers ? DialogueRoom.QUESTION_LINES : DialogueRoom.SPEAK_LINES;
    }
}
