package eu.nordtal.season.bridgemod.area;

import eu.nordtal.season.areaprotocol.Corner;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * Caches compiled polygon outlines and ear-clipping triangulations by corner geometry.
 * Bounded as an LRU map so live corner drags do not accumulate stale drafts.
 */
final class FootprintCache {

    private static final int DEFAULT_MAX_ENTRIES = 256;

    /** Compiled footprint for one polygon corner list, with triangulation computed lazily when needed. */
    static final class Compiled {

        private final List<PolygonFootprint.Point> outline;
        private final Function<List<PolygonFootprint.Point>, List<int[]>> triangulator;
        private @Nullable List<int[]> triangles;

        private Compiled(
                final List<PolygonFootprint.Point> outline,
                final Function<List<PolygonFootprint.Point>, List<int[]>> triangulator) {
            this.outline = List.copyOf(outline);
            this.triangulator = triangulator;
        }

        List<PolygonFootprint.Point> outline() {
            return outline;
        }

        List<int[]> triangles() {
            List<int[]> cached = triangles;
            if (cached == null) {
                cached = List.copyOf(triangulator.apply(outline));
                triangles = cached;
            }
            return cached;
        }
    }

    private final Function<List<Corner>, List<PolygonFootprint.Point>> outliner;
    private final Function<List<PolygonFootprint.Point>, List<int[]>> triangulator;
    private final Map<List<Corner>, Compiled> entries;

    FootprintCache() {
        this(DEFAULT_MAX_ENTRIES, PolygonFootprint::outline, PolygonFootprint::triangulate);
    }

    FootprintCache(
            final int maxEntries,
            final Function<List<Corner>, List<PolygonFootprint.Point>> outliner,
            final Function<List<PolygonFootprint.Point>, List<int[]>> triangulator) {
        this.outliner = outliner;
        this.triangulator = triangulator;
        this.entries = new LinkedHashMap<>(Math.min(maxEntries, 64), 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(final Map.Entry<List<Corner>, Compiled> eldest) {
                return size() > maxEntries;
            }
        };
    }

    /** Returns the cached footprint for {@code corners}, compiling its outline on first sight. */
    Compiled of(final List<Corner> corners) {
        final Compiled existing = entries.get(corners);
        if (existing != null) {
            return existing;
        }
        final Compiled compiled = new Compiled(outliner.apply(corners), triangulator);
        entries.put(corners, compiled);
        return compiled;
    }

    /** Clears all cached footprints. */
    void clear() {
        entries.clear();
    }

    int size() {
        return entries.size();
    }
}
