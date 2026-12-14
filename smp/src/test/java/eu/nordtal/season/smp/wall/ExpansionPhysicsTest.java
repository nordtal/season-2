package eu.nordtal.season.smp.wall;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.smp.config.CustomBorderSpec;
import eu.nordtal.season.spec.Specs;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.junit.jupiter.api.Test;

/** Simulates Minecraft 26.3 client {@code Display.Transformation} interpolation across region expansions. */
class ExpansionPhysicsTest {

    private static final double GAP_LIMIT = 0.015;
    private static final double OVERLAP_LIMIT = 0.015;
    private static final double CORNER_LIMIT = 0.05;

    @Test
    void concentricExpansionWithMidExpansionLandingHasZeroCracksOverlapsBlanksOrTiltedWedges() {
        final CustomBorderSpec spec =
                borderSpec(List.of(square("departure", 173, -12, 197, 12), square("foothold", 160, -25, 210, 25)));
        runExpansionScenario(spec, Set.of("departure"), List.of("foothold"), 1.5, 188.5, 66.0, -3.5, 110, 220);
    }

    @Test
    void adjacentTrapezoidExpansionHasZeroCracksOverlapsBlanksOrTiltedWedges() {
        final CustomBorderSpec spec = borderSpec(
                List.of(square("base", 165, -12, 196, 12), polygon("east", 196, -12, 208, -6, 208, 6, 196, 12)));
        runExpansionScenario(spec, Set.of("base"), List.of("east"), 2.0, 186.5, 67.0, 0.5, 100, 175);
    }

    @Test
    void groundExpansionAcrossSlopedHillsNeverTiltsFallbackQuadsOrDropsCoverage() {
        final CustomBorderSpec spec =
                borderSpec(List.of(square("departure", 173, -12, 197, 12), square("foothold", 160, -25, 210, 25)));
        runExpansionScenario(spec, Set.of("departure"), List.of("foothold"), 1.5, 188.5, 64.0, -3.5, 0, 210);
    }

    @Test
    void severeServerTickJitterWhereTwoTicksCollideInOneClientTickStillHasZeroDefects() {
        final CustomBorderSpec spec = borderSpec(
                List.of(square("base", 165, -12, 196, 12), polygon("east", 196, -12, 208, -6, 208, 6, 196, 12)));
        final AtomicLong now = new AtomicLong(10_000L);
        final AtomicBoolean flying = new AtomicBoolean(true);
        final DisplayClientSim client = new DisplayClientSim();
        final BorderWall border = startBorder(2.0, now, client);
        final List<Player> online = List.of(fakePlayer(fakeWorld(), UUID.randomUUID(), 186.5, 67.0, 0.5, flying));
        border.apply(spec, online);
        border.regions(Set.of("base"), online);
        client.drainAndTick(1);
        assertWallClean(client, "jitter initial", 0.0);

        border.open(List.of("east"), online);
        long clientClock = now.get();
        int coalesced = 0;
        int serverTicksSinceClientTick = 0;
        final long[] pattern = {50L, 18L, 82L};
        for (int tick = 1; tick <= 190; tick++) {
            if (tick == 100) {
                flying.set(false);
            }
            now.addAndGet(pattern[(tick - 1) % pattern.length]);
            border.tick(online);
            serverTicksSinceClientTick++;
            int dueClientTicks = 0;
            while (clientClock + 50L <= now.get()) {
                clientClock += 50L;
                dueClientTicks++;
            }
            if (dueClientTicks > 0) {
                if (serverTicksSinceClientTick >= 2) {
                    coalesced++;
                }
                serverTicksSinceClientTick = 0;
                client.drainAndTick(dueClientTicks);
                for (final double pt : new double[] {0.0, 0.25, 0.5, 0.75, 0.99}) {
                    assertWallClean(client, "jitter tick=" + tick + " pt=" + pt, pt);
                }
            }
        }
        assertTrue(coalesced > 0, "severe jitter must coalesce two server ticks before a client tick");
        assertEquals(false, border.spreading(), "jitter expansion must complete");
    }

    @Test
    void lowFpsShaderClientWithStaleLastProgressAndFrameSpikesHasZeroCracksOrOverlaps() {
        final CustomBorderSpec adjacent = borderSpec(
                List.of(square("base", 165, -12, 196, 12), polygon("east", 196, -12, 208, -6, 208, 6, 196, 12)));
        for (final long frameMs : new long[] {59L, 67L}) {
            for (final long phase : new long[] {0L, 19L, 37L}) {
                runLowFpsScenario(
                        adjacent, Set.of("base"), List.of("east"), 2.0, 186.5, 67.0, 0.5, 100, 190, frameMs, phase);
            }
        }
        final CustomBorderSpec concentric =
                borderSpec(List.of(square("departure", 173, -12, 197, 12), square("foothold", 160, -25, 210, 25)));
        for (final long frameMs : new long[] {59L, 67L}) {
            runLowFpsScenario(
                    concentric,
                    Set.of("departure"),
                    List.of("foothold"),
                    1.5,
                    188.5,
                    66.0,
                    -3.5,
                    110,
                    235,
                    frameMs,
                    17L);
        }
    }

    private static void runLowFpsScenario(
            final CustomBorderSpec spec,
            final Set<String> initial,
            final List<String> toOpen,
            final double speed,
            final double px,
            final double py,
            final double pz,
            final int landAtTick,
            final int totalTicks,
            final long frameMs,
            final long phaseMs) {
        final AtomicLong now = new AtomicLong(10_000L);
        final AtomicBoolean flying = new AtomicBoolean(landAtTick > 0);
        final DisplayClientSim client = new DisplayClientSim();
        final BorderWall border = startBorder(speed, now, client);
        final List<Player> online = List.of(fakePlayer(fakeWorld(), UUID.randomUUID(), px, py, pz, flying));
        border.apply(spec, online);
        border.regions(initial, online);
        client.drainAndTick(1);
        assertWallClean(client, "lowfps initial", 0.0);

        border.open(toOpen, online);
        final long startMs = now.get();
        final long endMs = startMs + totalTicks * 50L;
        long nextServerMs = startMs + 50L;
        long nextFrameMs = startMs + phaseMs + frameMs;
        long clientTickClock = startMs;
        int serverTick = 0;
        int frame = 0;
        while (nextServerMs <= endMs || nextFrameMs <= endMs) {
            if (nextServerMs <= nextFrameMs) {
                now.set(nextServerMs);
                serverTick++;
                if (landAtTick > 0 && serverTick == landAtTick) {
                    flying.set(false);
                }
                border.tick(online);
                nextServerMs += 50L;
            } else {
                final long frameTime = nextFrameMs;
                frame++;
                int ticks = 0;
                while (clientTickClock + 50L <= frameTime) {
                    clientTickClock += 50L;
                    ticks++;
                }
                final double pt = Math.clamp((frameTime - clientTickClock) / 50.0, 0.0, 0.999);
                client.drainAndTick(ticks);
                assertWallClean(
                        client,
                        "lowfps(" + frameMs + "/" + phaseMs + ") frame=" + frame + " t=" + (frameTime - startMs) + "ms",
                        pt);
                // Periodic 125 ms shader/GC frame spikes let two server ticks coalesce in processQueuedPackets().
                nextFrameMs += (frame % 7 == 0) ? 125L : frameMs;
            }
        }
        assertEquals(false, border.spreading(), "lowfps expansion must complete");
        assertTrue(client.visibleFieldCount() > 0, "lowfps field strips must remain visible");
        assertTrue(client.visibleFallbackCount() > 0, "lowfps fallback strips must remain visible");
    }

    private static void runExpansionScenario(
            final CustomBorderSpec spec,
            final Set<String> initial,
            final List<String> toOpen,
            final double speed,
            final double px,
            final double py,
            final double pz,
            final int landAtTick,
            final int totalTicks) {
        final AtomicLong now = new AtomicLong(10_000L);
        final AtomicBoolean flying = new AtomicBoolean(landAtTick > 0);
        final DisplayClientSim client = new DisplayClientSim();
        final BorderWall border = startBorder(speed, now, client);
        final List<Player> online = List.of(fakePlayer(fakeWorld(), UUID.randomUUID(), px, py, pz, flying));
        border.apply(spec, online);
        border.regions(initial, online);
        client.clientTick();
        assertWallClean(client, "initial", 0.0);

        border.open(toOpen, online);
        long clientClock = now.get();
        for (int tick = 1; tick <= totalTicks; tick++) {
            if (landAtTick > 0 && tick == landAtTick) {
                flying.set(false);
            }
            final long stepMs = (tick % 3 == 0) ? 42L : (tick % 3 == 1 ? 58L : 50L);
            now.addAndGet(stepMs);
            border.tick(online);
            while (clientClock + 50L <= now.get()) {
                clientClock += 50L;
                client.clientTick();
                for (final double pt : new double[] {0.0, 0.25, 0.5, 0.75, 0.99}) {
                    assertWallClean(client, "tick=" + tick + " pt=" + pt, pt);
                }
            }
        }
        assertEquals(false, border.spreading(), "expansion must complete within simulation window");
        assertTrue(client.visibleFieldCount() > 0, "field strips must remain visible after settle");
        assertTrue(client.visibleFallbackCount() > 0, "fallback strips must remain visible after settle");
    }

    private static BorderWall startBorder(final double speed, final AtomicLong now, final DisplayClientSim client) {
        final Grounds grounds = new Grounds((w, bx, bz, fromY) ->
                63 + (int) Math.round(3.0 * Math.sin(bx * 0.08) + 2.0 * Math.cos(bz * 0.09)));
        return new BorderWall(
                clock(now), Runnable::run, ignored -> {}, ignored -> true, "world", () -> speed, client, grounds);
    }

    private static void assertWallClean(final DisplayClientSim client, final String label, final double pt) {
        final List<DisplayClientSim.Span> fieldSpans = client.renderFieldSpans(pt);
        assertTrue(!fieldSpans.isEmpty(), "blank field wall at " + label);
        checkLayerSpans(fieldSpans, "field " + label, true);

        final List<DisplayClientSim.Span> fbSpans = client.renderFallbackSpans(pt, label);
        assertTrue(!fbSpans.isEmpty(), "blank fallback wall at " + label);
        final Map<String, List<DisplayClientSim.Span>> byBand = new HashMap<>();
        for (final DisplayClientSim.Span span : fbSpans) {
            byBand.computeIfAbsent(span.band(), ignored -> new ArrayList<>()).add(span);
        }
        assertTrue(!byBand.isEmpty(), "no fallback band rendered at " + label);
        final boolean hasGround = fbSpans.stream().anyMatch(s -> s.band().startsWith("GROUND:"));
        final boolean hasSky = fbSpans.stream()
                .anyMatch(s -> s.band().startsWith("SKY:") || s.band().startsWith("RISING:"));
        assertTrue(hasGround ^ hasSky, "double-layer flash (both GROUND and SKY visible) at " + label);
        for (final Map.Entry<String, List<DisplayClientSim.Span>> entry : byBand.entrySet()) {
            final boolean closedLoop =
                    !entry.getKey().equals("RISING:lower") && !entry.getKey().startsWith("SKY_SNOW:");
            checkLayerSpans(entry.getValue(), "fallback[" + entry.getKey() + "] " + label, closedLoop);
        }
    }

    private static void checkLayerSpans(
            final List<DisplayClientSim.Span> spans, final String label, final boolean closedLoop) {
        final List<List<DisplayClientSim.Span>> edges = groupEdges(spans);
        if (closedLoop) {
            assertTrue(!edges.isEmpty(), "no drawable edges remained at " + label);
        }
        for (final List<DisplayClientSim.Span> edge : edges) {
            edge.sort(Comparator.comparingDouble(DisplayClientSim.Span::sMin));
            for (int i = 0; i + 1 < edge.size(); i++) {
                final DisplayClientSim.Span a = edge.get(i);
                final DisplayClientSim.Span b = edge.get(i + 1);
                final double gap = b.sMin() - a.sMax();
                assertTrue(
                        gap <= GAP_LIMIT,
                        "gap=" + String.format("%.4f", gap) + " at " + label + " between " + a + " and " + b);
                assertTrue(
                        -gap <= OVERLAP_LIMIT,
                        "overlap=" + String.format("%.4f", -gap) + " at " + label + " between " + a + " and " + b);
            }
        }
        if (closedLoop) {
            checkCornerClosure(edges, label);
        }
    }

    private static List<List<DisplayClientSim.Span>> groupEdges(final List<DisplayClientSim.Span> spans) {
        final List<List<DisplayClientSim.Span>> edges = new ArrayList<>();
        for (final DisplayClientSim.Span span : spans) {
            if (span.width() < 0.01) {
                continue;
            }
            List<DisplayClientSim.Span> target = null;
            for (final List<DisplayClientSim.Span> group : edges) {
                final DisplayClientSim.Span ref = group.getFirst();
                if (Math.abs(ref.yaw() - span.yaw()) < 0.1f && Math.abs(ref.perp() - span.perp()) < 0.05) {
                    target = group;
                    break;
                }
            }
            if (target == null) {
                target = new ArrayList<>();
                edges.add(target);
            }
            target.add(span);
        }
        return edges;
    }

    private static void checkCornerClosure(final List<List<DisplayClientSim.Span>> edges, final String label) {
        final List<double[]> endpoints = new ArrayList<>(edges.size() * 2);
        for (int ei = 0; ei < edges.size(); ei++) {
            final List<DisplayClientSim.Span> edge = edges.get(ei);
            final DisplayClientSim.Span first = edge.getFirst();
            final DisplayClientSim.Span last = edge.getLast();
            endpoints.add(pointAt(first.yaw(), first.perp(), first.sMin(), ei));
            endpoints.add(pointAt(last.yaw(), last.perp(), last.sMax(), ei));
        }
        for (int i = 0; i < endpoints.size(); i++) {
            final double[] p = endpoints.get(i);
            double nearest = Double.POSITIVE_INFINITY;
            for (int j = 0; j < endpoints.size(); j++) {
                if (i == j || (int) endpoints.get(j)[2] == (int) p[2]) {
                    continue;
                }
                final double d =
                        Math.hypot(p[0] - endpoints.get(j)[0], p[1] - endpoints.get(j)[1]);
                if (d < nearest) {
                    nearest = d;
                }
            }
            assertTrue(
                    nearest <= CORNER_LIMIT,
                    "corner gap=" + String.format("%.4f", nearest) + " at " + label + " near (" + p[0] + "," + p[1]
                            + ")");
        }
    }

    private static double[] pointAt(final float yaw, final double perp, final double s, final int edgeIdx) {
        final double[] t = Grounds.tangent(yaw);
        return new double[] {t[0] * s - t[1] * perp, t[1] * s + t[0] * perp, edgeIdx};
    }

    private static World fakeWorld() {
        final Block airBlock = (Block) Proxy.newProxyInstance(
                Block.class.getClassLoader(),
                new Class<?>[] {Block.class},
                (_, method, _) -> switch (method.getName()) {
                    case "isLiquid", "isPassable" -> false;
                    case "getType" -> org.bukkit.Material.GRASS_BLOCK;
                    case "getLightFromSky" -> (byte) 15;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        return (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[] {World.class},
                (_, method, args) -> switch (method.getName()) {
                    case "getName" -> "world";
                    case "getEnvironment" -> World.Environment.NORMAL;
                    case "getTime" -> 6_000L;
                    case "getMinHeight" -> -64;
                    case "getMaxHeight" -> 320;
                    case "hasCeiling" -> false;
                    case "isChunkLoaded" -> true;
                    case "getHighestBlockYAt" -> {
                        final int bx = (Integer) args[0];
                        final int bz = (Integer) args[1];
                        yield 63 + (int) Math.round(3.0 * Math.sin(bx * 0.08) + 2.0 * Math.cos(bz * 0.09));
                    }
                    case "getBlockAt" -> airBlock;
                    case "hasCollisionsIn" -> true;
                    case "getEntitiesByClass" -> List.of();
                    case "getPlayers" -> List.of();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static Player fakePlayer(
            final World world,
            final UUID id,
            final double x,
            final double y,
            final double z,
            final AtomicBoolean flying) {
        final Location loc = new Location(world, x, y, z);
        final BoundingBox box = new BoundingBox(x - 0.3, y, z - 0.3, x + 0.3, y + 1.8, z + 0.3);
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[] {Player.class},
                (proxy, method, _) -> switch (method.getName()) {
                    case "getUniqueId" -> id;
                    case "getWorld" -> world;
                    case "getLocation" -> loc;
                    case "getEyeHeight" -> 1.62;
                    case "isOnline" -> true;
                    case "isFlying" -> flying.get();
                    case "isGliding", "isInWater", "isInLava", "isClimbing" -> false;
                    case "getVehicle" -> null;
                    case "getBoundingBox" -> box;
                    case "getGameMode" -> org.bukkit.GameMode.CREATIVE;
                    case "equals" -> false;
                    case "hashCode" -> id.hashCode();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static CustomBorderSpec borderSpec(final List<CustomBorderSpec.Polygon> polygons) {
        return Specs.createUnsafe(
                CustomBorderSpec.class,
                Map.of(
                        "worlds",
                        List.of(Specs.createUnsafe(
                                CustomBorderSpec.World.class,
                                Map.of("world", "world", "enabled", true, "polygons", polygons)))));
    }

    private static CustomBorderSpec.Polygon square(
            final String name, final int minX, final int minZ, final int maxX, final int maxZ) {
        return polygon(name, minX, minZ, maxX, minZ, maxX, maxZ, minX, maxZ);
    }

    private static CustomBorderSpec.Polygon polygon(final String name, final int... coords) {
        final List<CustomBorderSpec.Corner> corners = new ArrayList<>();
        for (int i = 0; i < coords.length; i += 2) {
            corners.add(Specs.createUnsafe(CustomBorderSpec.Corner.class, Map.of("x", coords[i], "z", coords[i + 1])));
        }
        return Specs.createUnsafe(CustomBorderSpec.Polygon.class, Map.of("name", name, "corners", corners));
    }

    private static Clock clock(final AtomicLong millis) {
        return new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(final ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return Instant.ofEpochMilli(millis.get());
            }
        };
    }
}
