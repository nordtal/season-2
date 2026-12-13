package eu.nordtal.season.smp.wall;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.Chunk;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.jspecify.annotations.Nullable;

/** Manages packet-based wall strips, ground heights, lighting and skyward stretches for online viewers. */
final class WallDisplay {

    private final WallSink packets;
    private final Grounds grounds = new Grounds();
    private final Map<UUID, Viewer> viewers = new HashMap<>();
    private final Set<UUID> pendingChunkRedraws = new HashSet<>();
    private final Clock clock;
    private final Consumer<Runnable> nextTick;

    WallDisplay(final Clock clock, final Consumer<Runnable> nextTick) {
        this(clock, nextTick, new WallPackets());
    }

    WallDisplay(final Clock clock, final Consumer<Runnable> nextTick, final WallSink packets) {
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

    void clearGroundShapes(final String world) {
        grounds.clearShapes(world);
    }

    void removeViewer(final UUID id) {
        viewers.remove(id);
        pendingChunkRedraws.remove(id);
    }

    void clear(final Player player) {
        pendingChunkRedraws.remove(player.getUniqueId());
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

    /** Schedules one next-tick refresh for nearby viewers when a chunk beside a field border finishes loading. */
    void chunkLoaded(final Map<String, Walls.Drawn> walls, final Chunk chunk) {
        final World world = chunk.getWorld();
        final Walls.Drawn drawn = walls.get(world.getName());
        if (drawn == null || !drawn.look().field()) {
            return;
        }
        final double cx = (chunk.getX() << 4) + 8.0;
        final double cz = (chunk.getZ() << 4) + 8.0;
        if (drawn.wall().near(cx, cz, 16.0 + Grounds.SPREAD).isEmpty()) {
            return;
        }
        final double reach = Band.reach(Look.FIELD) + Grounds.SPREAD + 16.0;
        for (final Player player : world.getPlayers()) {
            final UUID id = player.getUniqueId();
            if (!player.isOnline() || !viewers.containsKey(id)) {
                continue;
            }
            final Location location = Objects.requireNonNull(player.getLocation());
            final double dx = location.getX() - cx;
            final double dz = location.getZ() - cz;
            if (dx * dx + dz * dz <= reach * reach) {
                pendingChunkRedraws.add(id);
            }
        }
    }

    /** Draws the wall again for every player whose shown panels may stand on the ground at {@code at}. */
    void redrawNear(final Map<String, Walls.Drawn> walls, final Location at) {
        final double reach = Band.reach(Look.FIELD) + Grounds.SPREAD + 16.0;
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

    /** Advances skyward stretch, pending chunk refreshes and day/night fallback brightness for {@code player}. */
    void tick(final Map<String, Walls.Drawn> walls, final Player player) {
        if (pendingChunkRedraws.remove(player.getUniqueId()) && player.isOnline()) {
            show(walls, player, Objects.requireNonNull(player.getLocation()));
        }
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
        final UUID id = player.getUniqueId();
        final Viewer viewer = viewers.get(id);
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
        final double stretched = viewer.stretched(now);
        // Only this once-per-tick path advances the reveal, so a movement redraw in the same tick cannot add a second.
        final int reveal = skyReveal(
                viewer, viewer.anchorFeet(at.getY()), stretched, world.getMinHeight(), world.getMaxHeight(), true);
        final int fade = Strips.fadeState(stretched);
        if (turned || reveal != viewer.lastSkyReveal() || fade != viewer.lastFallbackFade()) {
            viewer.markSkyReveal(reveal);
            viewer.markFallbackFade(fade);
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
        if (!viewer.skyward() && stretched < Strips.GROUND_FADE_END) {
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
        Grounds.fillUnknown(panelGrounds, look == Look.END ? Grounds.END_VOID_GROUND : null);
        Grounds.enforceContinuousSeams(panelGrounds);
        final double y = Band.anchor(world.getMaxHeight());
        final float viewRange = Band.viewRange(world.getMinHeight(), world.getMaxHeight());
        final double stretched = viewer.stretched(now);
        final int left = viewer.left(now);
        final boolean underground = isUnderground(look, world, at);
        viewer.markUnderground(underground);
        final Map<Strips.FieldKey, Strips.FieldStrip> fields =
                Strips.fieldStrips(look, panelGrounds, feetAnchor, underground, world.getMinHeight());
        syncFieldStrips(id, viewer, y, viewRange, stretched, left, fields);

        final int reveal = skyReveal(viewer, feetAnchor, stretched, world.getMinHeight(), world.getMaxHeight(), false);
        final Map<Strips.FallbackKey, Strips.FallbackStrip> fallbacks = Strips.fallbackStrips(
                look,
                panelGrounds,
                at.getX(),
                feetAnchor,
                at.getZ(),
                stretched,
                underground,
                world.getMinHeight(),
                world.getMaxHeight(),
                reveal,
                viewer.fallbackTiers());
        viewer.markSkyReveal(reveal);
        syncLighting(id, look, world.getTime());
        syncFallbackStrips(
                id, viewer, look, y, viewRange, WallPackets.fallbackBright(look, viewer.fallbackNight()), fallbacks);
    }

    private static boolean isUnderground(final Look look, final World world, final Location at) {
        if (look != Look.FIELD) {
            return false;
        }
        final int bx = at.getBlockX();
        final int bz = at.getBlockZ();
        if (!world.isChunkLoaded(bx >> 4, bz >> 4)) {
            return false;
        }
        final int highest = world.getHighestBlockYAt(bx, bz, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        return highest > at.getBlockY() + 4 && at.getBlock().getLightFromSky() <= 2;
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
        final boolean skyward = viewer.skyward();
        final List<Strips.FieldKey> disappearing = viewer.fieldStrips().keySet().stream()
                .filter(key -> !targetStrips.containsKey(key))
                .toList();
        final List<Strips.FieldStrip> appearing = targetStrips.values().stream()
                .filter(strip -> !viewer.fieldStrips().containsKey(strip.key()))
                .toList();
        final Map<Strips.FieldKey, Strips.FieldKey> migrated =
                StripMigration.matchFields(viewer.fieldStrips(), disappearing, appearing);
        final Set<Strips.FieldKey> claimedOld = new HashSet<>(migrated.values());
        final StripMigration.FieldPrior prior =
                StripMigration.FieldPrior.capture(viewer.fieldStrips(), targetStrips.keySet(), claimedOld);
        final List<Strips.FieldKey> removed =
                disappearing.stream().filter(k -> !claimedOld.contains(k)).toList();
        runBatch(id, left > 0 || (!appearing.isEmpty() && !removed.isEmpty()), () -> {
            final List<SpawnedField> spawned = new ArrayList<>();
            final int ticks = left > 0 ? left : Band.GROUND_TICKS;
            final boolean underground = viewer.underground();
            // Spawn or migrate new strips before hiding old ones so replacements swap on the exact same client tick.
            for (final Strips.FieldStrip strip : targetStrips.values()) {
                final int bright = WallPackets.fieldBright(underground, strip.columnWidth());
                syncOneField(
                        id,
                        viewer,
                        y,
                        viewRange,
                        stretched,
                        left,
                        ticks,
                        skyward,
                        bright,
                        strip,
                        migrated.get(strip.key()),
                        prior,
                        spawned);
            }
            final int[] removedIds = viewer.forgetFields(removed);
            if (!spawned.isEmpty()) {
                if (left > 0) {
                    settleStretch(id, viewer, spawned);
                }
                settleSpawnedFields(id, viewer, viewRange, spawned);
            }
            removeStrips(id, viewer, removedIds, !spawned.isEmpty());
        });
    }

    private void runBatch(final UUID id, final boolean bundle, final Runnable batch) {
        if (bundle) {
            packets.bundle(id, batch);
        } else {
            batch.run();
        }
    }

    private void removeStrips(final UUID id, final Viewer viewer, final int[] ids, final boolean defer) {
        if (ids.length == 0) {
            return;
        }
        if (!defer) {
            packets.remove(id, ids);
            return;
        }
        // Hide old strips via empty item metadata so they vanish on the exact client tick replacements appear.
        packets.hideStrips(id, ids);
        viewer.deferRemoval(ids);
        nextTick.accept(() -> {
            if (viewers.get(id) != viewer) {
                return;
            }
            final int[] due = viewer.claimDeferredRemovals(ids);
            if (due.length > 0) {
                packets.remove(id, due);
            }
        });
    }

    private void syncOneField(
            final UUID id,
            final Viewer viewer,
            final double y,
            final float viewRange,
            final double stretched,
            final int left,
            final int ticks,
            final boolean skyward,
            final int bright,
            final Strips.FieldStrip strip,
            final Strips.@Nullable FieldKey oldKey,
            final StripMigration.FieldPrior prior,
            final List<SpawnedField> spawned) {
        final Band.Range current = Band.range(strip.grounded(), strip.sky(), stretched);
        final Band.Range target = skyward ? strip.sky() : strip.grounded();
        if (oldKey != null) {
            final Viewer.ShownField before = viewer.rekeyField(oldKey, strip, skyward, bright);
            final int entity = before.id();
            packets.teleportStrip(id, entity, strip.x(), y, strip.z());
            FieldWidthRamp.sync(viewers, packets, nextTick, id, viewer, before, strip, bright, left);
            final Band.Range beforeTarget = before.targetSky() ? before.sky() : before.grounded();
            if (!beforeTarget.equals(target)
                    || before.targetSky() != skyward
                    || Math.abs(before.columnWidth() - strip.columnWidth()) > 1e-4) {
                packets.stretchFieldStrip(
                        id, entity, y, target, strip.columnWidth(), left > 0 ? left : WallPackets.SPREAD_INTERP_TICKS);
            }
            return;
        }
        final Viewer.ShownField before = viewer.fieldStrips().get(strip.key());
        if (before == null) {
            final int entity = packets.newId();
            viewer.addField(strip, entity, y, skyward, bright);
            final boolean widthGlides =
                    spawnFieldWithGlide(id, viewer, entity, strip, y, viewRange, current, bright, prior);
            spawned.add(new SpawnedField(strip.key(), entity, widthGlides));
            return;
        }
        final Band.Range beforeTarget = before.targetSky() ? before.sky() : before.grounded();
        final boolean posChanged = Math.abs(before.x() - strip.x()) > 1e-4 || Math.abs(before.z() - strip.z()) > 1e-4;
        final boolean widthChanged = Math.abs(before.columnWidth() - strip.columnWidth()) > 1e-4;
        final boolean appearanceChanged = !before.appearance().equals(strip.appearance());
        final boolean rangeChanged = !beforeTarget.equals(target) || before.targetSky() != skyward || widthChanged;
        final boolean brightChanged = before.brightness() != bright;
        if (posChanged || appearanceChanged || rangeChanged || brightChanged) {
            final int entity = viewer.updateField(strip, skyward, bright);
            if (posChanged) {
                packets.teleportStrip(id, entity, strip.x(), before.y(), strip.z());
            }
            if (appearanceChanged || brightChanged) {
                FieldWidthRamp.sync(viewers, packets, nextTick, id, viewer, before, strip, bright, left);
            }
            if (rangeChanged) {
                final int stretchTicks = widthChanged && left == 0 ? WallPackets.SPREAD_INTERP_TICKS : ticks;
                packets.stretchFieldStrip(id, entity, y, target, strip.columnWidth(), stretchTicks);
            }
        }
    }

    private boolean spawnFieldWithGlide(
            final UUID id,
            final Viewer viewer,
            final int entity,
            final Strips.FieldStrip strip,
            final double y,
            final float viewRange,
            final Band.Range current,
            final int bright,
            final StripMigration.FieldPrior prior) {
        final StripMigration.SpawnGlide glide = StripMigration.priorFieldSpawn(strip, prior);
        if (glide == null) {
            packets.spawnFieldStrip(id, entity, strip, y, viewRange, current, bright, WallPackets.SPREAD_INTERP_TICKS);
            return false;
        }
        final double startWidth = glide.width() * 0.75 + strip.columnWidth() * 0.25;
        final boolean widthGlides = Math.abs(startWidth - strip.columnWidth()) > 0.01;
        final double spawnWidth = widthGlides ? startWidth : strip.columnWidth();
        final Strips.FieldAppearance spawnApp =
                widthGlides ? FieldWidthRamp.appearanceAt(strip.appearance(), spawnWidth) : strip.appearance();
        final int spawnBright = widthGlides ? WallPackets.fieldBright(viewer.underground(), spawnWidth) : bright;
        final Strips.FieldStrip atOld = new Strips.FieldStrip(
                strip.key(),
                glide.x() * 0.75 + strip.x() * 0.25,
                glide.z() * 0.75 + strip.z() * 0.25,
                strip.yaw(),
                strip.width(),
                spawnWidth,
                spawnApp,
                strip.grounded(),
                strip.sky());
        // Teleport fires one tick after spawn, so 3-tick interpolation arrives in lockstep with migrated 4-tick strips.
        packets.spawnFieldStrip(
                id, entity, atOld, y, viewRange, current, spawnBright, WallPackets.SPREAD_INTERP_TICKS - 1);
        if (widthGlides) {
            FieldWidthRamp.rampSpawned(
                    viewers, packets, nextTick, id, viewer, entity, strip, spawnWidth, spawnBright, spawnApp, bright);
        }
        // Send the glide teleport one tick after spawn so the client never hides a newly spawned display.
        nextTick.accept(() -> {
            if (viewers.get(id) != viewer) {
                return;
            }
            final Viewer.ShownField live = viewer.fieldStrips().get(strip.key());
            if (live != null && live.id() == entity) {
                packets.teleportStrip(id, entity, live.x(), live.y(), live.z());
                if (widthGlides) {
                    final Band.Range target = viewer.skyward() ? live.sky() : live.grounded();
                    packets.stretchFieldStrip(
                            id, entity, live.y(), target, live.columnWidth(), WallPackets.SPREAD_INTERP_TICKS - 1);
                } else {
                    // Refresh item metadata alongside the T+1 glide teleport so the client never drops a frame.
                    packets.remodelFieldStrip(id, entity, live.appearance());
                }
            }
        });
        return widthGlides;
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
        final List<Strips.FallbackKey> disappearing = viewer.fallbackStrips().keySet().stream()
                .filter(key -> !targetStrips.containsKey(key))
                .toList();
        final List<Strips.FallbackStrip> appearing = targetStrips.values().stream()
                .filter(strip -> !viewer.fallbackStrips().containsKey(strip.key()))
                .toList();
        final Map<Strips.FallbackKey, Strips.FallbackKey> migrated =
                StripMigration.matchFallbacks(viewer.fallbackStrips(), disappearing, appearing);
        final Set<Strips.FallbackKey> claimedOld = new HashSet<>(migrated.values());
        final StripMigration.FallbackPrior prior =
                StripMigration.FallbackPrior.capture(viewer.fallbackStrips(), targetStrips.keySet(), claimedOld);
        final List<Strips.FallbackKey> removed =
                disappearing.stream().filter(k -> !claimedOld.contains(k)).toList();
        runBatch(id, !appearing.isEmpty() && !removed.isEmpty(), () -> {
            final List<SpawnedFallback> spawned = new ArrayList<>();
            // Spawn or migrate new strips before hiding old ones so replacements swap on the exact same client tick.
            for (final Strips.FallbackStrip strip : targetStrips.values()) {
                syncOneFallback(id, viewer, y, viewRange, brightness, strip, migrated.get(strip.key()), prior, spawned);
            }
            final int[] removedIds = viewer.forgetFallbacks(removed);
            if (!spawned.isEmpty()) {
                settleSpawnedFallbacks(id, viewer, look, viewRange, spawned);
            }
            removeStrips(id, viewer, removedIds, !spawned.isEmpty());
        });
    }

    private static boolean reshaped(final Viewer.ShownFallback before, final Strips.FallbackStrip strip) {
        return Math.abs(before.anchorY() - strip.anchorY()) > 1e-4
                || Math.abs(before.columnWidth() - strip.columnWidth()) > 1e-4
                || Math.abs(before.slope() - strip.slope()) > 1e-4;
    }

    private void syncOneFallback(
            final UUID id,
            final Viewer viewer,
            final double y,
            final float viewRange,
            final int brightness,
            final Strips.FallbackStrip strip,
            final Strips.@Nullable FallbackKey oldKey,
            final StripMigration.FallbackPrior prior,
            final List<SpawnedFallback> spawned) {
        if (oldKey != null) {
            final Viewer.ShownFallback before = viewer.rekeyFallback(oldKey, strip);
            final int entity = before.id();
            packets.teleportStrip(id, entity, strip.x(), y, strip.z());
            if (!before.model().equals(strip.model())) {
                packets.remodelFallbackStrip(id, entity, strip.model());
            }
            if (reshaped(before, strip)) {
                packets.moveFallbackStrip(
                        id,
                        entity,
                        strip.key().layer(),
                        before.y(),
                        strip.yaw(),
                        strip.anchorY(),
                        strip.slope(),
                        strip.columnWidth(),
                        shapeTicks(before.slope(), strip.slope(), WallPackets.SPREAD_INTERP_TICKS));
            }
            return;
        }
        final Viewer.ShownFallback before = viewer.fallbackStrips().get(strip.key());
        if (before == null) {
            final int entity = packets.newId();
            viewer.addFallback(strip, entity, y);
            spawnFallbackWithGlide(id, viewer, entity, strip, y, viewRange, brightness, prior);
            spawned.add(new SpawnedFallback(strip.key(), entity));
            return;
        }
        final boolean posChanged = Math.abs(before.x() - strip.x()) > 1e-4 || Math.abs(before.z() - strip.z()) > 1e-4;
        final boolean widthChanged = Math.abs(before.columnWidth() - strip.columnWidth()) > 1e-4;
        final boolean modelChanged = !before.model().equals(strip.model());
        final boolean moved = reshaped(before, strip);
        if (posChanged || modelChanged || moved) {
            final int entity = viewer.updateFallback(strip);
            if (posChanged) {
                packets.teleportStrip(id, entity, strip.x(), before.y(), strip.z());
            }
            if (modelChanged) {
                packets.remodelFallbackStrip(id, entity, strip.model());
            }
            if (moved) {
                final int moveTicks = widthChanged ? WallPackets.SPREAD_INTERP_TICKS : Band.GROUND_TICKS;
                packets.moveFallbackStrip(
                        id,
                        entity,
                        strip.key().layer(),
                        before.y(),
                        strip.yaw(),
                        strip.anchorY(),
                        strip.slope(),
                        strip.columnWidth(),
                        shapeTicks(before.slope(), strip.slope(), moveTicks));
            }
        }
    }

    /**
     * The ticks a fallback strip takes to change shape, none when its slope changes.
     * The client blends the rotations of a shear, not the shear itself.
     */
    static int shapeTicks(final double slopeBefore, final double slopeAfter, final int ticks) {
        return Math.abs(slopeBefore - slopeAfter) > 1e-4 ? 0 : ticks;
    }

    private void spawnFallbackWithGlide(
            final UUID id,
            final Viewer viewer,
            final int entity,
            final Strips.FallbackStrip strip,
            final double y,
            final float viewRange,
            final int brightness,
            final StripMigration.FallbackPrior prior) {
        final StripMigration.SpawnGlide glide = StripMigration.priorFallbackSpawn(strip, prior);
        if (glide == null) {
            packets.spawnFallbackStrip(id, entity, strip, y, viewRange, brightness, WallPackets.SPREAD_INTERP_TICKS);
            return;
        }
        final double startWidth = glide.width() * 0.75 + strip.columnWidth() * 0.25;
        final boolean widthGlides = Math.abs(startWidth - strip.columnWidth()) > 0.01;
        final Strips.FallbackStrip atOld = new Strips.FallbackStrip(
                strip.key(),
                glide.x() * 0.75 + strip.x() * 0.25,
                glide.z() * 0.75 + strip.z() * 0.25,
                strip.yaw(),
                widthGlides ? startWidth : strip.columnWidth(),
                strip.anchorY(),
                strip.slope(),
                strip.model(),
                strip.tier());
        packets.spawnFallbackStrip(id, entity, atOld, y, viewRange, brightness, WallPackets.SPREAD_INTERP_TICKS - 1);
        nextTick.accept(() -> {
            if (viewers.get(id) != viewer) {
                return;
            }
            final Viewer.ShownFallback live = viewer.fallbackStrips().get(strip.key());
            if (live != null && live.id() == entity) {
                packets.teleportStrip(id, entity, live.x(), live.y(), live.z());
                // Refresh item metadata alongside the T+1 glide teleport so the client never drops a frame.
                packets.remodelFallbackStrip(id, entity, live.model());
                if (widthGlides) {
                    packets.moveFallbackStrip(
                            id,
                            entity,
                            strip.key().layer(),
                            live.y(),
                            live.yaw(),
                            live.anchorY(),
                            live.slope(),
                            live.columnWidth(),
                            WallPackets.SPREAD_INTERP_TICKS - 1);
                }
            }
        });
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
                    packets.stretchFieldStrip(id, current.id(), current.y(), target, current.columnWidth(), ticks);
                }
            }
        });
    }

    /** Resends field strip metadata after two ticks, or four ticks when a corner stub width glide is active. */
    private void settleSpawnedFields(
            final UUID id, final Viewer viewer, final float viewRange, final Collection<SpawnedField> strips) {
        final List<SpawnedField> normal = new ArrayList<>();
        final List<SpawnedField> gliding = new ArrayList<>();
        for (final SpawnedField spawned : strips) {
            if (spawned.widthGliding()) {
                gliding.add(spawned);
            } else {
                normal.add(spawned);
            }
        }
        if (!normal.isEmpty()) {
            scheduleFieldSettle(2, id, viewer, viewRange, normal);
        }
        if (!gliding.isEmpty()) {
            scheduleFieldSettle(WallPackets.SPREAD_INTERP_TICKS, id, viewer, viewRange, gliding);
        }
    }

    private void scheduleFieldSettle(
            final int delayTicks,
            final UUID id,
            final Viewer viewer,
            final float viewRange,
            final Collection<SpawnedField> strips) {
        if (delayTicks > 0) {
            nextTick.accept(() -> scheduleFieldSettle(delayTicks - 1, id, viewer, viewRange, strips));
            return;
        }
        if (viewers.get(id) != viewer) {
            return;
        }
        final int ticks = viewer.left(clock.millis());
        for (final SpawnedField spawned : strips) {
            final Viewer.ShownField current = viewer.fieldStrips().get(spawned.key());
            if (current != null && current.id() == spawned.entity()) {
                final Band.Range target = viewer.skyward() ? current.sky() : current.grounded();
                packets.settleFieldStrip(
                        id,
                        current.id(),
                        current.y(),
                        current.yaw(),
                        viewRange,
                        target,
                        current.columnWidth(),
                        ticks,
                        current.appearance(),
                        current.brightness());
            }
        }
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
                            current.yaw(),
                            current.anchorY(),
                            current.slope(),
                            current.columnWidth(),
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

    private record SpawnedField(Strips.FieldKey key, int entity, boolean widthGliding) {}

    private record SpawnedFallback(Strips.FallbackKey key, int entity) {}
}
