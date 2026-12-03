package eu.nordtal.season.database.npc;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * What an NPC says, as steps from {@code start}.
 * A step shows one or more explicit pages and then offers up to three answers, hands the player to a menu, or goes to
 * its {@code next} step; without a next step the dialogue ends.
 */
public record Dialogue(String start, List<Step> steps) {

    /** The most answers a step offers. */
    public static final int MOST_ANSWERS = 3;

    /** The most explicit pages a single step holds. */
    public static final int MOST_PAGES = 20;

    public Dialogue {
        Objects.requireNonNull(start, "start");
        steps = steps == null ? List.of() : List.copyOf(steps);
    }

    /** Returns the step called {@code id}. */
    public Optional<Step> step(final String id) {
        return steps.stream().filter(step -> step.id().equals(id)).findFirst();
    }

    /** Returns what keeps this dialogue from playing, each as one English sentence; empty when it plays. */
    public List<String> problems(final Set<String> menus) {
        return structuredProblems(menus).stream().map(Problem::message).toList();
    }

    /** Returns every dialogue problem with its step index and field name; empty when it plays. */
    public List<Problem> structuredProblems(final Set<String> menus) {
        final List<Problem> problems = new ArrayList<>();
        final Set<String> ids = new HashSet<>();
        for (int index = 0; index < steps.size(); index++) {
            final Step step = steps.get(index);
            if (!ids.add(step.id())) {
                problems.add(new Problem(index, "id", "Two steps are called " + step.id() + "."));
            }
        }
        if (!ids.contains(start)) {
            problems.add(
                    new Problem(null, "start", "The dialogue starts at step " + start + ", which does not exist."));
        }
        for (int index = 0; index < steps.size(); index++) {
            problems.addAll(steps.get(index).structuredProblems(index, ids, menus));
        }
        return List.copyOf(problems);
    }

    /** One validation problem in a dialogue, with its step index when it belongs to a step. */
    public record Problem(@Nullable Integer stepIndex, String field, String message) {

        public Problem {
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(message, "message");
        }
    }

    /** One or more explicit pages of text, and what follows them. */
    public record Step(
            String id,
            int x,
            int y,
            List<Words> pages,
            List<Answer> answers,
            @Nullable String next,
            @Nullable String menu) {

        public Step {
            Objects.requireNonNull(id, "id");
            pages = pages == null ? List.of() : List.copyOf(pages);
            answers = answers == null ? List.of() : List.copyOf(answers);
        }

        /** Returns whether the step hands the player to a menu. */
        public boolean handsOff() {
            return menu != null;
        }

        List<Problem> structuredProblems(final int stepIndex, final Set<String> ids, final Set<String> menus) {
            final List<Problem> problems = new ArrayList<>();
            if (pages.isEmpty()) {
                problems.add(new Problem(stepIndex, "pages", "Step " + id + " has no pages."));
            } else if (pages.size() > MOST_PAGES) {
                problems.add(new Problem(
                        stepIndex,
                        "pages",
                        "Step " + id + " has " + pages.size() + " pages, at most " + MOST_PAGES + "."));
            }
            for (int i = 0; i < pages.size(); i++) {
                final Words page = pages.get(i);
                final String name = pages.size() == 1 ? "Step " + id : "Page " + (i + 1) + " of step " + id;
                if (page.en().isBlank()) {
                    problems.add(new Problem(stepIndex, "pages[" + i + "].en", name + " has no English text."));
                }
                if (page.de().isBlank()) {
                    problems.add(new Problem(stepIndex, "pages[" + i + "].de", name + " has no German text."));
                }
            }
            if (answers.size() > MOST_ANSWERS) {
                problems.add(new Problem(
                        stepIndex,
                        "answers",
                        "Step " + id + " offers " + answers.size() + " answers, at most " + MOST_ANSWERS + "."));
            }
            if (menu != null && (!answers.isEmpty() || next != null)) {
                problems.add(new Problem(
                        stepIndex, "menu", "Step " + id + " opens a menu and also has answers or a next step."));
            }
            if (!answers.isEmpty() && next != null) {
                problems.add(new Problem(stepIndex, "next", "Step " + id + " has both answers and a next step."));
            }
            if (menu != null && !menus.contains(menu)) {
                problems.add(new Problem(
                        stepIndex, "menu", "Step " + id + " opens the menu " + menu + ", which no server offers."));
            }
            if (next != null && !ids.contains(next)) {
                problems.add(new Problem(
                        stepIndex, "next", "Step " + id + " goes on to step " + next + ", which does not exist."));
            }
            answerProblems(stepIndex, ids, menus, problems);
            return problems;
        }

        private void answerProblems(
                final int stepIndex, final Set<String> ids, final Set<String> menus, final List<Problem> problems) {
            for (int i = 0; i < answers.size(); i++) {
                final Answer answer = answers.get(i);
                final String name = "Answer " + (i + 1) + " of step " + id;
                if (answer.text().en().isBlank()) {
                    problems.add(new Problem(stepIndex, "answers[" + i + "].en", name + " has no English text."));
                }
                if (answer.text().de().isBlank()) {
                    problems.add(new Problem(stepIndex, "answers[" + i + "].de", name + " has no German text."));
                }
                if (answer.menu() != null && answer.next() != null) {
                    problems.add(new Problem(
                            stepIndex, "answers[" + i + "].menu", name + " opens a menu and also goes on to a step."));
                }
                if (answer.menu() != null && !menus.contains(answer.menu())) {
                    problems.add(new Problem(
                            stepIndex,
                            "answers[" + i + "].menu",
                            name + " opens the menu " + answer.menu() + ", which no server offers."));
                }
                if (answer.next() != null && !ids.contains(answer.next())) {
                    problems.add(new Problem(
                            stepIndex,
                            "answers[" + i + "].next",
                            name + " goes on to step " + answer.next() + ", which does not exist."));
                }
            }
        }
    }

    /** An answer the player picks, and the step or menu it leads to; without either the dialogue ends. */
    public record Answer(
            Words text, @Nullable String next, @Nullable String menu) {

        public Answer {
            Objects.requireNonNull(text, "text");
        }

        /** Creates an answer leading to a step or ending the dialogue without a menu hand-off. */
        public Answer(final Words text, final @Nullable String next) {
            this(text, next, null);
        }

        /** Returns whether picking this answer hands the player directly to a menu. */
        public boolean handsOff() {
            return menu != null;
        }
    }

    /** A text in English and German. */
    public record Words(String en, String de) {

        public Words {
            en = en == null ? "" : en;
            de = de == null ? "" : de;
        }

        /** Returns the German text for a German {@code locale}, the English one otherwise. */
        public String in(final Locale locale) {
            return locale.getLanguage().equals(Locale.GERMAN.getLanguage()) ? de : en;
        }
    }
}
