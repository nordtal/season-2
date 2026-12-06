package eu.nordtal.season.steward.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import eu.nordtal.season.database.inbox.SmpRequest;
import io.javalin.http.BadRequestResponse;
import org.junit.jupiter.api.Test;

/** Verifies validation rules on ID-bound area editor and spawn exception draft requests. */
class CommandApiAreaDraftTest {

    @Test
    void editAreasValidatesPurposeHeightsAndCreateMode() {
        final CommandApi.EditAreas borderEdit = CommandApi.editAreasOf("""
                {"world":"nordtal","heights":false,"purpose":"smp/custom-border/areas","mode":"edit","requestId":"r1","shapes":[]}
                """);
        assertEquals("smp/custom-border/areas", borderEdit.purpose());
        assertEquals("edit", borderEdit.mode());
        assertEquals("r1", borderEdit.requestId());

        final CommandApi.EditAreas spawnCreate = CommandApi.editAreasOf("""
                {"world":"nordtal","heights":true,"purpose":"smp/spawn/protected-areas","mode":"create","shapes":[]}
                """);
        assertEquals("smp/spawn/protected-areas", spawnCreate.purpose());
        assertEquals("create", spawnCreate.mode());

        // Heights mismatch with purpose is rejected.
        assertThrows(BadRequestResponse.class, () -> CommandApi.editAreasOf("""
                        {"world":"nordtal","heights":true,"purpose":"smp/custom-border/areas","mode":"edit","shapes":[]}
                        """));
        assertThrows(BadRequestResponse.class, () -> CommandApi.editAreasOf("""
                        {"world":"nordtal","heights":false,"purpose":"smp/spawn/protected-areas","mode":"edit","shapes":[]}
                        """));

        // Unknown purpose is rejected.
        assertThrows(BadRequestResponse.class, () -> CommandApi.editAreasOf("""
                        {"world":"nordtal","heights":true,"purpose":"unknown","mode":"edit","shapes":[]}
                        """));

        // Create mode refuses non-empty shapes.
        assertThrows(BadRequestResponse.class, () -> CommandApi.editAreasOf("""
                        {"world":"nordtal","heights":false,"purpose":"smp/custom-border/areas","mode":"create","shapes":[{"name":"A","corners":[{"x":0,"z":0},{"x":1,"z":0},{"x":1,"z":1}],"bottom":0,"top":0}]}
                        """));
    }

    @Test
    void areaAndSpawnDraftRejectOpenStepOnStepEndpoint() {
        final CommandApi.AreaDraft close = CommandApi.areaDraftOf("""
                {"step":"CLOSE","draftId":"d1","opId":"o1","expectedRevision":3}
                """);
        assertEquals(SmpRequest.AreaDraft.Step.CLOSE, close.step());
        assertEquals("d1", close.draftId());
        assertEquals("o1", close.opId());
        assertEquals(3L, close.expectedRevision());

        assertThrows(BadRequestResponse.class, () -> CommandApi.areaDraftOf("""
                {"step":"OPEN"}
                """));
        assertThrows(BadRequestResponse.class, () -> CommandApi.spawnExceptionDraftOf("""
                {"step":"OPEN"}
                """));
    }
}
