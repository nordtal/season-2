package eu.nordtal.season.bridgemod.area;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.areaprotocol.AreaProtocol;
import eu.nordtal.season.areaprotocol.AreaProtocol.BoxRegion;
import eu.nordtal.season.areaprotocol.AreaProtocol.Cancel;
import eu.nordtal.season.areaprotocol.AreaProtocol.Hello;
import eu.nordtal.season.areaprotocol.AreaProtocol.HelloAck;
import eu.nordtal.season.areaprotocol.AreaProtocol.Message;
import eu.nordtal.season.areaprotocol.AreaProtocol.OverlayBatch;
import eu.nordtal.season.areaprotocol.AreaProtocol.OverlayCategory;
import eu.nordtal.season.areaprotocol.AreaProtocol.OverlayFilter;
import eu.nordtal.season.areaprotocol.AreaProtocol.OverlayRegion;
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
import java.util.Set;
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

    @Test
    void overlayRestoresPersistedTogglesOnPermittedHandshakeAndFiltersVisibleRegions() {
        final List<Message> sent = new ArrayList<>();
        final List<Set<OverlayCategory>> persisted = new ArrayList<>();
        final ServerLink link = new ServerLink(sent::add, Set.of(OverlayCategory.SPAWN), persisted::add);

        link.onMessage(new HelloAck(AreaProtocol.VERSION, false));
        assertTrue(sent.isEmpty());
        assertFalse(link.hasVisuals());

        link.onMessage(new HelloAck(AreaProtocol.VERSION, true));
        assertEquals(List.of(new OverlayFilter(Set.of(OverlayCategory.SPAWN))), sent);

        link.setOverlayCategory(OverlayCategory.SPAWN_EXCEPTIONS, true);
        assertEquals(Set.of(OverlayCategory.SPAWN, OverlayCategory.SPAWN_EXCEPTIONS), persisted.getLast());
        assertEquals(
                new OverlayFilter(Set.of(OverlayCategory.SPAWN, OverlayCategory.SPAWN_EXCEPTIONS)), sent.getLast());

        final PolygonRegion spawn = new PolygonRegion(
                "overlay:spawn:0",
                "Spawn",
                OverlayCategory.SPAWN.color(),
                false,
                true,
                60,
                120,
                List.of(new Corner(0, 0), new Corner(10, 0), new Corner(10, 10)));
        final BoxRegion door = new BoxRegion(
                "overlay:exception:0", "Door", OverlayCategory.SPAWN_EXCEPTIONS.color(), false, 1, 64, 1, 1, 65, 1);
        link.onMessage(new OverlayBatch(
                "nordtal",
                List.of(
                        new OverlayRegion(OverlayCategory.SPAWN, spawn),
                        new OverlayRegion(OverlayCategory.SPAWN_EXCEPTIONS, door))));

        assertTrue(link.hasVisuals());
        assertEquals(1, link.visibleOverlayPolygons(false).size());
        assertTrue(link.visibleOverlayPolygons(true).isEmpty());
        assertEquals(1, link.visibleOverlayBoxes().size());

        link.setOverlayCategory(OverlayCategory.SPAWN, false);
        assertTrue(link.visibleOverlayPolygons(false).isEmpty());
        assertEquals(1, link.visibleOverlayBoxes().size());

        link.onDimensionChanged();
        assertTrue(link.hasVisuals());
        assertTrue(link.isOverlayEnabled(OverlayCategory.SPAWN_EXCEPTIONS));

        link.onMessage(new HelloAck(AreaProtocol.VERSION, false));
        assertFalse(link.overlayAllowed());
        assertFalse(link.hasVisuals());
    }

    @Test
    void visibleOverlayPolygonsReuseCachedListUntilOverlayChanges() {
        final List<Message> sent = new ArrayList<>();
        final ServerLink link = new ServerLink(sent::add, Set.of(OverlayCategory.SPAWN), ignored -> {});
        link.onMessage(new HelloAck(AreaProtocol.VERSION, true));
        final PolygonRegion spawn = new PolygonRegion(
                "overlay:spawn:0",
                "Spawn",
                OverlayCategory.SPAWN.color(),
                false,
                true,
                60,
                120,
                List.of(new Corner(0, 0), new Corner(10, 0), new Corner(10, 10)));
        link.onMessage(new OverlayBatch("nordtal", List.of(new OverlayRegion(OverlayCategory.SPAWN, spawn))));

        final List<AreaPolygon> first = link.visibleOverlayPolygons(false);
        final List<AreaPolygon> second = link.visibleOverlayPolygons(false);
        assertSame(first, second);
        assertSame(first.getFirst(), second.getFirst());

        link.onMessage(new OverlayBatch("nordtal", List.of(new OverlayRegion(OverlayCategory.SPAWN, spawn))));
        assertNotSame(first, link.visibleOverlayPolygons(false));
    }

    @Test
    void backendSwitchResetsHandshakeAndReannouncesWithoutDisconnect() {
        final List<Message> sent = new ArrayList<>();
        final ServerLink link = new ServerLink(sent::add, Set.of(OverlayCategory.SPAWN), ignored -> {});

        link.announce();
        link.onMessage(new HelloAck(AreaProtocol.VERSION, true));
        final PolygonRegion spawn = new PolygonRegion(
                "overlay:spawn:0",
                "Spawn",
                OverlayCategory.SPAWN.color(),
                false,
                true,
                60,
                120,
                List.of(new Corner(0, 0), new Corner(10, 0), new Corner(10, 10)));
        link.onMessage(new OverlayBatch("nordtal", List.of(new OverlayRegion(OverlayCategory.SPAWN, spawn))));
        assertTrue(link.connected());
        assertTrue(link.hasVisuals());

        // Switching backend servers behind Velocity fires JOIN without DISCONNECT.
        link.onJoin();
        assertFalse(link.connected());
        assertFalse(link.overlayAllowed());
        assertFalse(link.hasVisuals());
        assertTrue(link.isOverlayEnabled(OverlayCategory.SPAWN));

        sent.clear();
        link.announce();
        link.announce();
        assertEquals(List.of(new Hello(AreaProtocol.VERSION)), sent);

        link.onMessage(new HelloAck(AreaProtocol.VERSION, true));
        assertTrue(link.connected());
        assertEquals(List.of(new Hello(AreaProtocol.VERSION), new OverlayFilter(Set.of(OverlayCategory.SPAWN))), sent);
    }
}
