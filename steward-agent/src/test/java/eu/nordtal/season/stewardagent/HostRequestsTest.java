package eu.nordtal.season.stewardagent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.update.RunRecord;
import eu.nordtal.season.database.update.RunStage;
import eu.nordtal.season.database.update.RunStep;
import eu.nordtal.season.database.update.UpdateDirectory;
import eu.nordtal.season.database.update.UpdateStatus;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * Tests the host's {@code request} and {@code status}.
 *
 * {@code status} prints a run's steps and tells a kept local build from other failures.
 */
class HostRequestsTest {

    @Test
    void switchModeIsRejectedAndOmittedFromSupportedKinds() {
        final UpdateDirectory unused = (UpdateDirectory) Proxy.newProxyInstance(
                HostRequestsTest.class.getClassLoader(), new Class<?>[] {UpdateDirectory.class}, (p, m, a) -> {
                    throw new AssertionError("must not submit: " + m.getName());
                });
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final ByteArrayOutputStream err = new ByteArrayOutputStream();

        final int code = HostRequests.request(
                unused,
                new String[] {"request", "SWITCH_MODE", "SMP"},
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));

        assertEquals(2, code);
        assertEquals("", out.toString(StandardCharsets.UTF_8));
        final String message = err.toString(StandardCharsets.UTF_8);
        assertTrue(message.contains("Use one of ["), message);
        assertFalse(message.contains(", SWITCH_MODE"), message);
        assertFalse(message.contains("[SWITCH_MODE"), message);
    }

    @Test
    void aRunThatStoppedBeforeReplacingALocalBuildIsTold() {
        assertTrue(HostRequests.keptLocal(
                UpdateStatus.FAILED, failed(step(RunStep.Kind.RESOLVE, null, RunStep.Reason.REFUSED_LOCAL_BUILD))));
    }

    @Test
    void anyOtherFailureOrNoStepIsNot() {
        final RunRecord other = failed(step(RunStep.Kind.RESOLVE, null, RunStep.Reason.OLDER_RELEASE));

        assertFalse(HostRequests.keptLocal(UpdateStatus.FAILED, other));
        assertFalse(HostRequests.keptLocal(UpdateStatus.FAILED, RunRecord.EMPTY));
        assertFalse(HostRequests.keptLocal(UpdateStatus.DONE, other));
    }

    @Test
    void theStatusPrintsEveryStepWithItsFactsBelowIt() {
        final RunRecord run = failed(
                step(RunStep.Kind.STOP, "smp", null),
                new RunStep.Row(
                        2,
                        RunStep.Kind.DUMP_DATABASE,
                        null,
                        null,
                        null,
                        RunStep.Outcome.FAILED,
                        RunStep.Reason.TOOL_FAILED,
                        2,
                        null,
                        List.of(),
                        List.of(),
                        List.of(),
                        null,
                        null,
                        null,
                        List.of(),
                        List.of()));

        assertEquals(
                List.of(
                        "FAILED\tFAILED",
                        "Stop on smp: done",
                        "Dump the database: failed",
                        "    The tool failed.",
                        "    exit code 2"),
                HostRequests.told(UpdateStatus.FAILED, run));
    }

    private static RunRecord failed(final RunStep.Row... steps) {
        return new RunRecord(RunStage.FAILED, List.of(steps));
    }

    private static RunStep.Row step(
            final RunStep.Kind kind, final @Nullable String service, final RunStep.@Nullable Reason reason) {
        return new RunStep.Row(
                1,
                kind,
                service,
                null,
                null,
                reason == null ? RunStep.Outcome.DONE : RunStep.Outcome.FAILED,
                reason,
                null,
                null,
                List.of(),
                List.of(),
                List.of(),
                null,
                null,
                null,
                List.of(),
                List.of());
    }
}
