package eu.nordtal.season.bridgemod.area;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import eu.nordtal.season.areaprotocol.Corner;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class FootprintCacheTest {

    private static final AreaPolygon SQUARE = new AreaPolygon(
            "shape:0",
            "Spawn",
            0x4CB4FF,
            List.of(new Corner(0, 0), new Corner(10, 0), new Corner(10, 10), new Corner(0, 10)),
            true,
            60,
            100);

    @Test
    void reusesCompiledOutlineAndTriangulationAcrossRepeatedLookups() {
        final AtomicInteger outlineCalls = new AtomicInteger();
        final AtomicInteger triangulateCalls = new AtomicInteger();
        final FootprintCache cache = new FootprintCache(
                16,
                corners -> {
                    outlineCalls.incrementAndGet();
                    return PolygonFootprint.outline(corners);
                },
                outline -> {
                    triangulateCalls.incrementAndGet();
                    return PolygonFootprint.triangulate(outline);
                });

        final FootprintCache.Compiled first = cache.of(SQUARE.corners());
        final List<PolygonFootprint.Point> outline1 = first.outline();
        final List<int[]> triangles1 = first.triangles();

        final FootprintCache.Compiled second = cache.of(SQUARE.corners());
        assertSame(first, second);
        assertSame(outline1, second.outline());
        assertSame(triangles1, second.triangles());
        assertEquals(1, outlineCalls.get());
        assertEquals(1, triangulateCalls.get());
    }

    @Test
    void skipsTriangulationUntilRequested() {
        final AtomicInteger triangulateCalls = new AtomicInteger();
        final FootprintCache cache = new FootprintCache(16, PolygonFootprint::outline, outline -> {
            triangulateCalls.incrementAndGet();
            return PolygonFootprint.triangulate(outline);
        });

        final FootprintCache.Compiled compiled = cache.of(SQUARE.corners());
        assertEquals(4, compiled.outline().size());
        assertEquals(0, triangulateCalls.get());
    }

    @Test
    void recomputesWhenCornerChangesAndReusesWhenOnlyHeightsChange() {
        final AtomicInteger outlineCalls = new AtomicInteger();
        final AtomicInteger triangulateCalls = new AtomicInteger();
        final FootprintCache cache = new FootprintCache(
                16,
                corners -> {
                    outlineCalls.incrementAndGet();
                    return PolygonFootprint.outline(corners);
                },
                outline -> {
                    triangulateCalls.incrementAndGet();
                    return PolygonFootprint.triangulate(outline);
                });

        final FootprintCache.Compiled original = cache.of(SQUARE.corners());
        original.triangles();

        final AreaPolygon taller = SQUARE.withHeights(50, 120);
        assertSame(original, cache.of(taller.corners()));
        assertEquals(1, outlineCalls.get());
        assertEquals(1, triangulateCalls.get());

        final AreaPolygon moved = SQUARE.withCorner(1, new Corner(14, 0));
        final FootprintCache.Compiled updated = cache.of(moved.corners());
        updated.triangles();
        assertNotSame(original, updated);
        assertEquals(2, outlineCalls.get());
        assertEquals(2, triangulateCalls.get());
    }

    @Test
    void evictsLeastRecentlyUsedEntriesPastCapacity() {
        final AtomicInteger outlineCalls = new AtomicInteger();
        final FootprintCache cache = new FootprintCache(
                2,
                corners -> {
                    outlineCalls.incrementAndGet();
                    return PolygonFootprint.outline(corners);
                },
                PolygonFootprint::triangulate);

        final List<Corner> a = SQUARE.corners();
        final List<Corner> b = SQUARE.withCorner(1, new Corner(11, 0)).corners();
        final List<Corner> c = SQUARE.withCorner(1, new Corner(12, 0)).corners();

        cache.of(a);
        cache.of(b);
        cache.of(a);
        cache.of(c);

        assertEquals(2, cache.size());
        assertEquals(3, outlineCalls.get());
        cache.of(a);
        assertEquals(3, outlineCalls.get());
        cache.of(b);
        assertEquals(4, outlineCalls.get());

        cache.clear();
        assertEquals(0, cache.size());
    }
}
