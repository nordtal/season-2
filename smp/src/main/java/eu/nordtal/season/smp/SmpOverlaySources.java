package eu.nordtal.season.smp;

import eu.nordtal.season.areaprotocol.AreaProtocol.BoxRegion;
import eu.nordtal.season.areaprotocol.AreaProtocol.OverlayCategory;
import eu.nordtal.season.areaprotocol.AreaProtocol.OverlayRegion;
import eu.nordtal.season.areaprotocol.AreaProtocol.PolygonRegion;
import eu.nordtal.season.areaprotocol.Corner;
import eu.nordtal.season.smp.area.AreaOverlay;
import eu.nordtal.season.smp.config.CustomBorderSpec;
import eu.nordtal.season.smp.config.DuelsSpec;
import eu.nordtal.season.smp.config.SpawnExceptionSpec;
import eu.nordtal.season.smp.region.ConfigAreas;
import eu.nordtal.season.smp.region.PolygonArea;
import eu.nordtal.season.smp.region.PolygonAreas;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Converts live SMP area configurations into read-only {@link AreaOverlay.Sources} snapshots. */
final class SmpOverlaySources {

    private SmpOverlaySources() {}

    /** Builds {@link AreaOverlay.Sources} backed by the live SMP config and region suppliers. */
    static AreaOverlay.Sources of(
            final Supplier<PolygonAreas> spawnAreas,
            final Supplier<List<SpawnExceptionSpec>> spawnExceptions,
            final Supplier<DuelsSpec> duels,
            final Supplier<CustomBorderSpec> border) {
        return new AreaOverlay.Sources(
                (world, minY, maxY) -> polygons(
                        OverlayCategory.SPAWN,
                        "overlay:spawn:",
                        world,
                        spawnAreas.get().all()),
                (world, minY, maxY) -> exceptions(world, spawnExceptions.get()),
                (world, minY, maxY) -> duelPolygons(world, duels.get()),
                (world, minY, maxY) -> borders(world, minY, maxY, border.get()));
    }

    private static List<OverlayRegion> duelPolygons(final String worldName, final DuelsSpec duels) {
        final List<PolygonArea> combined = new ArrayList<>();
        combined.addAll(ConfigAreas.ofDuel(duels.negotiationArea()).all());
        combined.addAll(ConfigAreas.ofDuel(duels.arena()).all());
        return polygons(OverlayCategory.DUELS, "overlay:duel:", worldName, combined);
    }

    private static List<OverlayRegion> polygons(
            final OverlayCategory category,
            final String prefix,
            final String worldName,
            final List<PolygonArea> areas) {
        final List<OverlayRegion> out = new ArrayList<>();
        int index = 0;
        for (final PolygonArea area : areas) {
            if (!area.world().equals(worldName)) {
                continue;
            }
            final List<Corner> corners =
                    area.corners().stream().map(c -> new Corner(c.x(), c.z())).toList();
            out.add(new OverlayRegion(
                    category,
                    new PolygonRegion(
                            prefix + index++,
                            area.name(),
                            category.color(),
                            false,
                            true,
                            area.minY(),
                            area.maxY(),
                            corners)));
        }
        return out;
    }

    private static List<OverlayRegion> exceptions(final String worldName, final List<SpawnExceptionSpec> entries) {
        final List<OverlayRegion> out = new ArrayList<>();
        int index = 0;
        for (final SpawnExceptionSpec entry : entries) {
            if (!entry.world().equals(worldName)) {
                continue;
            }
            final int maxY = entry.kind() == SpawnExceptionSpec.Kind.DOOR ? entry.y() + 1 : entry.y();
            final String label = entry.label().isBlank() ? entry.kind().name() : entry.label();
            out.add(new OverlayRegion(
                    OverlayCategory.SPAWN_EXCEPTIONS,
                    new BoxRegion(
                            "overlay:exception:" + index++,
                            label,
                            OverlayCategory.SPAWN_EXCEPTIONS.color(),
                            false,
                            entry.x(),
                            entry.y(),
                            entry.z(),
                            entry.x(),
                            maxY,
                            entry.z())));
        }
        return out;
    }

    private static List<OverlayRegion> borders(
            final String worldName, final int minHeight, final int maxHeight, final CustomBorderSpec border) {
        final List<OverlayRegion> out = new ArrayList<>();
        int index = 0;
        for (final CustomBorderSpec.World world : border.worlds()) {
            if (!world.world().equals(worldName)) {
                continue;
            }
            for (final CustomBorderSpec.Polygon polygon : world.polygons()) {
                if (polygon.corners().size() < 3) {
                    continue;
                }
                final List<Corner> corners = polygon.corners().stream()
                        .map(c -> new Corner(c.x(), c.z()))
                        .toList();
                out.add(new OverlayRegion(
                        OverlayCategory.BORDERS,
                        new PolygonRegion(
                                "overlay:border:" + index++,
                                polygon.name(),
                                OverlayCategory.BORDERS.color(),
                                false,
                                false,
                                minHeight,
                                maxHeight - 1,
                                corners)));
            }
        }
        return out;
    }
}
