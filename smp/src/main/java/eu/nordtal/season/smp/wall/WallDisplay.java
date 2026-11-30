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

/** Manages packet-based wall strips, ground heights and skyward stretches for online viewers. */
final class WallDisplay {

    private final WallPackets packets = new WallPackets();
    private final Grounds grounds = new Grounds();
    private final Map<UUID, Viewer> viewers = new HashMap<>();
    private final Clock clock;
    private final Consumer<Runnable> nextTick;

    WallDisplay(final Clock clock, final Consumer<Runnable> nextTick) {
        this.clock = clock;
        this.nextTick = nextTick;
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
                player.isFlying() || player.isGliding(),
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
        if (skyward != viewer.skyward()) {
            viewer.turn(skyward, now);
            show(walls, player, at);
            settle(
                    player.getUniqueId(),
                    viewer,
                    world,
                    List.copyOf(viewer.fieldStrips().values()));
            return;
        }
        final int reveal =
                Strips.skyRevealCount(at.getY(), viewer.stretched(now), world.getMinHeight(), world.getMaxHeight());
        if (reveal != viewer.lastSkyReveal()) {
            show(walls, player, at);
        }
    }

    private void showStrips(
            final UUID id, final Viewer viewer, final Walls.Drawn drawn, final Player player, final Location at) {
        final World world = at.getWorld();
        final Look look = drawn.look();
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
                look, panelGrounds, at.getX(), at.getY(), at.getZ(), world.getMinHeight(), world.getMaxHeight());
        syncFieldStrips(id, viewer, world, y, viewRange, stretched, left, fields);

        final Map<Strips.FallbackKey, Strips.FallbackStrip> fallbacks = Strips.fallbackStrips(
                look,
                panelGrounds,
                at.getX(),
                at.getY(),
                at.getZ(),
                viewer.skyward(),
                stretched,
                world.getMinHeight(),
                world.getMaxHeight());
        viewer.markSkyReveal(Strips.skyRevealCount(at.getY(), stretched, world.getMinHeight(), world.getMaxHeight()));
        syncFallbackStrips(id, viewer, y, viewRange, fallbacks);
    }

    private void syncFieldStrips(
            final UUID id,
            final Viewer viewer,
            final World world,
            final double y,
            final float viewRange,
            final double stretched,
            final int left,
            final Map<Strips.FieldKey, Strips.FieldStrip> targetStrips) {
        final List<Strips.FieldKey> removed = new ArrayList<>();
        for (final Strips.FieldKey key : viewer.fieldStrips().keySet()) {
            if (!targetStrips.containsKey(key)) {
                removed.add(key);
            }
        }
        packets.remove(id, viewer.forgetFields(removed));

        final List<Viewer.ShownField> spawned = new ArrayList<>();
        final int ticks = left > 0 ? left : Band.GROUND_TICKS;
        for (final Strips.FieldStrip strip : targetStrips.values()) {
            final Band.Range current = Band.range(strip.grounded(), strip.sky(), stretched);
            final Band.Range target = viewer.skyward() ? strip.sky() : strip.grounded();
            final Viewer.ShownField before = viewer.fieldStrips().get(strip.key());
            if (before == null) {
                final int entity = packets.newId();
                viewer.addField(strip, entity, y);
                packets.spawnFieldStrip(id, entity, strip, y, viewRange, current);
                spawned.add(Objects.requireNonNull(viewer.fieldStrips().get(strip.key())));
            } else {
                final Band.Range beforeTarget = viewer.skyward() ? before.sky() : before.grounded();
                final boolean appearanceChanged = !before.appearance().equals(strip.appearance());
                final boolean rangeChanged = !beforeTarget.equals(target);
                if (appearanceChanged || rangeChanged) {
                    final int entity = viewer.updateField(strip);
                    if (appearanceChanged) {
                        packets.remodelFieldStrip(id, entity, strip.appearance());
                    }
                    if (rangeChanged) {
                        packets.stretchFieldStrip(id, entity, y, target, ticks);
                    }
                }
            }
        }
        if (!spawned.isEmpty() && left > 0) {
            settle(id, viewer, world, spawned);
        }
    }

    private void syncFallbackStrips(
            final UUID id,
            final Viewer viewer,
            final double y,
            final float viewRange,
            final Map<Strips.FallbackKey, Strips.FallbackStrip> targetStrips) {
        final List<Strips.FallbackKey> removed = new ArrayList<>();
        for (final Strips.FallbackKey key : viewer.fallbackStrips().keySet()) {
            if (!targetStrips.containsKey(key)) {
                removed.add(key);
            }
        }
        packets.remove(id, viewer.forgetFallbacks(removed));

        for (final Strips.FallbackStrip strip : targetStrips.values()) {
            final Viewer.ShownFallback before = viewer.fallbackStrips().get(strip.key());
            if (before == null) {
                final int entity = packets.newId();
                viewer.addFallback(strip, entity, y);
                packets.spawnFallbackStrip(id, entity, strip, y, viewRange);
            } else {
                final boolean modelChanged = !before.model().equals(strip.model());
                final boolean moved = before.anchorY() != strip.anchorY();
                if (modelChanged || moved) {
                    final int entity = viewer.updateFallback(strip);
                    if (modelChanged) {
                        packets.remodelFallbackStrip(id, entity, strip.model());
                    }
                    if (moved) {
                        packets.moveFallbackStrip(id, entity, y, strip.anchorY(), Band.GROUND_TICKS);
                    }
                }
            }
        }
    }

    /** Sends field strips their stretch target a tick later, as the client stretches only an entity it has ticked. */
    private void settle(
            final UUID id, final Viewer viewer, final World world, final Collection<Viewer.ShownField> strips) {
        nextTick.accept(() -> {
            if (viewers.get(id) == viewer) {
                final double y = Band.anchor(world.getMaxHeight());
                final int ticks = viewer.left(clock.millis());
                for (final Viewer.ShownField strip : strips) {
                    final Band.Range target = viewer.skyward() ? strip.sky() : strip.grounded();
                    packets.stretchFieldStrip(id, strip.id(), y, target, ticks);
                }
            }
        });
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
}
