package eu.nordtal.season.database.update;

import static org.junit.jupiter.api.Assertions.assertEquals;

import eu.nordtal.season.database.update.RunStep.Change;
import eu.nordtal.season.database.update.RunStep.Kind;
import eu.nordtal.season.database.update.RunStep.Outcome;
import eu.nordtal.season.database.update.RunStep.Reason;
import eu.nordtal.season.database.update.RunSummary.StepNote;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** What the Journal and the Runs list say a run did, counted out of its steps. */
class RunSummaryTest {

    @Test
    void aRollbackThatInstalledTwoJarsOnOneServiceCountsOneServiceAndTwoArtefacts() {
        final RunSummary summary = RunSummary.of(
                UpdateStatus.DONE,
                List.of(
                        install("smp", Outcome.DONE, jar("a"), jar("b")),
                        step(Kind.VERIFY, "smp", Outcome.DONE, null)));
        assertEquals(new RunSummary(0, 1, 2, List.of()), summary);
    }

    @Test
    void aPulledImageCountsItsServiceAndAKeptImageCountsNothing() {
        final RunSummary summary = RunSummary.of(
                UpdateStatus.DONE,
                List.of(
                        install("smp", Outcome.DONE, image(RunStep.Image.PULLED)),
                        install("proxy", Outcome.DONE, image(RunStep.Image.KEPT))));
        assertEquals(new RunSummary(0, 1, 0, List.of()), summary);
    }

    @Test
    void aPackBuiltOnNoServiceCountsOneArtefactAndNoService() {
        final RunSummary summary =
                RunSummary.of(UpdateStatus.DONE, List.of(install(null, Outcome.DONE, jar("resource-pack"))));
        assertEquals(new RunSummary(0, 0, 1, List.of()), summary);
    }

    @Test
    void aFinishedRunLeavesAnUnknownPlayerCountOutAndNamesPlayersWhoDidNotComeBack() {
        final RunSummary unknown = RunSummary.of(
                UpdateStatus.DONE,
                List.of(
                        install("smp", Outcome.DONE, image(RunStep.Image.PULLED)),
                        step(Kind.PLAYERS_BACK, null, Outcome.WARNING, Reason.PLAYERS_UNKNOWN)));
        assertEquals(List.of(), unknown.notes(), "routine telemetry stays on the run page");
        final RunSummary lost = RunSummary.of(
                UpdateStatus.DONE, List.of(step(Kind.PLAYERS_BACK, null, Outcome.WARNING, Reason.PLAYERS_LOST)));
        assertEquals(
                List.of(new StepNote(Kind.PLAYERS_BACK, Outcome.WARNING, Reason.PLAYERS_LOST, List.of())),
                lost.notes());
    }

    @Test
    void aFailedRunGroupsItsFailuresAndCountsNoChangeOfAFailedInstall() {
        final RunSummary summary = RunSummary.of(
                UpdateStatus.FAILED,
                List.of(
                        install("smp", Outcome.DONE, jar("a")),
                        install("proxy", Outcome.FAILED, jar("b"), jar("c")),
                        step(Kind.STOP, "limbo", Outcome.WARNING, Reason.UNVERIFIED_STOP),
                        step(Kind.VERIFY, "proxy", Outcome.FAILED, Reason.NOT_HEALTHY),
                        step(Kind.VERIFY, "smp", Outcome.FAILED, Reason.NOT_HEALTHY),
                        step(Kind.CLEANUP, null, Outcome.WARNING, Reason.REFUSED)));
        assertEquals(
                new RunSummary(
                        0,
                        1,
                        1,
                        List.of(
                                new StepNote(Kind.INSTALL, Outcome.FAILED, null, List.of("proxy")),
                                new StepNote(Kind.STOP, Outcome.WARNING, Reason.UNVERIFIED_STOP, List.of("limbo")),
                                new StepNote(
                                        Kind.VERIFY, Outcome.FAILED, Reason.NOT_HEALTHY, List.of("proxy", "smp")))),
                summary);
    }

    @Test
    void aBackupCountsCataloguedArchivesAndAFinishedSaveFromBeforeTheCatalogue() {
        final RunStep.Archive archive = new RunStep.Archive("smp", "smp.tar", 1, 1, true, null);
        final RunSummary summary = RunSummary.of(
                UpdateStatus.DONE,
                List.of(
                        saved(Kind.SAVE_VOLUME, Outcome.DONE, List.of(archive, archive)),
                        saved(Kind.DUMP_DATABASE, Outcome.DONE, List.of()),
                        saved(Kind.SAVE_VOLUME, Outcome.FAILED, List.of())));
        assertEquals(3, summary.saved());
    }

    @Test
    void aSaveStepThatDidNotFinishCountsNoArchive() {
        final RunStep.Archive archive = new RunStep.Archive("smp", "smp.tar", 1, 1, true, null);
        final RunSummary summary = RunSummary.of(
                UpdateStatus.FAILED,
                List.of(
                        saved(Kind.SAVE_VOLUME, Outcome.FAILED, List.of(archive)),
                        saved(Kind.DUMP_DATABASE, null, List.of(archive))));
        assertEquals(0, summary.saved());
    }

    @Test
    void anOpenRunNamesNothing() {
        final RunSummary summary = RunSummary.of(
                UpdateStatus.RUNNING, List.of(step(Kind.VERIFY, "smp", Outcome.FAILED, Reason.NOT_HEALTHY)));
        assertEquals(List.of(), summary.notes());
    }

    private static Change jar(final String artefact) {
        return new Change(artefact, "1", "2", null);
    }

    private static Change image(final RunStep.Image image) {
        return new Change("image", null, null, image);
    }

    private static RunStep.Row install(final @Nullable String service, final Outcome outcome, final Change... changes) {
        return row(Kind.INSTALL, service, outcome, null, List.of(changes), List.of());
    }

    private static RunStep.Row saved(final Kind kind, final Outcome outcome, final List<RunStep.Archive> archives) {
        return row(kind, "smp", outcome, null, List.of(), archives);
    }

    private static RunStep.Row step(
            final Kind kind, final @Nullable String service, final Outcome outcome, final @Nullable Reason reason) {
        return row(kind, service, outcome, reason, List.of(), List.of());
    }

    private static RunStep.Row row(
            final Kind kind,
            final @Nullable String service,
            final Outcome outcome,
            final @Nullable Reason reason,
            final List<Change> changes,
            final List<RunStep.Archive> saved) {
        return new RunStep.Row(
                0, kind, service, null, null, outcome, reason, null, null, changes, List.of(), List.of(), null, null,
                null, saved, List.of());
    }
}
