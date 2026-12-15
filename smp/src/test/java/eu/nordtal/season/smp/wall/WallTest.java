package eu.nordtal.season.smp.wall;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.smp.config.CustomBorderSpec;
import eu.nordtal.season.spec.Specs;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class WallTest {

    /** An L, 60 by 40 blocks, with its inner corner at 30, 20. */
    static final Area L = area(0, 0, 60, 0, 60, 40, 30, 40, 30, 20, 0, 20);

    static Area area(final double... coordinates) {
        final List<Area.Point> corners = new java.util.ArrayList<>();
        for (int i = 0; i < coordinates.length; i += 2) {
            corners.add(new Area.Point(coordinates[i], coordinates[i + 1]));
        }
        return new Area(corners);
    }

    @Test
    void aPlayerASaveLeftOutsideDriftsInSlowlyUntilItsPatienceEnds() {
        final Wall wall = new Wall(List.of(L));

        final double[] drift = Push.drift(wall, 65, 10);
        assertArrayEquals(new double[] {-Push.DRIFT, 0}, drift, 1e-9);
        assertTrue(Math.hypot(drift[0], drift[1]) < Push.WALK);
        assertNull(Push.drift(wall, 10, 10));
        assertTrue(Push.drifts(Push.DRIFT_PATIENCE));
        assertFalse(Push.drifts(Push.DRIFT_PATIENCE + 1));
    }

    @Test
    void thinPolygonThatSimplificationCollapsesStillKeepsOutlineAndEnforcement() {
        final Wall wall = new Wall(List.of(area(0, 0, 10_000, 0, 20_000, 1)));
        assertTrue(wall.hasOutline(), "valid thin polygon must keep an enforceable outline");
        assertTrue(!wall.loops().isEmpty(), "thin polygon fallback must keep its panel loop");
    }

    @Test
    void aGliderLeftOutsideBlendsInwardWithoutStallingItsFlight() {
        final Wall wall = new Wall(List.of(L));

        // Gliding parallel to the eastern wall gets an inward nudge while keeping tangential speed.
        assertArrayEquals(new double[] {-Push.DRIFT, 1.2}, Push.driftGlide(wall, 65, 10, 0, 1.2), 1e-9);
        // Gliding away turns gently by at most DRIFT per tick.
        assertArrayEquals(new double[] {1.0 - Push.DRIFT, 0.4}, Push.driftGlide(wall, 65, 10, 1.0, 0.4), 1e-9);
        // Already gliding inward at least as fast as DRIFT keeps its velocity.
        assertArrayEquals(new double[] {-0.8, 0.5}, Push.driftGlide(wall, 65, 10, -0.8, 0.5), 1e-9);
        assertNull(Push.driftGlide(wall, 10, 10, 0, 1));
    }

    @Test
    void wallsReadCornersAtBlockCentresToMatchTheAreaEditor() {
        final CustomBorderSpec spec = Specs.createUnsafe(
                CustomBorderSpec.class,
                Map.of(
                        "worlds",
                        List.of(Specs.createUnsafe(
                                CustomBorderSpec.World.class,
                                Map.of(
                                        "world",
                                        "nordtal",
                                        "enabled",
                                        true,
                                        "polygons",
                                        List.of(Specs.createUnsafe(
                                                CustomBorderSpec.Polygon.class,
                                                Map.of(
                                                        "name",
                                                        "Spawn",
                                                        "corners",
                                                        List.of(
                                                                Specs.createUnsafe(
                                                                        CustomBorderSpec.Corner.class,
                                                                        Map.of("x", 0, "z", 0)),
                                                                Specs.createUnsafe(
                                                                        CustomBorderSpec.Corner.class,
                                                                        Map.of("x", 10, "z", 0)),
                                                                Specs.createUnsafe(
                                                                        CustomBorderSpec.Corner.class,
                                                                        Map.of("x", 10, "z", 10)),
                                                                Specs.createUnsafe(
                                                                        CustomBorderSpec.Corner.class,
                                                                        Map.of("x", 0, "z", 10)))))))))));
        final Wall wall = Walls.read(
                        spec, "nordtal", ignored -> World.Environment.NORMAL, Set.of("Spawn"), List.of(), 0, 1)
                .walls()
                .get("nordtal")
                .wall();

        assertFalse(wall.inside(0.25, 5));
        assertTrue(wall.inside(0.75, 5));
        assertTrue(wall.inside(10.25, 5));
        assertFalse(wall.inside(10.75, 5));
    }

    @Test
    void overworldOpensOnlyNamedRegionsWhileOtherWorldsOpenAllTheirPolygons() {
        final CustomBorderSpec spec = Specs.createUnsafe(
                CustomBorderSpec.class,
                Map.of(
                        "worlds",
                        List.of(
                                Specs.createUnsafe(
                                        CustomBorderSpec.World.class,
                                        Map.of(
                                                "world",
                                                "nordtal",
                                                "enabled",
                                                true,
                                                "polygons",
                                                List.of(
                                                        squareSpec("departure", 0, 0, 10, 10),
                                                        squareSpec("foothold", 20, 0, 30, 10),
                                                        squareSpec("foothold", 30, 0, 40, 10)))),
                                Specs.createUnsafe(
                                        CustomBorderSpec.World.class,
                                        Map.of(
                                                "world",
                                                "nordtal_nether",
                                                "enabled",
                                                true,
                                                "polygons",
                                                List.of(squareSpec("Nether", -50, -50, 50, 50)))))));

        final Walls.Read noneOpen =
                Walls.read(spec, "nordtal", ignored -> World.Environment.NORMAL, Set.of(), List.of(), 0, 1);
        assertFalse(noneOpen.walls().containsKey("nordtal"));
        assertTrue(noneOpen.walls().get("nordtal_nether").wall().inside(0, 0));

        final Walls.Read footholdOpen =
                Walls.read(spec, "nordtal", ignored -> World.Environment.NORMAL, Set.of("foothold"), List.of(), 0, 1);
        final Wall overworld = footholdOpen.walls().get("nordtal").wall();
        assertFalse(overworld.inside(5, 5));
        assertTrue(overworld.inside(25, 5));
        assertTrue(overworld.inside(35, 5));
    }

    private static CustomBorderSpec.World worldSpec(final String world, final CustomBorderSpec.Polygon polygon) {
        return Specs.createUnsafe(
                CustomBorderSpec.World.class, Map.of("world", world, "enabled", true, "polygons", List.of(polygon)));
    }

    private static CustomBorderSpec.Polygon squareSpec(
            final String name, final int minX, final int minZ, final int maxX, final int maxZ) {
        return Specs.createUnsafe(
                CustomBorderSpec.Polygon.class,
                Map.of(
                        "name",
                        name,
                        "corners",
                        List.of(
                                Specs.createUnsafe(CustomBorderSpec.Corner.class, Map.of("x", minX, "z", minZ)),
                                Specs.createUnsafe(CustomBorderSpec.Corner.class, Map.of("x", maxX, "z", minZ)),
                                Specs.createUnsafe(CustomBorderSpec.Corner.class, Map.of("x", maxX, "z", maxZ)),
                                Specs.createUnsafe(CustomBorderSpec.Corner.class, Map.of("x", minX, "z", maxZ)))));
    }

    @Test
    void theInsideOfAnLLeavesOutItsNotch() {
        final Wall wall = new Wall(List.of(L));

        assertTrue(wall.inside(10, 10));
        assertTrue(wall.inside(45, 35));
        assertFalse(wall.inside(10, 30));
        assertFalse(wall.inside(-1, 10));
    }

    @Test
    void sweepFindsTheFirstExitAcrossTheNotchEvenWithBothEndsInside() {
        final Wall wall = new Wall(List.of(L));
        assertEquals(0.25, wall.exit(10, 15, 40, 35), 1e-9);
        assertEquals(Double.POSITIVE_INFINITY, wall.exit(10, 15, 40, 15));
    }

    @Test
    void overlappingAreasHaveNoInternalBarrier() {
        final Wall wall = new Wall(List.of(area(0, 0, 12, 0, 12, 10, 0, 10), area(8, 0, 20, 0, 20, 10, 8, 10)));
        assertEquals(Double.POSITIVE_INFINITY, wall.exit(2, 5, 19, 5));
        final Area.Point inside = wall.returnPoint(22, 12);
        assertTrue(wall.inside(inside.x(), inside.z()));
        assertTrue(Math.hypot(inside.x() - 20, inside.z() - 10) < 0.1);
    }

    @Test
    void aGliderTurnsBeforeImpactButParallelFlightContinues() {
        final Wall wall = new Wall(List.of(L));
        assertArrayEquals(new double[] {-2, 0}, Push.glide(wall, 53, 10, 2, 0), 1e-9);
        assertEquals(Double.POSITIVE_INFINITY, wall.exit(53, 10, 55, 10));
        assertNull(Push.glide(wall, 59, 10, 0, 2));
    }

    @Test
    void aShallowApproachGetsAnInwardImpulseBeforeTheCameraReachesThePlane() {
        final Wall wall = new Wall(List.of(L));
        final double[] bounce = Push.glide(wall, 59.1, 10, 0.03, 1.35);
        assertArrayEquals(new double[] {-Push.REBOUND, 1.35}, bounce, 1e-9);
        assertNull(Push.glide(wall, 59.1, 10, 0, 1.35));
    }

    @Test
    void onlyAnAdminInCreativeOrSpectatorPasses() {
        for (final org.bukkit.GameMode mode : org.bukkit.GameMode.values()) {
            assertFalse(Push.bypass(mode, false));
            assertEquals(
                    mode == org.bukkit.GameMode.CREATIVE || mode == org.bukkit.GameMode.SPECTATOR,
                    Push.bypass(mode, true));
        }
    }

    @Test
    void fallbackUsesStrictDistanceAndTimeThresholds() {
        assertFalse(Push.fallback(2, 1000));
        assertTrue(Push.fallback(2.001, 0));
        assertTrue(Push.fallback(0.001, 1001));
    }

    @Test
    void aPearlReflectsItsNormalSpeedAndKeepsItsTangentialSpeed() {
        final Wall wall = new Wall(List.of(L));
        assertArrayEquals(new double[] {-2, 0.5}, wall.reflect(59, 10, 2, 0.5), 1e-9);
        assertNull(wall.reflect(59, 10, -2, 0.5));
        assertArrayEquals(new double[] {-2, -2}, wall.reflect(59, 39, 2, 2), 1e-9);
    }

    @Test
    void teleportChecksTheDestinationAndRespectsBypass() {
        final Wall wall = new Wall(List.of(L));
        assertTrue(BorderWall.rejectsTeleport(wall, 10, 30, false));
        assertFalse(BorderWall.rejectsTeleport(wall, 10, 30, true));
        assertFalse(BorderWall.rejectsTeleport(wall, 10, 10, false));
    }

    @Test
    void theOutlineGetsOnePanelPerBlockOfEveryEdge() {
        // 60 + 40 + 30 + 20 + 30 + 20 blocks of outline.
        assertEquals(200, new Wall(List.of(L)).panelCount());
    }

    @Test
    void anEdgeTwoAreasShareGetsNoPanel() {
        final Wall wall = new Wall(List.of(area(0, 0, 10, 0, 10, 10, 0, 10), area(10, 0, 20, 0, 20, 10, 10, 10)));

        assertEquals(60, wall.panelCount());
        assertTrue(wall.near(10, 5, 0.6).isEmpty());
    }

    @Test
    void panelsSpanMiteredNonIntegerEdgesWithoutOverlapOrCornerGap() {
        // A 3.4-block mitered edge spans [0.33, 3.67] with unit interior panels and corner stubs.
        final Wall wall = new Wall(List.of(area(0.3, 0, 3.7, 0, 3.7, 10, 0.3, 10)));
        final List<Panel> north = wall.near(2.0, Wall.INSET, 2.0).stream()
                .filter(p -> Math.abs(p.z() - Wall.INSET) < 1e-6)
                .sorted(java.util.Comparator.comparingDouble(Panel::x))
                .toList();
        assertEquals(4, north.size());
        double cursor = 0.3 + Wall.INSET;
        for (final Panel p : north) {
            assertEquals(cursor + p.width() * 0.5, p.x(), 1e-6);
            assertTrue(wall.inside(p.x(), p.z()));
            cursor += p.width();
        }
        assertEquals(3.7 - Wall.INSET, cursor, 1e-6);
        assertEquals(1.0, north.get(1).width(), 1e-6);
        assertEquals(1.0, north.get(2).width(), 1e-6);
    }

    @Test
    void panelsMeetEdgeToEdgeAtBothConvexAndConcaveCorners() {
        final Wall wall = new Wall(List.of(L));
        // Concave notch at (30, 20): interior lies in +x and -z, so miter point sits inset inside both edges.
        final List<Panel> atNotch = wall.near(30, 20, 0.8);
        assertEquals(2, atNotch.size());
        final double mx = 30.0 + Wall.INSET;
        final double mz = 20.0 - Wall.INSET;
        for (final Panel panel : atNotch) {
            final double[] t = Grounds.tangent(panel.yaw());
            final double hw = panel.width() * 0.5;
            final double d1 = Math.hypot((panel.x() - t[0] * hw) - mx, (panel.z() - t[1] * hw) - mz);
            final double d2 = Math.hypot((panel.x() + t[0] * hw) - mx, (panel.z() + t[1] * hw) - mz);
            assertTrue(Math.min(d1, d2) < 1e-6, "panel must end at exact miter corner: " + panel);
        }

        // Convex corner at (60, 0): miter point sits inset inside both edges, zero X-cross protrusion.
        final List<Panel> atConvex = wall.near(60, 0, 0.8);
        assertEquals(2, atConvex.size());
        final double cx = 60.0 - Wall.INSET;
        final double cz = Wall.INSET;
        for (final Panel panel : atConvex) {
            final double[] t = Grounds.tangent(panel.yaw());
            final double hw = panel.width() * 0.5;
            final double d1 = Math.hypot((panel.x() - t[0] * hw) - cx, (panel.z() - t[1] * hw) - cz);
            final double d2 = Math.hypot((panel.x() + t[0] * hw) - cx, (panel.z() + t[1] * hw) - cz);
            assertTrue(Math.min(d1, d2) < 1e-6, "panel must end at exact convex miter corner: " + panel);
        }
    }

    @Test
    void aPanelTurnsAlongItsEdgeWithItsNormalPointingInward() {
        final Wall wall = new Wall(List.of(L));

        assertEquals(0f, wall.near(10.5, 0, 0.1).getFirst().yaw());
        assertEquals(90f, wall.near(60, 10.5, 0.1).getFirst().yaw());

        // Reversing winding order still produces panels inset inside with inward-pointing normal.
        final Wall reversed = new Wall(List.of(area(0, 0, 0, 10, 10, 10, 10, 0)));
        final Panel north = reversed.near(5.5, 0, 0.1).getFirst();
        assertTrue(reversed.inside(north.x(), north.z()));
        final double rad = Math.toRadians(north.yaw());
        assertTrue(reversed.inside(north.x() - Math.sin(rad) * 0.5, north.z() + Math.cos(rad) * 0.5));
    }

    @Test
    void nearFindsPanelsAcrossCells() {
        final Wall wall = new Wall(List.of(area(-40, -40, 40, -40, 40, 40, -40, 40)));

        final long found = wall.near(0, -40, 32).size();

        assertEquals(64, found);
    }

    @Test
    void thePushPointsBackInsideFromBeyondAnEdgeAndFromTheNotch() {
        final Wall wall = new Wall(List.of(L));

        final double[] south = Push.velocity(wall, 10, -0.5, true, 0);
        final double[] notch = Push.velocity(wall, 20, 21, true, 0);

        assertArrayEquals(new double[] {0, Push.LIFT, Push.REBOUND}, south, 1e-9);
        assertArrayEquals(new double[] {0, Push.LIFT, -Push.REBOUND}, notch, 1e-9);
        assertNull(Push.velocity(wall, 10, 10, true, 0));
        assertNull(Push.velocity(wall, 10, 10, false, 0));
    }

    @Test
    void aPlayerOutsideASliverThinnerThanTheProbesReturnsToAPointInsideIt() {
        // About 0.1 blocks across: probes a quarter block to each side of an edge both land outside.
        final Wall wall = new Wall(List.of(area(0, 0, 100, 10, 101, 10, 1, 0)));

        final Area.Point back = wall.returnPoint(50, -2);

        assertTrue(wall.inside(back.x(), back.z()));
    }

    @Test
    void aPlayerBetweenASimplifiedChordAndTheOutlineIsSentBackToTheOutline() {
        // Simplifying the loop turns the bend at 5000, 5000 into a chord up to half a block outside the outline.
        final Wall wall = new Wall(List.of(area(0, 0, 5000, 5000, 10000, 10001, 10000, 0)));
        assertFalse(wall.inside(5000, 5000.01));

        final Area.Point back = wall.returnPoint(5000, 5000.01);
        assertTrue(Math.hypot(back.x() - 5000, back.z() - 5000) < 1, "returned to " + back);
        assertTrue(wall.inside(back.x(), back.z()));
        assertTrue(wall.inward(5000, 5000.01)[1] < 0, "the inward push must point into the outline");
        assertTrue(wall.distance(5000, 5000.01) < 0.02);
        final double[] normal = wall.nearbyNormal(5000, 5000.01, 0.1);
        assertNotNull(normal);
        assertTrue(normal[1] < 0);
    }

    @Test
    void aMoveThatCutsANearlyStraightBendIsACrossing() {
        // Simplifying the loop turns the bend at 5000, 5000 into a chord up to half a block outside the outline.
        final Wall wall = new Wall(List.of(area(0, 0, 5000, 5000, 10000, 10001, 10000, 0)));

        // Both ends and the midpoint lie inside; the move leaves the outline near the bend only.
        assertTrue(wall.inside(100, 99.88));
        assertTrue(wall.inside(6000, 6000.08));
        assertTrue(wall.inside(3050, 3049.98));
        assertFalse(wall.inside(5000, 5000.046));
        assertTrue(Double.isFinite(wall.exit(100, 99.88, 6000, 6000.08)));
    }

    @Test
    void aBlockBeyondAnEdgeOrACornerIsOutsideAndTheLastBlockBeforeItIsNot() {
        final Wall wall = new Wall(List.of(L));

        assertFalse(BorderWall.outside(wall, 59, 10));
        assertTrue(BorderWall.outside(wall, 60, 10));
        assertFalse(BorderWall.outside(wall, 59, 0));
        assertTrue(BorderWall.outside(wall, 60, -1));
        assertTrue(BorderWall.outside(wall, 59, -1));
        // The notch of the L: diagonally across its inner corner.
        assertFalse(BorderWall.outside(wall, 29, 19));
        assertTrue(BorderWall.outside(wall, 29, 20));
        assertFalse(BorderWall.outside(wall, 30, 20));
    }

    @Test
    void aPlayerOnFootIsPushedCleanlyInwardWithGroundClearingLift() {
        final Wall wall = new Wall(List.of(L));

        assertArrayEquals(
                new double[] {0, Push.WALK_LIFT, Push.WALK}, Push.velocity(wall, 10, -0.5, false, -0.08), 1e-9);
        assertArrayEquals(new double[] {0, 0.42, Push.WALK}, Push.velocity(wall, 10, -0.5, false, 0.42), 1e-9);
        assertTrue(Push.WALK < Push.REBOUND);
    }

    @Test
    void aPlayerOnFootApproachingTheWallGetsGentleInwardPushWithCooldownAndDiagonalSlide() {
        final Wall wall = new Wall(List.of(L));

        final double[] straight = Push.walk(wall, 10, 0.5, 0, -0.2, -0.08);
        assertEquals(0, straight[0], 1e-9);
        assertEquals(Push.WALK_LIFT, straight[1], 1e-9);
        assertTrue(straight[2] >= Push.WALK && straight[2] <= Push.WALK_MAX);
        // Diagonal approach pushes gently inward while preserving tangential slide along the wall.
        final double[] diag = Push.walk(wall, 10, 0.45, 0.15, -0.2, -0.08);
        assertTrue(diag[0] > 0, "diagonal slide keeps tangential direction");
        assertEquals(Push.WALK_LIFT, diag[1], 1e-9);
        assertTrue(diag[2] >= Push.WALK && diag[2] <= Push.WALK_MAX);
        // Upward jump velocity is preserved.
        final double[] jumping = Push.walk(wall, 10, 0.5, 0, -0.2, 0.42);
        assertEquals(0.42, jumping[1], 1e-9);
        // At a convex corner, tangential slide must not push the player out through the adjacent edge.
        final double[] cornerPush = Push.walk(wall, 59.8, 0.25, 0.25, -0.25, -0.08);
        assertNotNull(cornerPush);
        assertFalse(Double.isFinite(wall.exit(59.8, 0.25, 59.8 + cornerPush[0], 0.25 + cornerPush[2])));
        // Farther than CUSHION + step does not prematurely push.
        assertNull(Push.walk(wall, 10, 1.1, 0, -0.2, 0));
        assertNull(Push.walk(wall, 10, 0.3, 0.2, 0, 0));
        assertNull(Push.walk(wall, 10, 0.3, 0, 0.2, 0));
        assertFalse(Push.walkDue(1_000, 1_000 + Push.WALK_COOLDOWN - 1));
        assertTrue(Push.walkDue(1_000, 1_000 + Push.WALK_COOLDOWN));
    }

    @Test
    void anEntityBeyondTheBorderLineIsOutsideAndOneInsideIsNot() {
        final Wall wall = new Wall(List.of(L));

        assertFalse(BorderWall.outsideEntity(wall, 59.9, 10.0));
        assertTrue(BorderWall.outsideEntity(wall, 60.1, 10.0));
        assertTrue(BorderWall.outsideEntity(wall, 29.9, 20.1));
        assertFalse(BorderWall.outsideEntity(wall, 30.1, 20.1));
    }

    @Test
    void aPlayerJustOutsideTheOutlineIsPushedAlongTheInwardNormal() {
        final Wall wall = new Wall(List.of(L));

        assertArrayEquals(new double[] {0, Push.LIFT, Push.REBOUND}, Push.velocity(wall, 10, -0.01, true, 0), 1e-9);
    }

    @Test
    void aNestedMountSelectsTheOutermostVehicle() {
        final Entity root = mountedOn(null);
        final Entity middle = mountedOn(root);
        final Entity rider = mountedOn(middle);

        assertSame(root, Push.root(rider));
    }

    private static Entity mountedOn(final @Nullable Entity vehicle) {
        return (Entity) Proxy.newProxyInstance(
                Entity.class.getClassLoader(),
                new Class<?>[] {Entity.class},
                (_, method, _) -> switch (method.getName()) {
                    case "getVehicle" -> vehicle;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test
    void aVehiclePushKeepsItsVerticalMotion() {
        final Wall wall = new Wall(List.of(L));

        assertEquals(new Push.Mount(true, -Push.REBOUND, -0.08, 0), Push.mount(wall, 60.5, 10, 0, 0, .5, -0.08, false));
    }

    @Test
    void aMinecartOnRailsStopsWithoutAnUpwardPush() {
        final Wall wall = new Wall(List.of(L));

        assertEquals(new Push.Mount(false, 0, 0, 0), Push.mount(wall, 59, 10, .4, 0, .5, -0.08, true));
        assertNull(Push.mount(wall, 59, 10, 0, 0, .5, -0.08, true));
    }

    @Test
    void aMountCrossingAGapReturnsToItsPreviousPosition() {
        final Wall wall = new Wall(List.of(area(0, 0, 10, 0, 10, 10, 0, 10), area(11, 0, 20, 0, 20, 10, 11, 10)));
        assertEquals(new Push.Mount(true, 0, 0, 0), Push.mount(wall, 11.2, 5, 1.5, 0, .5, 0, true));
    }

    @Test
    void aPushWaitsHalfASecondAfterTheLast() {
        assertFalse(Push.due(1_000, 1_499));
        assertTrue(Push.due(1_000, 1_500));
    }

    @Test
    void thePixelLookFadesItsLastThreeBlocksAndTheFieldUsesStripModels() {
        assertEquals("border/pixel", Look.PIXEL.model(26.9, 2, false));
        assertEquals("border/pixel_fade_3", Look.PIXEL.model(27.5, 2, false));
        assertEquals("border/pixel_fade_2", Look.PIXEL.model(28.5, 2, true));
        assertEquals("border/pixel_fade_1", Look.PIXEL.model(29.5, 2, false));
        assertEquals("border/field_strip_8", Look.FIELD.stripModel(8));
        assertEquals(
                "border/field_fb_ground_d10_t0_4", Look.FIELD.fallbackGroundRampModel(10, new Strips.Fade(0, 0), 4, 0));
        assertEquals(
                "border/field_fb_ground_d16_t5_4_p4",
                Look.FIELD.fallbackGroundRampModel(16, new Strips.Fade(5, 5), 4, 4));
        assertEquals("border/field_fb_sky_t2_8", Look.FIELD.fallbackSkyModel(new Strips.Fade(2, 2), 8, 0, false));
        assertEquals("border/field_fb_sky_top_t3_8", Look.FIELD.fallbackSkyModel(new Strips.Fade(3, 3), 8, 0, true));
        assertEquals("border/field_fb_sky_snow_4_p4", Look.fallbackSkySnowModel(0, 4, 4, false));
        assertEquals("border/field_fb_sky_snow_far_top_4_p4", Look.fallbackSkySnowModel(3, 4, 4, true));
    }

    @Test
    void fieldStripCornersAndItemVertexShaderIdentifyQuadsWithoutVertexIndex() throws java.io.IOException {
        final java.nio.file.Path root = eu.nordtal.season.common.RepositoryRoot.path();
        final String vsh = java.nio.file.Files.readString(
                root.resolve("resource-pack/src/assets/minecraft/shaders/core/item.vsh"));
        assertFalse(vsh.contains("gl_VertexIndex"), "item.vsh must not depend on gl_VertexIndex");
        assertFalse(vsh.contains("gl_VertexID"), "item.vsh must not depend on gl_VertexID");

        for (final String look : List.of("field", "nether", "end")) {
            final java.awt.image.BufferedImage lut = javax.imageio.ImageIO.read(
                    root.resolve("resource-pack/src/assets/nordtal/textures/item/border/" + look + ".png")
                            .toFile());
            assertEquals(128, lut.getWidth());
            assertEquals(128, lut.getHeight());
            assertEquals(1, (lut.getRGB(0, 127) >>> 24) & 255, look + " BL corner alpha");
            assertEquals(2, (lut.getRGB(127, 127) >>> 24) & 255, look + " BR corner alpha");
            assertEquals(3, (lut.getRGB(0, 0) >>> 24) & 255, look + " TL corner alpha");
            assertEquals(4, (lut.getRGB(127, 0) >>> 24) & 255, look + " TR corner alpha");
            for (int w = 1; w <= 8; w++) {
                final String model = java.nio.file.Files.readString(root.resolve(
                        "resource-pack/src/assets/nordtal/models/item/border/" + look + "_strip_" + w + ".json"));
                assertFalse(model.contains("[0, 0, 16, 16]"), look + "_strip_" + w + " must inset UVs");
                assertTrue(model.contains("0.0625"), look + "_strip_" + w + " must inset UVs by half a texel");
                assertTrue(model.contains("15.9375"), look + "_strip_" + w + " must inset UVs by half a texel");
            }
        }
    }

    @Test
    void aWorldsEnvironmentChoosesItsFieldAndItsModel() {
        assertEquals(Look.FIELD, Look.of(World.Environment.NORMAL));
        assertEquals(Look.FIELD, Look.of(World.Environment.CUSTOM));
        assertEquals(Look.NETHER, Look.of(World.Environment.NETHER));
        assertEquals(Look.END, Look.of(World.Environment.THE_END));
        assertEquals("border/nether_strip_1", Look.NETHER.model(29.5, 0, false));
        assertEquals("border/end_fb_sky_top_t0_4", Look.END.fallbackSkyModel(new Strips.Fade(0, 0), 4, 0, true));
    }

    @Test
    void neighbouringPanelsAlternateBetweenEveryVariantWithoutNearbyRepeats() {
        final List<Integer> variants = new ArrayList<>();
        for (int x = 0; x < 64; x++) {
            variants.add(new Panel(x + 0.5, 10.25, 180).variant(Look.VARIANTS));
        }
        assertEquals(Look.VARIANTS, Set.copyOf(variants).size());
        assertNotEquals(variants.subList(0, Look.VARIANTS), variants.subList(Look.VARIANTS, Look.VARIANTS * 2));
        assertEquals(variants.get(5), new Panel(5.5, 10.25, 180).variant(Look.VARIANTS));
        for (int i = 0; i < variants.size(); i++) {
            for (int gap = 1; gap <= Look.VARIANTS / 2 && i + gap < variants.size(); gap++) {
                assertNotEquals(variants.get(i), variants.get(i + gap), "repeat at gap " + gap);
            }
        }
    }

    @Test
    void adjacentPanelsOnAFractionalDiagonalEdgeNeverShareAVariant() {
        final Wall diagonal = new Wall(List.of(area(2, 0, 52, 51, 2, 51)));
        final List<Panel> edge = diagonal.near(27, 25.5, 40).stream()
                .filter(p -> Math.abs(p.yaw() - (float) Math.toDegrees(Math.atan2(51, 50))) < 1f)
                .sorted(java.util.Comparator.comparingInt(Panel::slot))
                .toList();
        assertTrue(edge.size() > 20);
        for (int i = 0; i < edge.size() - 1; i++) {
            assertNotEquals(
                    edge.get(i).variant(Look.VARIANTS),
                    edge.get(i + 1).variant(Look.VARIANTS),
                    "adjacent repeat at slot " + edge.get(i).slot());
        }
        // Long diagonal edge where float yaw projection drifts across integer boundaries around slot 1140-1141.
        final Wall longDiag = new Wall(List.of(area(-12042.5, 6212.5, -8659.5, 7901.5, -12042.5, 7901.5)));
        final float longYaw = (float) Math.toDegrees(Math.atan2(7901.5 - 6212.5, 12042.5 - 8659.5));
        final List<Panel> longEdge = longDiag.near(-10351, 7057, 2500).stream()
                .filter(p -> Math.abs(p.yaw() - longYaw) < 1f)
                .sorted(java.util.Comparator.comparingInt(Panel::slot))
                .toList();
        assertTrue(longEdge.size() > 1200);
        for (int i = 0; i < longEdge.size() - 1; i++) {
            assertNotEquals(
                    longEdge.get(i).variant(Look.VARIANTS),
                    longEdge.get(i + 1).variant(Look.VARIANTS),
                    "adjacent repeat on long diagonal at slot "
                            + longEdge.get(i).slot());
        }
    }

    @Test
    void theWallOfEachWorldIsDrawnInTheLookOfItsEnvironment() {
        final CustomBorderSpec spec = Specs.createUnsafe(
                CustomBorderSpec.class,
                Map.of(
                        "worlds",
                        List.of(
                                worldSpec("nordtal", squareSpec("Spawn", 0, 0, 10, 10)),
                                worldSpec("nordtal_nether", squareSpec("Nether", 0, 0, 10, 10)),
                                worldSpec("nordtal_the_end", squareSpec("End", 0, 0, 10, 10)))));
        final Map<String, World.Environment> environments = Map.of(
                "nordtal", World.Environment.NORMAL,
                "nordtal_nether", World.Environment.NETHER,
                "nordtal_the_end", World.Environment.THE_END);

        final Map<String, Walls.Drawn> walls = Walls.read(
                        spec, "nordtal", environments::get, Set.of("Spawn"), List.of(), 0, 1)
                .walls();

        assertEquals(Look.FIELD, walls.get("nordtal").look());
        assertEquals(Look.NETHER, walls.get("nordtal_nether").look());
        assertEquals(Look.END, walls.get("nordtal_the_end").look());
    }

    @Test
    void allFieldLooksReadTheGroundUnderTheirPanelsWhilePixelDoesNot() {
        final Wall wall = new Wall(List.of(area(0, 0, 100, 0, 100, 10, 0, 10)));
        final Band.Ground ground = Band.Ground.of(64, 66.0);

        for (final Look look : List.of(Look.FIELD, Look.NETHER, Look.END)) {
            final Map<Panel, Band.Seen> seen = Band.seen(wall, look, 50, 0, false, panel -> ground);
            assertFalse(seen.isEmpty());
            assertTrue(seen.values().stream().allMatch(panel -> panel.ground().equals(ground)));
            assertEquals(
                    Band.seen(wall, Look.FIELD, 50, 0, false, panel -> ground).keySet(), seen.keySet());
        }
        assertTrue(Band.seen(wall, Look.PIXEL, 50, 0, false, panel -> ground).values().stream()
                .allMatch(panel -> panel.ground().equals(Band.Ground.UNKNOWN)));
    }

    @Test
    void allFieldLooksUseTheShaderFieldAndPixelDoesNot() {
        assertTrue(Look.FIELD.field());
        assertTrue(Look.NETHER.field());
        assertTrue(Look.END.field());
        assertFalse(Look.PIXEL.field());
    }

    @Test
    void theFieldStandsEightBlocksHigherThanThePixelLookForItsFallingSnow() {
        final double base = Band.base(64.4);

        assertEquals(61, base);
        assertEquals(77, base + Look.FIELD.height());
        assertEquals(69, base + Look.PIXEL.height());
    }

    @Test
    void theFieldReachesPastTheFadeOfAThirdPersonCamera() {
        final Wall wall = new Wall(List.of(area(0, 0, 100, 0, 100, 10, 0, 10)));

        assertTrue(seenAt(wall, Look.FIELD, 82.5));
        assertFalse(seenAt(wall, Look.PIXEL, 82.5));
        assertTrue(seenAt(wall, Look.PIXEL, 79.5));
    }

    /** Whether a player standing at 50, 0 on the wall's ground is sent a panel near {@code x} on its edge at z 0. */
    private static boolean seenAt(final Wall wall, final Look look, final double x) {
        return Band.seen(wall, look, 50, 0, false, panel -> Band.Ground.flat(64)).keySet().stream()
                .anyMatch(panel -> Math.abs(panel.z() - Wall.INSET) < 1e-6 && Math.abs(panel.x() - x) < 0.05);
    }

    @Test
    void aChangeAddsRemovesAndRemodelsOnlyWhatDiffers() {
        final Panel kept = new Panel(0, 0, 0);
        final Panel faded = new Panel(1, 0, 0);
        final Panel gone = new Panel(2, 0, 0);
        final Panel added = new Panel(3, 0, 0);
        final Panel lower = new Panel(4, 0, 0);

        final Band.Change change = Band.change(
                Map.of(
                        kept,
                        seen("border/pixel"),
                        faded,
                        seen("border/pixel"),
                        gone,
                        seen("border/pixel"),
                        lower,
                        new Band.Seen("border/field", Band.Ground.flat(64))),
                Map.of(
                        kept,
                        seen("border/pixel"),
                        faded,
                        seen("border/pixel_fade_1"),
                        added,
                        seen("border/pixel"),
                        lower,
                        new Band.Seen("border/field", Band.Ground.flat(65))));

        assertEquals(Map.of(added, seen("border/pixel")), change.added());
        assertEquals(List.of(gone), change.removed());
        assertEquals(
                Map.of(faded, seen("border/pixel_fade_1"), lower, new Band.Seen("border/field", Band.Ground.flat(65))),
                change.remodelled());
    }

    private static Band.Seen seen(final String model) {
        return new Band.Seen(model, Band.Ground.UNKNOWN);
    }

    @Test
    void theBandStandsFromThreeBelowTheFeet() {
        assertEquals(61, Band.base(64.4));
        assertEquals(-5, Band.base(-1.5));
    }

    @Test
    void panelCountForLengthReturnsOneForShortStubsAndRoundsLongerEdges() {
        assertEquals(1, Wall.panelCountForLength(0.05));
        assertEquals(1, Wall.panelCountForLength(1.20));
        assertEquals(2, Wall.panelCountForLength(1.24));
        assertEquals(2, Wall.panelCountForLength(1.5));
        assertEquals(2, Wall.panelCountForLength(2.4));
        assertEquals(3, Wall.panelCountForLength(2.6));
    }
}
