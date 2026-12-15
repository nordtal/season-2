package eu.nordtal.season.smp.area;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import eu.nordtal.season.areaprotocol.AreaProtocol.OverlayCategory;
import org.junit.jupiter.api.Test;

class AreaOverlayTest {

    @Test
    void editorPurposeMapsToOverlayCategory() {
        assertEquals(OverlayCategory.SPAWN, AreaEditor.categoryForPurpose("smp/spawn/protected-areas"));
        assertEquals(OverlayCategory.DUELS, AreaEditor.categoryForPurpose("smp/duels/negotiation-areas"));
        assertEquals(OverlayCategory.DUELS, AreaEditor.categoryForPurpose("smp/duels/arenas"));
        assertEquals(OverlayCategory.BORDERS, AreaEditor.categoryForPurpose("smp/custom-border/areas"));
        assertEquals(OverlayCategory.BORDERS, AreaEditor.categoryForPurpose("border"));
        assertNull(AreaEditor.categoryForPurpose("unknown"));
    }
}
