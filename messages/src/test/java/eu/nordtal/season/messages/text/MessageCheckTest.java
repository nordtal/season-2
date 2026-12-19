package eu.nordtal.season.messages.text;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.text.MessageCheck.Mode;
import eu.nordtal.season.messages.value.Kind;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MessageCheckTest {

    private static final Declaration CHAT = new Declaration(
            Map.of(
                    "winner.name",
                    Kind.DISPLAY_NAME,
                    "winner.self",
                    Kind.CHOICE,
                    "n",
                    Kind.NUMBER,
                    "reason",
                    Kind.TEXT,
                    "open",
                    Kind.CHOICE),
            Set.of("winner", "n"),
            Set.of("accept"),
            true,
            0,
            Map.of("winner.name", "Alex", "n", "3", "reason", "Nordtal"),
            Set.of(),
            false);

    private static List<String> packaged(final String text) {
        return MessageCheck.errors(text, CHAT, Mode.PACKAGED);
    }

    private static List<String> override(final String text) {
        return MessageCheck.errors(text, CHAT, Mode.OVERRIDE);
    }

    private static void refused(final List<String> errors, final String part) {
        assertTrue(errors.stream().anyMatch(error -> error.contains(part)), () -> part + " not in " + errors);
    }

    @Test
    void aWellFormedTextPasses() {
        assertEquals(
                List.of(),
                packaged("<good>{winner.name}</good> has {n, plural, one {# win} other {# wins}}"
                        + " <hover:show_text:'{reason}'>here</hover> <action:accept>[Accept]</action>"));
    }

    @Test
    void aProblemIsAMessageOfTheCheckBundleWithItsValues() {
        final MessageRef problem = MessageCheck.check("{loser.name} {winner.name} {n}", CHAT, Mode.PACKAGED)
                .getFirst()
                .text();

        assertEquals("check.value.unknown", problem.key());
        assertEquals("loser.name", problem.args().get("name"));
        assertEquals(
                "this message offers n, open, reason, winner.name and winner.self, not {loser.name}",
                MessageCheck.english(problem));
    }

    @Test
    void anUnreadableTextIsAMessageThatNamesTheCharacter() {
        final MessageSyntaxException refused =
                assertThrows(MessageSyntaxException.class, () -> MessageText.parse("Hi {name", true));

        assertEquals("check.syntax.comma-after-name", refused.reason().key());
        assertEquals(8, refused.position());
        assertEquals("expected , after the placeholder's name (at character 9)", refused.getMessage());
    }

    @Test
    void anUnknownRoleOrAttributeIsRefused() {
        refused(packaged("{loser.name} {winner.name} {n}"), "not {loser.name}");
        refused(packaged("{winner.colour} {winner.name} {n}"), "not {winner.colour}");
    }

    @Test
    void aRoleThePackagedTextNeverShowsIsRefusedAndAnOverrideIsOnlyWarned() {
        refused(packaged("{winner.name} won"), "never shows n");
        assertEquals(List.of(), override("{winner.name} won"));
        assertTrue(MessageCheck.check("{winner.name} won", CHAT, Mode.OVERRIDE).stream()
                .anyMatch(problem ->
                        !problem.error() && MessageCheck.english(problem.text()).contains("never shows n")));
    }

    @Test
    void anUnclosedOrUnknownTagIsRefused() {
        refused(packaged("<good>{winner.name} {n}"), "<good> is missing its closing tag");
        refused(packaged("<shout>{winner.name} {n}</shout>"), "<shout> is not an allowed tag");
        refused(packaged("<good>{winner.name} {n}</bad>"), "</bad> closes");
    }

    @Test
    void aColourIsAnOverridesAndNeverAPackagedTexts() {
        refused(packaged("<#ff0000>{winner.name} {n}</#ff0000>"), "names a colour by its tone");
        refused(packaged("<red>{winner.name} {n}</red>"), "names a colour by its tone");
        assertEquals(List.of(), override("<gradient:#ff0000:#00ff00>{winner.name} {n}</gradient>"));
    }

    @Test
    void aValueInATagArgumentIsRefusedExceptInAHoverTextOrAClickTarget() {
        refused(packaged("<font:'{reason}'>{winner.name} {n}</font>"), "takes a value such as");
        refused(packaged("<hover:show_text:{reason}>{winner.name} {n}</hover>"), "without quotes");
        assertEquals(List.of(), packaged("<click:suggest_command:'/msg {winner.name}'>{winner.name} {n}</click>"));
    }

    @Test
    void anActionMustBeOneTheCodeOffers() {
        refused(packaged("<action:deny>no</action> {winner.name} {n}"), "not <action:deny>");
    }

    @Test
    void aKindStyleOrChoiceThatDoesNotFitIsRefused() {
        refused(packaged("{winner.name} {n, duration}"), "{n} is a number, not a duration");
        refused(packaged("{winner.name} {n, number, fancy}"), "not fancy");
        refused(packaged("{winner.name} {n, select, other {x}}"), "needs a choice, not a number");
        refused(packaged("{winner.name} {n, plural, single {x} other {y}}"), "but a plural case is");
        refused(packaged("{winner.name} {n} {open, plural, other {x}}"), "needs a number, not a choice");
    }

    @Test
    void aSyntaxErrorIsRefused() {
        refused(packaged("{winner.name} {n"), "");
        refused(packaged("{winner.name} {n} }"), "has no matching opening brace");
        refused(packaged("{winner.name} {n, plural, one {x}}"), "other");
    }

    @Test
    void aTextLongerThanItsDisplayWithTheExamplesFilledInIsRefused() {
        final Declaration button = new Declaration(
                Map.of("n", Kind.NUMBER), Set.of("n"), Set.of(), false, 12, Map.of("n", "300"), Set.of(), false);
        assertEquals(List.of(), MessageCheck.errors("Buy {n} now", button, Mode.OVERRIDE));
        refused(MessageCheck.errors("Buy {n} right now", button, Mode.OVERRIDE), "characters; this display allows");
    }

    @Test
    void aListOfMessagesIsMeasuredByItsMessagesNotByTheirKeys() {
        // One item, since a longer list measures as its joining message.
        final Declaration changes = new Declaration(
                Map.of("changes", Kind.LIST),
                Set.of("changes"),
                Set.of(),
                false,
                0,
                Map.of("changes", "admin/run.change-image"),
                Set.of("changes"),
                false);
        final Declaration words = new Declaration(
                Map.of("changes", Kind.LIST),
                Set.of("changes"),
                Set.of(),
                false,
                0,
                Map.of("changes", "........"),
                Set.of(),
                false);
        assertEquals(
                MessageCheck.shownLength(MessageText.parse("{changes}", false), words),
                MessageCheck.shownLength(MessageText.parse("{changes}", false), changes));
        assertEquals(
                List.of(Kind.MESSAGE.typedExample("admin/run.change-image", false)),
                changes.example(Map.of()).get("changes"));
    }

    @Test
    void aLineBreakWhereTheGameDrawsOneLineIsRefusedInABundleAndAWarningInAnOverride() {
        final Declaration title =
                new Declaration(Map.of("n", Kind.NUMBER), Set.of(), Set.of(), true, 0, Map.of(), Set.of(), true);
        refused(MessageCheck.errors("first<newline>second", title, Mode.PACKAGED), "one line");
        assertEquals(
                List.of(false),
                MessageCheck.check("first{n, plural, one {<br>} other {}}second", title, Mode.OVERRIDE).stream()
                        .map(MessageCheck.Problem::error)
                        .toList());
        assertEquals(List.of(), packaged("{winner.name}<newline>{n}"));
    }

    @Test
    void aLinkShowingItsOwnAddressIsRefusedInABundleAndAWarningInAnOverride() {
        final String link = "<click:open_url:'{reason}'><u>{reason}</u></click> {winner.name} {n}";
        refused(packaged(link), "address");
        assertEquals(
                List.of(false),
                MessageCheck.check(link, CHAT, Mode.OVERRIDE).stream()
                        .map(MessageCheck.Problem::error)
                        .toList());
        assertEquals(List.of(), packaged("<click:open_url:'{reason}'><u>Discord</u></click> {winner.name} {n}"));
        assertEquals(List.of(), packaged("<click:open_url:'{reason}'>Discord</click> {reason} {winner.name} {n}"));
    }

    @Test
    void anotherWordForAGameTermIsRefusedInABundleAndAWarningInAnOverride() {
        assertEquals(
                List.of("Lobby is a synonym of the game term waiting-room: write {@terms.waiting-room}"),
                packaged("{winner.name} waits in the Lobby {n}"));
        assertEquals(
                List.of("#link is a synonym of the game term join-channel: write {@terms.join-channel}"),
                packaged("{winner.name} {n} enters #link"));
        refused(packaged("{winner.name} {n} <hover:show_text:'Staffel 2'>here</hover>"), "season");
        assertEquals(
                List.of(false),
                MessageCheck.check("{winner.name} {n} Staffel", CHAT, Mode.OVERRIDE).stream()
                        .map(MessageCheck.Problem::error)
                        .toList());
        assertEquals(List.of(), packaged("{winner.name} {n} Lobbyist, Saison 2, {reason}"));
    }

    @Test
    void anEnglishContractionIsRefusedInABundleAndAWarningInAnOverride() {
        assertEquals(
                List.of("can't is a contraction: write the full words instead"),
                packaged("{winner.name} can't move {n}"));
        refused(packaged("{winner.name} {n} <hover:show_text:'Won\u2019t work'>here</hover>"), "Won\u2019t");
        assertEquals(
                List.of(false),
                MessageCheck.check("{winner.name} {n} Don't move", CHAT, Mode.OVERRIDE).stream()
                        .map(MessageCheck.Problem::error)
                        .toList());
        assertEquals(List.of(), packaged("{winner.name}'s item cannot move {n}"));
    }

    @Test
    void aBlockBoundToANumberOfTheTextPasses() {
        assertEquals(List.of(), packaged("{winner.name} has {@values.duration.days}"));
        assertEquals(List.of(), packaged("{winner.name} waited {@values.duration.days, n=n}"));
    }

    @Test
    void aBlockThatDoesNotExistIsRefused() {
        refused(packaged("{winner.name} {n} {@values.duration.weeks}"), "does not name a building block");
        refused(packaged("{winner.name} {n} {@winner.name}"), "does not name a building block");
    }

    @Test
    void aBindingTheBlockDoesNotDeclareIsRefused() {
        refused(packaged("{winner.name} {@values.duration.days, count=n}"), "offers case and n, not count");
    }

    @Test
    void aValueTheBlockNeedsAndTheTextLacksIsRefused() {
        refused(packaged("{winner.name} {n} {@values.duration.days, n=days}"), "needs n");
    }

    @Test
    void aValueOfAnotherKindIsRefused() {
        refused(packaged("{winner.name} {n} {@values.duration.days, n=reason}"), "as a number, and it is given a text");
    }

    @Test
    void aBlockBoundToAConstantPasses() {
        assertEquals(List.of(), packaged("{winner.name} {n} {@values.duration.days, n=1}"));
        assertEquals(List.of(), packaged("{winner.name} {@values.duration.days, case=dative}"));
    }

    @Test
    void aConstantThatIsNoCaseOfTheValueIsRefused() {
        refused(packaged("{winner.name} {@values.duration.days, case=vocative}"), "has no vocative for case");
        refused(packaged("{winner.name} {@values.duration.days, case=2}"), "has no 2 for case");
    }

    @Test
    void everyBlockTakesACapitalFirstBesideItsCaseAndValues() {
        assertEquals(List.of(), packaged("{winner.name} {@values.duration.days, n=n, case=dative, capital=first}"));
        assertEquals(List.of(), packaged("{winner.name} {n} {@terms.season, capital=first}"));
    }

    @Test
    void aCapitalOtherThanFirstIsRefused() {
        refused(packaged("{winner.name} {n} {@terms.season, capital=all}"), "has no all for capital, only first");
        refused(packaged("{winner.name} {n} {@terms.season, capital=1}"), "has no 1 for capital, only first");
    }

    @Test
    void aBlockInATagArgumentIsUnreadable() {
        refused(packaged("{winner.name} {n} <hover:show_text:'{@values.duration.days}'>x</hover>"), "tag's argument");
    }
}
