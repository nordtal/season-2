package eu.nordtal.season.areaprotocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.areaprotocol.AreaProtocol.BoxRegion;
import eu.nordtal.season.areaprotocol.AreaProtocol.Cancel;
import eu.nordtal.season.areaprotocol.AreaProtocol.Hello;
import eu.nordtal.season.areaprotocol.AreaProtocol.HelloAck;
import eu.nordtal.season.areaprotocol.AreaProtocol.InsertCorner;
import eu.nordtal.season.areaprotocol.AreaProtocol.Message;
import eu.nordtal.season.areaprotocol.AreaProtocol.MoveCorner;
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
import eu.nordtal.season.areaprotocol.AreaProtocol.RemoveCorner;
import eu.nordtal.season.areaprotocol.AreaProtocol.SessionMode;
import eu.nordtal.season.areaprotocol.AreaProtocol.SetHeight;
import eu.nordtal.season.areaprotocol.AreaProtocol.ToggleBlock;
import eu.nordtal.season.areaprotocol.AreaProtocol.Undo;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class AreaProtocolTest {

    @Test
    void everyMessageRoundTripsThroughEncodeAndDecode() {
        final PolygonRegion polygon = new PolygonRegion(
                "shape:0",
                "Spawn",
                0x4CB4FF,
                true,
                true,
                60,
                120,
                List.of(new Corner(0, 0), new Corner(10, 0), new Corner(10, 10), new Corner(0, 10)));
        final BoxRegion box = new BoxRegion("door:1:64:2", "Door", 0x30D158, true, 1, 64, 2, 1, 65, 2);
        final List<Message> messages = List.of(
                new Hello(AreaProtocol.VERSION),
                new HelloAck(AreaProtocol.VERSION, true),
                new HelloAck(AreaProtocol.VERSION, false),
                new RegionBatch(SessionMode.POLYGON_EDITOR, "nordtal", true, false, List.of(polygon)),
                new RegionBatch(SessionMode.SPAWN_EXCEPTIONS, "nordtal", false, true, List.of(polygon, box)),
                new RegionAdd(polygon, true, true),
                new RegionAdd(box, false, false),
                new RegionRemove("door:1:64:2", true, false),
                new RegionsClear(),
                new MoveCorner("shape:0", 2, 15, -4),
                new InsertCorner("shape:0", 1, 5, 0),
                new RemoveCorner("shape:0", 3),
                new SetHeight("shape:0", true, 96),
                new ToggleBlock(12, 65, -8),
                new Undo(),
                new Redo(),
                new Cancel(),
                new OverlayFilter(Set.of()),
                new OverlayFilter(Set.of(OverlayCategory.SPAWN, OverlayCategory.BORDERS)),
                new OverlayFilter(Set.of(OverlayCategory.values())),
                new OverlayBatch(
                        "nordtal",
                        List.of(
                                new OverlayRegion(OverlayCategory.SPAWN, polygon),
                                new OverlayRegion(OverlayCategory.SPAWN_EXCEPTIONS, box))));
        for (final Message message : messages) {
            assertEquals(Optional.of(message), AreaProtocol.decode(AreaProtocol.encode(message)));
        }
    }

    @Test
    void decodeDropsNullTruncatedAndUnknownPayloads() {
        assertEquals(Optional.empty(), AreaProtocol.decode(null));
        assertEquals(Optional.empty(), AreaProtocol.decode(new byte[0]));
        assertEquals(Optional.empty(), AreaProtocol.decode(new byte[] {AreaProtocol.VERSION}));
        assertEquals(Optional.empty(), AreaProtocol.decode(new byte[] {99, 1, 0, 0, 0, 1}));
        assertEquals(Optional.empty(), AreaProtocol.decode(new byte[] {AreaProtocol.VERSION, 99}));
        assertEquals(Optional.empty(), AreaProtocol.decode(new byte[] {AreaProtocol.VERSION, 1, 0}));
        assertEquals(Optional.empty(), AreaProtocol.decode(new byte[] {AreaProtocol.VERSION, 15, (byte) 0x80}));
    }

    @Test
    void collinearCornersOnAnEdgeDoNotSelfIntersect() {
        assertFalse(Crossing.selfIntersects(
                List.of(new Corner(0, 0), new Corner(5, 0), new Corner(10, 0), new Corner(10, 10), new Corner(0, 10))));
        assertFalse(Crossing.selfIntersects(
                List.of(new Corner(0, 0), new Corner(10, 0), new Corner(10, 10), new Corner(0, 10), new Corner(0, 5))));
        assertFalse(Crossing.selfIntersects(
                List.of(new Corner(0, 0), new Corner(10, 0), new Corner(5, 5), new Corner(0, 10))));
        assertTrue(Crossing.selfIntersects(List.of(new Corner(0, 0), new Corner(10, 0), new Corner(5, 0))));
        assertTrue(Crossing.selfIntersects(
                List.of(new Corner(0, 0), new Corner(10, 0), new Corner(10, 0), new Corner(0, 10))));
    }
}
