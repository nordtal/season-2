package eu.nordtal.season.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static eu.nordtal.season.architecture.Wiring.callFrom;
import static eu.nordtal.season.architecture.Wiring.isListed;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Wiring inside limbo and the bot that a test without a running server can only read off the code. */
class ServerRulesTest {

    private static final String LIMBO_PRESENCE = "eu.nordtal.season.limbo.presence.WaitingRoomRules";
    private static final String BOT = "eu.nordtal.season.discordbot.AccessBot";

    private static JavaClasses classes;

    @BeforeAll
    static void importClasses() {
        classes = Codebase.classes();
    }

    /** Nobody on the limbo can reach anybody: chat and commands are handled, and everybody is hidden both ways. */
    @Test
    void thePassageIsSilentAndEverybodyIsHidden() {
        for (final String event : new String[] {
            "io.papermc.paper.event.player.AsyncChatEvent", "org.bukkit.event.player.PlayerCommandPreprocessEvent"
        }) {
            methods()
                    .that()
                    .areDeclaredIn(LIMBO_PRESENCE)
                    .and()
                    .haveRawParameterTypes(event)
                    .should()
                    .beAnnotatedWith("org.bukkit.event.EventHandler")
                    .check(classes);
        }
        final JavaCodeUnit hiding = classes.get(LIMBO_PRESENCE).getCodeUnits().stream()
                .filter(unit -> unit.getName().equals("hideEverybodyFromEachOther"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("the limbo's WaitingRoomRules hides nobody any more"));
        assertTrue(
                hiding.getMethodCallsFromSelf().stream()
                                .filter(call -> call.getName().equals("hidePlayer"))
                                .count()
                        >= 2,
                "hidePlayer is one-way, so hiding both ways takes two calls");
    }

    /** A token Discord rejects is a setting to fix, not a stack trace in a restart loop. */
    @Test
    void aRejectedTokenIsCaughtAndTheRestartBacksOff() {
        assertTrue(
                classes.get(BOT).getCodeUnits().stream()
                        .filter(unit -> unit.getName().equals("main"))
                        .flatMap(unit -> unit.getTryCatchBlocks().stream())
                        .flatMap(block -> block.getCaughtThrowables().stream())
                        .anyMatch(
                                type -> type.getName().equals("net.dv8tion.jda.api.exceptions.InvalidTokenException")),
                "AccessBot.main no longer catches InvalidTokenException");
        classes()
                .that(isListed(BOT))
                .should(callFrom("main", "AccessBot#backOffThenExit"))
                .andShould(callFrom("backOffThenExit", "Waiting#on"))
                .because("the back-off goes through Waiting, which stays interruptible for a SIGTERM")
                .check(classes);
    }
}
