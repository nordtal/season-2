package eu.nordtal.season.smp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import eu.nordtal.season.areaprotocol.AreaProtocol.BoxRegion;
import eu.nordtal.season.areaprotocol.AreaProtocol.OverlayCategory;
import eu.nordtal.season.areaprotocol.AreaProtocol.OverlayRegion;
import eu.nordtal.season.areaprotocol.AreaProtocol.PolygonRegion;
import eu.nordtal.season.database.inbox.AreaShape.Corner;
import eu.nordtal.season.smp.area.AreaOverlay;
import eu.nordtal.season.smp.config.CustomBorderSpec;
import eu.nordtal.season.smp.config.DuelAreaSpec;
import eu.nordtal.season.smp.config.DuelsSpec;
import eu.nordtal.season.smp.config.SpawnExceptionSpec;
import eu.nordtal.season.smp.region.PolygonArea;
import eu.nordtal.season.smp.region.PolygonAreas;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SmpOverlaySourcesTest {

    @Test
    void collectReturnsConfiguredRegionsInMatchingWorldAndExcludesEditedCategory() {
        final AreaOverlay.Sources sources = sampleSources();

        final List<OverlayRegion> all =
                AreaOverlay.collect("nordtal", -64, 320, Set.of(OverlayCategory.values()), null, sources);
        assertEquals(5, all.size());
        assertFalse(all.stream().anyMatch(entry -> entry.region().editable()));

        final List<OverlayRegion> withoutSpawn = AreaOverlay.collect(
                "nordtal", -64, 320, Set.of(OverlayCategory.values()), OverlayCategory.SPAWN, sources);
        assertEquals(4, withoutSpawn.size());
        assertFalse(withoutSpawn.stream().anyMatch(entry -> entry.category() == OverlayCategory.SPAWN));

        final List<OverlayRegion> exceptionsOnly =
                AreaOverlay.collect("nordtal", -64, 320, Set.of(OverlayCategory.SPAWN_EXCEPTIONS), null, sources);
        assertEquals(1, exceptionsOnly.size());
        final BoxRegion door = (BoxRegion) exceptionsOnly.getFirst().region();
        assertEquals(64, door.minY());
        assertEquals(65, door.maxY());
        assertEquals("Front door", door.label());

        final List<OverlayRegion> bordersOnly =
                AreaOverlay.collect("nordtal", -64, 320, Set.of(OverlayCategory.BORDERS), null, sources);
        assertEquals(1, bordersOnly.size());
        final PolygonRegion border = (PolygonRegion) bordersOnly.getFirst().region();
        assertFalse(border.heights());
        assertEquals(-64, border.bottom());
        assertEquals(319, border.top());

        final List<OverlayRegion> otherWorld =
                AreaOverlay.collect("nordtal_nether", 0, 256, Set.of(OverlayCategory.values()), null, sources);
        assertEquals(1, otherWorld.size());
        assertEquals(OverlayCategory.SPAWN, otherWorld.getFirst().category());
    }

    private static AreaOverlay.Sources sampleSources() {
        final List<Corner> square = List.of(new Corner(0, 0), new Corner(10, 0), new Corner(10, 10));
        final PolygonAreas spawnAreas = new PolygonAreas(List.of(
                new PolygonArea("Plaza", "nordtal", square, 60, 120),
                new PolygonArea("NetherHub", "nordtal_nether", square, 32, 96)));
        final DuelsSpec duels = new DuelsSpec() {
            @Override
            public List<DuelAreaSpec> negotiationArea() {
                return List.of(duelArea("Negotiation", "nordtal"));
            }

            @Override
            public List<DuelAreaSpec> arena() {
                return List.of(duelArea("Arena", "nordtal"));
            }
        };
        return SmpOverlaySources.of(
                () -> spawnAreas, () -> List.of(sampleDoor()), () -> duels, SmpOverlaySourcesTest::sampleBorder);
    }

    private static SpawnExceptionSpec sampleDoor() {
        return new SpawnExceptionSpec() {
            @Override
            public String world() {
                return "nordtal";
            }

            @Override
            public int x() {
                return 3;
            }

            @Override
            public int y() {
                return 64;
            }

            @Override
            public int z() {
                return 4;
            }

            @Override
            public String label() {
                return "Front door";
            }

            @Override
            public Kind kind() {
                return Kind.DOOR;
            }
        };
    }

    private static CustomBorderSpec sampleBorder() {
        return new CustomBorderSpec() {
            @Override
            public List<World> worlds() {
                return List.of(new World() {
                    @Override
                    public String world() {
                        return "nordtal";
                    }

                    @Override
                    public List<Polygon> polygons() {
                        return List.of(new Polygon() {
                            @Override
                            public String name() {
                                return "Frontier";
                            }

                            @Override
                            public List<CustomBorderSpec.Corner> corners() {
                                return List.of(borderCorner(0, 0), borderCorner(100, 0), borderCorner(100, 100));
                            }
                        });
                    }
                });
            }
        };
    }

    private static DuelAreaSpec duelArea(final String name, final String world) {
        return new DuelAreaSpec() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String world() {
                return world;
            }

            @Override
            public int minY() {
                return 60;
            }

            @Override
            public int maxY() {
                return 80;
            }

            @Override
            public List<CustomBorderSpec.Corner> corners() {
                return List.of(borderCorner(0, 0), borderCorner(5, 0), borderCorner(5, 5));
            }
        };
    }

    private static CustomBorderSpec.Corner borderCorner(final int x, final int z) {
        return new CustomBorderSpec.Corner() {
            @Override
            public int x() {
                return x;
            }

            @Override
            public int z() {
                return z;
            }
        };
    }
}
