package eu.nordtal.season.database.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;

import eu.nordtal.season.database.npc.Dialogue.Answer;
import eu.nordtal.season.database.npc.Dialogue.Step;
import eu.nordtal.season.database.npc.Dialogue.Words;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Names what keeps a dialogue from playing. */
class DialogueTest {

    private static final Words SAY = new Words("Hi", "Moin");

    private static Step step(
            final String id, final List<Answer> answers, final @Nullable String next, final @Nullable String menu) {
        return new Step(id, 0, 0, List.of(SAY), answers, next, menu);
    }

    @Test
    void aDialogueOfAnswersAndAHandOffPlays() {
        final Dialogue dialogue = new Dialogue(
                "a",
                List.of(
                        step("a", List.of(new Answer(SAY, "b"), new Answer(SAY, null)), null, null),
                        step("b", List.of(), "c", null),
                        step("c", List.of(), null, "objectives")));

        assertEquals(List.of(), dialogue.problems(Set.of("objectives")));
    }

    @Test
    void everyWrongStepIsNamed() {
        final Dialogue dialogue = new Dialogue(
                "start",
                List.of(
                        step("a", List.of(new Answer(SAY, "b")), "b", null),
                        step("a", List.of(), null, null),
                        step("b", List.of(new Answer(SAY, null)), null, "shop"),
                        new Step("c", 0, 0, List.of(new Words("Hi", " ")), List.of(), "gone", null),
                        new Step("empty", 0, 0, List.of(), List.of(), null, null),
                        new Step("multi", 0, 0, List.of(SAY, new Words(" ", "Ok")), List.of(), null, null),
                        step(
                                "d",
                                List.of(
                                        new Answer(SAY, null),
                                        new Answer(SAY, null),
                                        new Answer(SAY, null),
                                        new Answer(SAY, null)),
                                null,
                                null)));

        assertEquals(
                List.of(
                        "Two steps are called a.",
                        "The dialogue starts at step start, which does not exist.",
                        "Step a has both answers and a next step.",
                        "Step b opens a menu and also has answers or a next step.",
                        "Step b opens the menu shop, which no server offers.",
                        "Step c has no German text.",
                        "Step c goes on to step gone, which does not exist.",
                        "Step empty has no pages.",
                        "Page 2 of step multi has no English text.",
                        "Step d offers 4 answers, at most 3."),
                dialogue.problems(Set.of("objectives")));
    }

    @Test
    void anAnswerCanOpenAMenuDirectlyAndIsCheckedAgainstOfferedMenus() {
        final Dialogue valid = new Dialogue(
                "start",
                List.of(new Step(
                        "start",
                        0,
                        0,
                        List.of(new Words("Choose.", "Wähle.")),
                        List.of(
                                new Answer(new Words("Wheel", "Rad"), null, "wheel"),
                                new Answer(new Words("Bye", "Tschüss"), null)),
                        null,
                        null)));
        assertEquals(List.of(), valid.problems(Set.of("wheel")));

        final Dialogue broken = new Dialogue(
                "start",
                List.of(new Step(
                        "start",
                        0,
                        0,
                        List.of(new Words("Choose.", "Wähle.")),
                        List.of(new Answer(new Words("Both", "Beides"), "start", "missing")),
                        null,
                        null)));
        assertEquals(
                List.of(
                        "Answer 1 of step start opens a menu and also goes on to a step.",
                        "Answer 1 of step start opens the menu missing, which no server offers."),
                broken.problems(Set.of("wheel")));
    }
}
