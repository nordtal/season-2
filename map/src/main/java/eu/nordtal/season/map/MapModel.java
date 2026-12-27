package eu.nordtal.season.map;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Wire records returned by the map HTTP and SSE endpoints. */
public final class MapModel {

    private MapModel() {}

    /** Two-dimensional Overworld block coordinate. */
    public record Point2(int x, int z) {}

    /** Inclusive minimum and exclusive maximum horizontal block bounds of the terrain. */
    public record TerrainBounds(int minX, int minZ, int maxX, int maxZ) {}

    /** Active terrain generation metadata for the tile canvas. */
    public record TerrainInfo(@Nullable String generation, int tileSize, List<Integer> levels, TerrainBounds bounds) {

        public TerrainInfo {
            levels = List.copyOf(levels);
        }
    }

    /** Border polygon with its dimension label and ordered corner coordinates. */
    public record BorderInfo(String name, List<List<Integer>> points) {

        public BorderInfo {
            points = points.stream().map(List::copyOf).toList();
        }
    }

    /** One segment of the milestone progress bar. */
    public record ProgressStep(String state, @Nullable Double share) {}

    /** One objective row of the active milestone tooltip with its resolved item icon id. */
    public record ObjectiveProgress(
            String name, double share, @Nullable String icon) {}

    /** Currently active milestone unlock label, optional icon id and its objectives. */
    public record ActiveMilestone(String name, @Nullable String icon, List<ObjectiveProgress> objectives) {

        public ActiveMilestone {
            objectives = List.copyOf(objectives);
        }
    }

    /** Milestone progress up to the next border, omitting later milestones. */
    public record ProgressInfo(
            List<ProgressStep> steps, @Nullable ActiveMilestone active) {

        public ProgressInfo {
            steps = List.copyOf(steps);
        }
    }

    /** Compact sprite sheet metadata holding only slots referenced by the active milestone. */
    public record GameIcons(String url, int columns, Map<String, Integer> slots) {

        public GameIcons {
            slots = Map.copyOf(slots);
        }
    }

    /** Overworld NPC marker with its plate styling and optional cropped head URL. */
    public record NpcMarker(
            String id,
            String name,
            double x,
            double z,
            String colour,
            @Nullable String symbol,
            @Nullable String head) {}

    /** Public rail station marker in the Overworld. */
    public record StationMarker(String id, String name, int x, int z) {}

    /** Live player entry sent over the {@code players} SSE event. */
    public record LivePlayer(
            String id,
            String name,
            double x,
            double z,
            @Nullable String flag,
            @Nullable String country) {}

    /** World document served by {@code GET /api/map/world} and the {@code world} SSE event. */
    public record WorldDocument(
            TerrainInfo terrain,
            Point2 spawn,
            @Nullable BorderInfo border,
            @Nullable BorderInfo nextBorder,
            @Nullable ProgressInfo progress,
            @Nullable GameIcons icons,
            List<NpcMarker> npcs,
            List<StationMarker> stations,
            List<List<List<Integer>>> rails) {

        public WorldDocument {
            npcs = List.copyOf(npcs);
            stations = List.copyOf(stations);
            rails = rails.stream()
                    .map(line -> line.stream().map(List::copyOf).toList())
                    .toList();
        }
    }

    /** Minimal gate status returned by {@code GET /api/map/me}. */
    public record AuthStatus(boolean granted, boolean denied, boolean canSignIn, boolean demoControls) {}
}
