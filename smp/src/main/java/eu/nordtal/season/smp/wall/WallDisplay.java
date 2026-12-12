package eu.nordtal.season.smp.wall;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;

/** Manages packet-based wall strips, ground heights, lighting and skyward stretches for online viewers. */
final class WallDisplay {

    private final Sink packets;
    private final Grounds grounds = new Grounds();
    private final Map<UUID, Viewer> viewers = new HashMap<>();
    private final Clock clock;
    private final Consumer<Runnable> nextTick;

    WallDisplay(final Clock clock, final Consumer<Runnable> nextTick) {
        this(clock, nextTick, new WallPackets());
    }

    WallDisplay(final Clock clock, final Consumer<Runnable> nextTick, final Sink packets) {
        this.clock = clock;
        this.nextTick = nextTick;
        this.packets = packets;
    }

    void clearGrounds() {
        grounds.clear();
    }

    void clearGrounds(final String world) {
        grounds.clear(world);
    }

    void removeViewer(final UUID id) {
        viewers.remove(id);
    }

    void clear(final Player player) {
        final Viewer viewer = viewers.remove(player.getUniqueId());
        if (viewer != null) {
            packets.remove(player.getUniqueId(), viewer.forgetAll());
        }
    }

    /** Forgets the grounds near a changed block beside the wall, and tells whether there were any. */
    boolean changed(final Map<String, Walls.Drawn> walls, final Block block) {
        final Walls.Drawn drawn = walls.get(block.getWorld().getName());
        if (drawn == null
                || !drawn.look().field()
                || drawn.wall()
                        .near(block.getX() + 0.5, block.getZ() + 0.5, Grounds.INVALIDATE_RADIUS)
                        .isEmpty()) {
            return false;
        }
        grounds.invalidate(block.getWorld().getName(), block.getX(), block.getZ());
        return true;
    }

    /** Draws the wall again for every player whose shown panels may stand on the ground at {@code at}. */
    void redrawNear(final Map<String, Walls.Drawn> walls, final Location at) {
        final double reach = Band.reach(Look.FIELD) + Grounds.SPREAD;
        for (final Player player : at.getWorld().getPlayers()) {
            final Location location = Objects.requireNonNull(player.getLocation());
            final double dx = location.getX() - at.getX();
            final double dz = location.getZ() - at.getZ();
            if (player.isOnline() && viewers.containsKey(player.getUniqueId()) && dx * dx + dz * dz <= reach * reach) {
                show(walls, player, location);
            }
        }
    }

    /** Sends the player what changed in their part of the wall at {@code at}. */
    void show(final Map<String, Walls.Drawn> walls, final Player player, final Location at) {
        final UUID id = player.getUniqueId();
        final String world = at.getWorld().getName();
        final Walls.Drawn drawn = walls.get(world);
        final Viewer before = viewers.get(id);
        if (before != null && !before.world().equals(world)) {
            viewers.remove(id);
        }
        if (drawn == null) {
            if (before != null && before.world().equals(world)) {
                clear(player);
            }
            return;
        }
        final Viewer viewer = viewers.computeIfAbsent(id, ignored -> new Viewer(world));
        final Look look = drawn.look();
        if (look.field()) {
            packets.remove(id, viewer.forget(viewer.shown().keySet()));
            showStrips(id, viewer, drawn, player, at);
            return;
        }
        packets.remove(id, viewer.forgetFields(viewer.fieldStrips().keySet()));
        packets.remove(id, viewer.forgetFallbacks(viewer.fallbackStrips().keySet()));
        final Map<Panel, Band.Seen> seen =
                Band.seen(drawn.wall(), look, at.getX(), at.getZ(), false, panel -> Band.Ground.UNKNOWN);
        final Band.Change change = Band.change(viewer.seen(), seen);
        packets.remove(id, viewer.forget(change.removed()));
        change.remodelled()
                .forEach((panel, after) ->
                        packets.remodel(id, viewer.remodel(panel, after, new Band.Range(0, 0)), after));
        showPixel(id, viewer, change, Band.base(at.getY()));
    }

    /** Advances skyward stretch and syncs Overworld day and night fallback brightness for {@code player}. */
    void tick(final Map<String, Walls.Drawn> walls, final Player player) {
        stretch(walls, player);
        final Walls.Drawn drawn = walls.get(player.getWorld().getName());
        if (drawn != null && drawn.look() == Look.FIELD) {
            syncLighting(player.getUniqueId(), drawn.look(), player.getWorld().getTime());
        }
    }

    /** Updates Overworld fallback strip brightness only when day or night flips for {@code id}. */
    void syncLighting(final UUID id, final Look look, final long worldTime) {
        if (look != Look.FIELD) {
            return;
        }
        final Viewer viewer = viewers.get(id);
        if (viewer == null) {
            return;
        }
        final boolean night = WallPackets.isNight(worldTime);
        if (night == viewer.fallbackNight()) {
            return;
        }
        viewer.markFallbackNight(night);
        final int brightness = WallPackets.fallbackBright(look, night);
        for (final Viewer.ShownFallback shown : viewer.fallbackStrips().values()) {
            packets.updateFallbackBrightness(id, shown.id(), brightness);
        }
    }

    /** Stretches the field's strips up to the build limit once the player flies, and back once they are down. */
    void stretch(final Map<String, Walls.Drawn> walls, final Player player) {
        final Viewer viewer = viewers.get(player.getUniqueId());
        final Walls.Drawn drawn = walls.get(player.getWorld().getName());
        if (viewer == null || drawn == null || !drawn.look().field()) {
            return;
        }
        final World world = player.getWorld();
        final Entity moving = Push.root(player);
        final BoundingBox body = moving.getBoundingBox();
        final boolean skyward = Band.skyward(
                viewer.skyward(),
                player.isFlying(),
                player.isGliding(),
                moving.isInWater() || moving.isInLava() || player.isClimbing(),
                free -> !world.hasCollisionsIn(new BoundingBox(
                        body.getMinX(),
                        body.getMinY() - free,
                        body.getMinZ(),
                        body.getMaxX(),
                        body.getMinY(),
                        body.getMaxZ())));
        final long now = clock.millis();
        final Location at = Objects.requireNonNull(player.getLocation());
        final boolean turned = skyward != viewer.skyward();
        if (turned) {
            viewer.turn(skyward, now);
        }
        // Only this once-per-tick path advances the reveal, so a movement redraw in the same tick cannot add a second.
        final int reveal = skyReveal(
                viewer,
                viewer.anchorFeet(at.getY()),
                viewer.stretched(now),
                world.getMinHeight(),
                world.getMaxHeight(),
                true);
        if (turned || reveal != viewer.lastSkyReveal()) {
            viewer.markSkyReveal(reveal);
            show(walls, player, at);
        }
    }

    /**
     * How many flight segments the fallback shows, none once the wall is on the ground.
     * The shown ones stay while the wall sinks back. While it rises, each {@code advance} adds one, so takeoff spawns
     * the segments one per tick.
     */
    static int skyReveal(
            final Viewer viewer,
            final double playerY,
            final double stretched,
            final int minHeight,
            final int maxHeight,
            final boolean advance) {
        if (!viewer.skyward() && stretched <= 0.05) {
            return 0;
        }
        final int total = Strips.skySegments(playerY, minHeight, maxHeight).size();
        final int shown = Math.min(total, viewer.lastSkyReveal());
        if (viewer.skyward()) {
            return advance ? Math.min(total, shown + 1) : shown;
        }
        return Math.min(total, Math.max(1, shown));
    }

    private void showStrips(
            final UUID id, final Viewer viewer, final Walls.Drawn drawn, final Player player, final Location at) {
        final World world = at.getWorld();
        final Look look = drawn.look();
        final int feetAnchor = viewer.anchorFeet(at.getY());
        final int eye = (int) Math.floor(at.getY() + player.getEyeHeight());
        final long now = clock.millis();
        final Map<Panel, Band.Ground> panelGrounds = new HashMap<>();
        for (final Panel panel : drawn.wall().near(at.getX(), at.getZ(), Band.reach(look))) {
            panelGrounds.put(panel, grounds.at(world, drawn.wall(), panel, eye, now));
        }
        final double y = Band.anchor(world.getMaxHeight());
        final float viewRange = Band.viewRange(world.getMinHeight(), world.getMaxHeight());
        final double stretched = viewer.stretched(now);
        final int left = viewer.left(now);
        final Map<Strips.FieldKey, Strips.FieldStrip> fields = Strips.fieldStrips(
                look, panelGrounds, at.getX(), feetAnchor, at.getZ(), world.getMinHeight(), world.getMaxHeight());
        syncFieldStrips(id, viewer, y, viewRange, stretched, left, fields);

        final int reveal = skyReveal(viewer, feetAnchor, stretched, world.getMinHeight(), world.getMaxHeight(), false);
        final Map<Strips.FallbackKey, Strips.FallbackStrip> fallbacks = Strips.fallbackStrips(
                look,
                panelGrounds,
                at.getX(),
                feetAnchor,
                at.getZ(),
                viewer.skyward(),
                stretched,
                world.getMinHeight(),
                world.getMaxHeight(),
                reveal,
                viewer.fallbackTiers());
        viewer.markSkyReveal(reveal);
        syncLighting(id, look, world.getTime());
        syncFallbackStrips(
                id, viewer, look, y, viewRange, WallPackets.fallbackBright(look, viewer.fallbackNight()), fallbacks);
    }

    void syncFieldStrips(
            final UUID id,
            final Viewer viewer,
            final double y,
            final float viewRange,
            final double stretched,
            final int left,
            final Map<Strips.FieldKey, Strips.FieldStrip> targetStrips) {
        viewers.putIfAbsent(id, viewer);
        final List<Strips.FieldKey> removed = new ArrayList<>();
        for (final Strips.FieldKey key : viewer.fieldStrips().keySet()) {
            if (!targetStrips.containsKey(key)) {
                removed.add(key);
            }
        }
        packets.remove(id, viewer.forgetFields(removed));

        final List<SpawnedField> spawned = new ArrayList<>();
        final int ticks = left > 0 ? left : Band.GROUND_TICKS;
        final boolean skyward = viewer.skyward();
        for (final Strips.FieldStrip strip : targetStrips.values()) {
            final Band.Range current = Band.range(strip.grounded(), strip.sky(), stretched);
            final Band.Range target = skyward ? strip.sky() : strip.grounded();
            final Viewer.ShownField before = viewer.fieldStrips().get(strip.key());
            if (before == null) {
                final int entity = packets.newId();
                viewer.addField(strip, entity, y, skyward);
                packets.spawnFieldStrip(id, entity, strip, y, viewRange, current);
                spawned.add(new SpawnedField(strip.key(), entity));
            } else {
                final Band.Range beforeTarget = before.targetSky() ? before.sky() : before.grounded();
                final boolean appearanceChanged = !before.appearance().equals(strip.appearance());
                final boolean rangeChanged = !beforeTarget.equals(target) || before.targetSky() != skyward;
                if (appearanceChanged || rangeChanged) {
                    final int entity = viewer.updateField(strip, skyward);
                    if (appearanceChanged) {
                        packets.remodelFieldStrip(id, entity, strip.appearance());
                    }
                    if (rangeChanged) {
                        packets.stretchFieldStrip(id, entity, y, target, ticks);
                    }
                }
            }
        }
        if (!spawned.isEmpty()) {
            if (left > 0) {
                settleStretch(id, viewer, spawned);
            }
            settleSpawnedFields(id, viewer, viewRange, spawned);
        }
    }

    void syncFallbackStrips(
            final UUID id,
            final Viewer viewer,
            final Look look,
            final double y,
            final float viewRange,
            final int brightness,
            final Map<Strips.FallbackKey, Strips.FallbackStrip> targetStrips) {
        viewers.putIfAbsent(id, viewer);
        final List<SpawnedFallback> spawned = new ArrayList<>();
        // Spawn new strips first to avoid a blank frame during takeoff or landing.
        for (final Strips.FallbackStrip strip : targetStrips.values()) {
            final Viewer.ShownFallback before = viewer.fallbackStrips().get(strip.key());
            if (before == null) {
                final int entity = packets.newId();
                viewer.addFallback(strip, entity, y);
                packets.spawnFallbackStrip(id, entity, strip, y, viewRange, brightness);
                spawned.add(new SpawnedFallback(strip.key(), entity));
            } else {
                final boolean modelChanged = !before.model().equals(strip.model());
                final boolean moved = before.anchorY() != strip.anchorY();
                if (modelChanged || moved) {
                    final int entity = viewer.updateFallback(strip);
                    if (modelChanged) {
                        packets.remodelFallbackStrip(id, entity, strip.model());
                    }
                    if (moved) {
                        packets.moveFallbackStrip(id, entity, before.y(), strip.anchorY(), Band.GROUND_TICKS);
                    }
                }
            }
        }

        final List<Strips.FallbackKey> removed = new ArrayList<>();
        for (final Strips.FallbackKey key : viewer.fallbackStrips().keySet()) {
            if (!targetStrips.containsKey(key)) {
                removed.add(key);
            }
        }
        packets.remove(id, viewer.forgetFallbacks(removed));
        if (!spawned.isEmpty()) {
            settleSpawnedFallbacks(id, viewer, look, viewRange, spawned);
        }
    }

    /** Sends newly spawned field strips their stretch target a tick later, once the client has ticked them. */
    private void settleStretch(final UUID id, final Viewer viewer, final Collection<SpawnedField> strips) {
        nextTick.accept(() -> {
            if (viewers.get(id) != viewer) {
                return;
            }
            final int ticks = viewer.left(clock.millis());
            for (final SpawnedField spawned : strips) {
                final Viewer.ShownField current = viewer.fieldStrips().get(spawned.key());
                if (current != null && current.id() == spawned.entity()) {
                    final Band.Range target = viewer.skyward() ? current.sky() : current.grounded();
                    packets.stretchFieldStrip(id, current.id(), current.y(), target, ticks);
                }
            }
        });
    }

    /** Resends field strip metadata after two ticks in case teleporting hides the initial update. */
    private void settleSpawnedFields(
            final UUID id, final Viewer viewer, final float viewRange, final Collection<SpawnedField> strips) {
        nextTick.accept(() -> nextTick.accept(() -> {
            if (viewers.get(id) != viewer) {
                return;
            }
            final int ticks = viewer.left(clock.millis());
            for (final SpawnedField spawned : strips) {
                final Viewer.ShownField current = viewer.fieldStrips().get(spawned.key());
                if (current != null && current.id() == spawned.entity()) {
                    final Band.Range target = viewer.skyward() ? current.sky() : current.grounded();
                    packets.settleFieldStrip(
                            id, current.id(), current.y(), viewRange, target, ticks, current.appearance());
                }
            }
        }));
    }

    /** Resends fallback strip metadata after two ticks in case teleporting or respawning hides the initial update. */
    private void settleSpawnedFallbacks(
            final UUID id,
            final Viewer viewer,
            final Look look,
            final float viewRange,
            final Collection<SpawnedFallback> strips) {
        nextTick.accept(() -> nextTick.accept(() -> {
            if (viewers.get(id) != viewer) {
                return;
            }
            final int brightness = WallPackets.fallbackBright(look, viewer.fallbackNight());
            for (final SpawnedFallback spawned : strips) {
                final Viewer.ShownFallback current = viewer.fallbackStrips().get(spawned.key());
                if (current != null && current.id() == spawned.entity()) {
                    packets.settleFallbackStrip(
                            id,
                            current.id(),
                            spawned.key().layer(),
                            current.y(),
                            current.anchorY(),
                            viewRange,
                            current.model(),
                            brightness);
                }
            }
        }));
    }

    /** Moves the pixel look's panels to the player's height, and spawns the new ones. */
    private void showPixel(final UUID id, final Viewer viewer, final Band.Change change, final double base) {
        if (viewer.base() != base) {
            viewer.lift(base);
            viewer.shown().forEach((panel, shown) -> packets.move(id, shown.id(), panel, base));
        }
        final Band.Range unused = new Band.Range(0, 0);
        change.added().forEach((panel, seen) -> {
            final int entity = packets.newId();
            viewer.add(panel, entity, base, seen, unused);
            packets.spawnPixel(id, entity, panel, base, seen);
        });
    }

    private record SpawnedField(Strips.FieldKey key, int entity) {}

    private record SpawnedFallback(Strips.FallbackKey key, int entity) {}

    /** Packet transport for wall strips and panels, implemented by {@link WallPackets}. */
    interface Sink {

        int newId();

        void spawnPixel(UUID viewer, int id, Panel panel, double base, Band.Seen seen);

        void spawnFieldStrip(UUID viewer, int id, Strips.FieldStrip strip, double y, float viewRange, Band.Range range);

        void stretchFieldStrip(UUID viewer, int id, double y, Band.Range range, int ticks);

        void settleFieldStrip(
                UUID viewer,
                int id,
                double y,
                float viewRange,
                Band.Range range,
                int ticks,
                Strips.FieldAppearance appearance);

        void remodelFieldStrip(UUID viewer, int id, Strips.FieldAppearance appearance);

        void spawnFallbackStrip(
                UUID viewer, int id, Strips.FallbackStrip strip, double y, float viewRange, int brightness);

        void settleFallbackStrip(
                UUID viewer,
                int id,
                Strips.Layer layer,
                double y,
                int anchorY,
                float viewRange,
                String model,
                int brightness);

        void updateFallbackBrightness(UUID viewer, int id, int brightness);

        void moveFallbackStrip(UUID viewer, int id, double y, int anchorY, int ticks);

        void remodelFallbackStrip(UUID viewer, int id, String model);

        void move(UUID viewer, int id, Panel panel, double base);

        void remodel(UUID viewer, int id, Band.Seen seen);

        void remove(UUID viewer, int... ids);
    }
}
