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

/** Manages packet-based wall panels, ground heights and skyward stretches for online viewers. */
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
            packets.remove(player.getUniqueId(), viewer.forget(viewer.shown().keySet()));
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
        final int eye = (int) Math.floor(at.getY() + player.getEyeHeight());
        final long now = clock.millis();
        final boolean skyModel = viewer.skyModel(now);
        final Map<Panel, Band.Seen> seen = Band.seen(
                drawn.wall(),
                look,
                at.getX(),
                at.getZ(),
                skyModel,
                panel -> grounds.at(at.getWorld(), drawn.wall(), panel, eye, now));
        viewer.markSkyModelShown(skyModel);
        final Band.Change change = Band.change(viewer.seen(), seen);
        packets.remove(id, viewer.forget(change.removed()));
        if (look.field()) {
            showField(id, viewer, look, seen, change, at);
        } else {
            change.remodelled()
                    .forEach((panel, after) ->
                            packets.remodel(id, viewer.remodel(panel, after, new Band.Range(0, 0)), after));
            showPixel(id, viewer, change, Band.base(at.getY()));
        }
    }

    /** Stretches the field's panels up to the build limit once the player flies, and back once they are down. */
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
        if (skyward != viewer.skyward()) {
            viewer.turn(skyward, now);
            // Switch to the sky model on takeoff; on landing, keep it until contraction reaches grounded height.
            if (skyward) {
                show(walls, player, Objects.requireNonNull(player.getLocation()));
            }
            settle(
                    player.getUniqueId(),
                    viewer,
                    world,
                    List.copyOf(viewer.shown().values()));
        } else if (viewer.skyModelShown() != viewer.skyModel(now)) {
            show(walls, player, Objects.requireNonNull(player.getLocation()));
        }
    }

    /** Updates remodelled and range-shifted panels, spawns new ones and finishes any active stretch. */
    private void showField(
            final UUID id,
            final Viewer viewer,
            final Look look,
            final Map<Panel, Band.Seen> seen,
            final Band.Change change,
            final Location at) {
        final World world = at.getWorld();
        final double y = Band.anchor(world.getMaxHeight());
        final float viewRange = Band.viewRange(world.getMinHeight(), world.getMaxHeight());
        final long now = clock.millis();
        final double stretched = viewer.stretched(now);
        final int left = viewer.left(now);
        final List<Viewer.Shown> spawned = new ArrayList<>();
        seen.forEach((panel, after) -> {
            final Band.Range grounded =
                    Band.groundedRange(look, after.ground(), at.getY(), panel.distance(at.getX(), at.getZ()));
            final Band.Range sky = Band.skyRange(after.ground(), grounded, world.getMinHeight(), world.getMaxHeight());
            final Band.Range current = Band.range(grounded, sky, stretched);
            final Band.Range target = viewer.skyward() ? sky : grounded;
            final int ticks = left > 0 ? left : Band.GROUND_TICKS;
            if (change.added().containsKey(panel)) {
                final int entity = packets.newId();
                viewer.add(panel, entity, y, after, grounded);
                packets.spawnField(id, entity, panel, y, viewRange, current, after);
                spawned.add(Objects.requireNonNull(viewer.shown().get(panel)));
            } else if (change.remodelled().containsKey(panel)) {
                final Viewer.Shown before =
                        Objects.requireNonNull(viewer.shown().get(panel));
                final Band.Range beforeTarget = viewer.skyward()
                        ? Band.skyRange(
                                before.seen().ground(), before.grounded(), world.getMinHeight(), world.getMaxHeight())
                        : before.grounded();
                final int entity = viewer.remodel(panel, after, grounded);
                packets.remodel(id, entity, after);
                if (!beforeTarget.equals(target)) {
                    packets.stretch(id, entity, y, target, ticks);
                }
            } else {
                final int entity = viewer.updateGrounded(panel, grounded);
                if (entity >= 0) {
                    packets.stretch(id, entity, y, target, ticks);
                }
            }
        });
        if (!spawned.isEmpty() && left > 0) {
            settle(id, viewer, world, spawned);
        }
    }

    /** Sends the panels the stretch's target a tick later, as the client stretches only a panel it has ticked. */
    private void settle(final UUID id, final Viewer viewer, final World world, final Collection<Viewer.Shown> panels) {
        nextTick.accept(() -> {
            if (viewers.get(id) == viewer) {
                final double y = Band.anchor(world.getMaxHeight());
                final int ticks = viewer.left(clock.millis());
                for (final Viewer.Shown panel : panels) {
                    final Band.Range target = viewer.skyward()
                            ? Band.skyRange(
                                    panel.seen().ground(), panel.grounded(), world.getMinHeight(), world.getMaxHeight())
                            : panel.grounded();
                    packets.stretch(id, panel.id(), y, target, ticks);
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
