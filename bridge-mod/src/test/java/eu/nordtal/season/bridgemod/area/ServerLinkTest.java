package eu.nordtal.season.bridgemod.area;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.areaprotocol.AreaProtocol;
import eu.nordtal.season.areaprotocol.AreaProtocol.BoxRegion;
import eu.nordtal.season.areaprotocol.AreaProtocol.Cancel;
import eu.nordtal.season.areaprotocol.AreaProtocol.Hello;
import eu.nordtal.season.areaprotocol.AreaProtocol.HelloAck;
import eu.nordtal.season.areaprotocol.AreaProtocol.Message;
import eu.nordtal.season.areaprotocol.AreaProtocol.PolygonRegion;
import eu.nordtal.season.areaprotocol.AreaProtocol.Redo;
import eu.nordtal.season.areaprotocol.AreaProtocol.RegionAdd;
import eu.nordtal.season.areaprotocol.AreaProtocol.RegionBatch;
import eu.nordtal.season.areaprotocol.AreaProtocol.RegionRemove;
import eu.nordtal.season.areaprotocol.AreaProtocol.RegionsClear;
import eu.nordtal.season.areaprotocol.AreaProtocol.SessionMode;
import eu.nordtal.season.areaprotocol.AreaProtocol.ToggleBlock;
import eu.nordtal.season.areaprotocol.AreaProtocol.Undo;
import eu.nordtal.season.areaprotocol.Corner;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ServerLinkTest {

    @Test
    void handshakeAnnouncesOncePerConnectionAndTracksOverlayPermission() {
        final List<Message> sent = new ArrayList<>();
        final ServerLink link = new ServerLink(sent::add);

        link.announce();
        link.announce();
        assertEquals(List.of(new Hello(AreaProtocol.VERSION)), sent);

        link.onMessage(new HelloAck(AreaProtocol.VERSION, true));
        assertTrue(link.connected());
        assertTrue(link.overlayAllowed());

        link.onDisconnect();
        assertFalse(link.connected());
        assertFalse(link.overlayAllowed());

        link.announce();
        assertEquals(2, sent.size());
    }

    @Test
    void polygonSessionAppliesBatchIncrementalUpdatesUndoRedoAndCancel() {
        final List<Message> sent = new ArrayList<>();
        final ServerLink link = new ServerLink(sent::add);
        final PolygonRegion initial = new PolygonRegion(
                "shape:0",
                "Spawn",
                0x4CB4FF,
                true,
                true,
                60,
                100,
                List.of(new Corner(0, 0), new Corner(10, 0), new Corner(10, 10), new Corner(0, 10)));

        link.onMessage(new RegionBatch(SessionMode.POLYGON_EDITOR, "nordtal", false, false, List.of(initial)));
        assertEquals(SessionMode.POLYGON_EDITOR, link.mode());
        assertNotNull(link.editor());
        assertFalse(link.canUndo());

        final PolygonRegion updated = new PolygonRegion(
                "shape:0",
                "Spawn",
                0x4CB4FF,
                true,
                true,
                60,
                100,
                List.of(new Corner(0, 0), new Corner(12, 0), new Corner(10, 10), new Corner(0, 10)));
        link.onMessage(new RegionAdd(updated, true, false));
        assertEquals(
                new Corner(12, 0), link.editor().polygons().getFirst().corners().get(1));
        assertTrue(link.canUndo());

        link.undo();
        assertEquals(List.of(new Undo()), sent);

        link.onMessage(new RegionBatch(SessionMode.POLYGON_EDITOR, "nordtal", false, true, List.of(initial)));
        assertTrue(link.canRedo());
        link.redo();
        assertEquals(List.of(new Undo(), new Redo()), sent);

        link.cancel();
        assertEquals(SessionMode.NONE, link.mode());
        assertNull(link.editor());
        assertEquals(List.of(new Undo(), new Redo(), new Cancel()), sent);
    }

    @Test
    void spawnExceptionSessionTracksContextPolygonsAndBoxAddRemove() {
        final List<Message> sent = new ArrayList<>();
        final ServerLink link = new ServerLink(sent::add);
        final PolygonRegion context = new PolygonRegion(
                "spawn:0",
                "Plaza",
                0x4CB4FF,
                false,
                true,
                60,
                120,
                List.of(new Corner(0, 0), new Corner(20, 0), new Corner(20, 20), new Corner(0, 20)));
        final BoxRegion door = new BoxRegion("nordtal:5:64:5", "Door", 0x30D158, true, 5, 64, 5, 5, 65, 5);

        link.onMessage(new RegionBatch(SessionMode.SPAWN_EXCEPTIONS, "nordtal", false, false, List.of(context, door)));
        assertEquals(SessionMode.SPAWN_EXCEPTIONS, link.mode());
        assertEquals(1, link.contextPolygons().size());
        assertEquals(1, link.boxes().size());

        link.toggleBlock(8, 64, 8);
        assertEquals(List.of(new ToggleBlock(8, 64, 8)), sent);

        link.onMessage(new RegionRemove("nordtal:5:64:5", true, false));
        assertTrue(link.boxes().isEmpty());
        assertTrue(link.canUndo());

        link.onMessage(new RegionsClear());
        assertEquals(SessionMode.NONE, link.mode());
        assertTrue(link.contextPolygons().isEmpty());
    }
}
