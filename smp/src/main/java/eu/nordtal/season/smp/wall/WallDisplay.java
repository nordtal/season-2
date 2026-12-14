package eu.nordtal.season.smp.wall;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.jspecify.annotations.Nullable;

/** Manages packet-based wall strips, ground heights, lighting and skyward stretches for online viewers. */
final class WallDisplay {

    /** Client interpolation duration in ticks for each discrete step of a rising or sinking fallback curtain. */
    private static final int SKY_RISE_INTERP_TICKS = 2;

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
        if (turned || reveal != viewer.lastSkyReveal() || fade != viewer.lastFallbackRise()) {
            viewer.markSkyReveal(reveal);
            viewer.markFallbackRise(fade);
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
        if (!viewer.skyward() && stretched <= 1e-9) {
            return 0;
        }
        final int total = Strips.skySegments(playerY, minHeight, maxHeight).size();
        final int shown = Math.min(total, viewer.lastSkyReveal());
        if (viewer.skyward()) {
            final int minActive = stretched >= 1.0 - 1e-9 ? 1 : 0;
            return Math.min(total, advance ? shown + 1 : Math.max(minActive, shown));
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
        final boolean underground = Grounds.isUnderground(look, world, at);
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
        final boolean swap = !removed.isEmpty() && appearing.size() > migrated.size();
        final boolean bundle = left > 0
                || (!appearing.isEmpty() && !removed.isEmpty())
                || !migrated.isEmpty()
                || anyFieldMoved(viewer, targetStrips);
        runBatch(id, bundle, () -> {
            final List<StripSettle.SpawnedField> spawned = new ArrayList<>();
            final int ticks = left > 0 ? left : Band.GROUND_TICKS;
            final boolean underground = viewer.underground();
            // Spawn or migrate new strips before deferring old ones so replacements swap cleanly at T+1.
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
                        swap,
                        spawned);
            }
            final int[] removedIds = removed.isEmpty()
                    ? new int[0]
                    : StripSettle.retireShrinkingFieldStubs(
                            viewers, packets, nextTick, id, viewer, removed, targetStrips.values(), spawned, swap);
            if (!spawned.isEmpty()) {
                StripSettle.settleStretch(viewers, packets, clock, nextTick, id, viewer, left > 0, skyward, spawned);
                StripSettle.settleFields(viewers, packets, clock, nextTick, id, viewer, viewRange, spawned);
            }
            StripSettle.finishFieldSync(viewers, packets, clock, nextTick, id, viewer, viewRange, spawned, removedIds);
        });
    }

    private void runBatch(final UUID id, final boolean bundle, final Runnable batch) {
        if (bundle) {
            packets.bundle(id, batch);
        } else {
            batch.run();
        }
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
            final boolean swap,
            final List<StripSettle.SpawnedField> spawned) {
        final Band.Range current = Band.range(strip.grounded(), strip.sky(), stretched);
        final Band.Range target = skyward ? strip.sky() : strip.grounded();
        if (oldKey != null) {
            final Viewer.ShownField before = viewer.rekeyField(oldKey, strip, skyward, bright);
            final int entity = before.id();
            FieldWidthRamp.sync(viewers, packets, clock, nextTick, id, viewer, before, strip, bright, left);
            final boolean widthChanged = Math.abs(before.columnWidth() - strip.columnWidth()) > 1e-4;
            final boolean appearanceChanged = !before.appearance().equals(strip.appearance());
            if (needsFieldStretch(viewer, before, skyward, widthChanged, appearanceChanged, bright, left, target)) {
                packets.stretchFieldStrip(
                        id, entity, y, target, strip.columnWidth(), left > 0 ? left : WallPackets.SPREAD_INTERP_TICKS);
            }
            packets.teleportStrip(id, entity, strip.x(), y, strip.z());
            return;
        }
        final Viewer.ShownField before = viewer.fieldStrips().get(strip.key());
        if (before == null) {
            final int entity = packets.newId();
            viewer.addField(strip, entity, y, skyward, bright);
            viewer.markStretchPending(entity);
            final Band.Range spawnRange;
            if (left > 0) {
                // Seed at the midpoint of the stretch settle delay so newly spawned strips stay near peer height.
                final long midpointMs = StripSettle.STRETCH_SETTLE_TICKS * 25L;
                spawnRange = Band.range(strip.grounded(), strip.sky(), viewer.stretched(clock.millis() + midpointMs));
            } else {
                spawnRange = current;
            }
            final StripMigration.SpawnGlide glide = StripMigration.priorFieldSpawn(strip, prior);
            final boolean hideOnSpawn = swap && StripMigration.fieldCoveredByRemoved(strip, glide, prior);
            spawned.add(spawnFieldWithGlide(
                    id, viewer, entity, strip, y, viewRange, spawnRange, bright, glide, left == 0, hideOnSpawn));
            return;
        }
        final boolean posChanged = Math.abs(before.x() - strip.x()) > 1e-4 || Math.abs(before.z() - strip.z()) > 1e-4;
        final boolean widthChanged = Math.abs(before.columnWidth() - strip.columnWidth()) > 1e-4;
        final boolean appearanceChanged = !before.appearance().equals(strip.appearance());
        final boolean brightChanged = before.brightness() != bright;
        final boolean stateChanged = !before.grounded().equals(strip.grounded())
                || !before.sky().equals(strip.sky())
                || before.targetSky() != skyward;
        final boolean rangeChanged =
                needsFieldStretch(viewer, before, skyward, widthChanged, appearanceChanged, bright, left, target);
        if (posChanged || appearanceChanged || rangeChanged || brightChanged || stateChanged) {
            final int entity = viewer.updateField(strip, skyward, bright);
            if (appearanceChanged || brightChanged) {
                FieldWidthRamp.sync(viewers, packets, clock, nextTick, id, viewer, before, strip, bright, left);
            }
            if (rangeChanged) {
                final int stretchTicks = widthChanged && left == 0 ? WallPackets.SPREAD_INTERP_TICKS : ticks;
                packets.stretchFieldStrip(id, entity, y, target, strip.columnWidth(), stretchTicks);
            }
            if (posChanged) {
                packets.teleportStrip(id, entity, strip.x(), before.y(), strip.z());
            }
        }
    }

    /**
     * Returns whether a field strip needs a stretch packet.
     * During an active flight stretch, any item or brightness update marks {@code Display.updateRenderState} on the
     * client, so it must be paired with a stretch packet to reset {@code interpolationStartClientTick}.
     */
    private static boolean needsFieldStretch(
            final Viewer viewer,
            final Viewer.ShownField before,
            final boolean skyward,
            final boolean widthChanged,
            final boolean appearanceChanged,
            final int bright,
            final int left,
            final Band.Range target) {
        if (viewer.isStretchPending(before.id()) && (left > 0 || before.targetSky() != skyward)) {
            return false;
        }
        final Band.Range beforeTarget = before.targetSky() ? before.sky() : before.grounded();
        final boolean renderStateMetadataChanged = appearanceChanged || before.brightness() != bright;
        return before.targetSky() != skyward
                || widthChanged
                || !beforeTarget.equals(target)
                || (left > 0 && renderStateMetadataChanged);
    }

    private StripSettle.SpawnedField spawnFieldWithGlide(
            final UUID id,
            final Viewer viewer,
            final int entity,
            final Strips.FieldStrip strip,
            final double y,
            final float viewRange,
            final Band.Range current,
            final int bright,
            final StripMigration.@Nullable SpawnGlide glide,
            final boolean allowWidthGlide,
            final boolean hideOnSpawn) {
        if (glide == null) {
            packets.spawnFieldStrip(id, entity, strip, y, viewRange, current, bright, WallPackets.SPREAD_INTERP_TICKS);
            final StripMigration.Pose pose =
                    new StripMigration.Pose(strip.x(), strip.z(), strip.yaw(), strip.width() * strip.columnWidth());
            return new StripSettle.SpawnedField(
                    strip.key(), entity, strip.columnWidth(), false, false, hideOnSpawn, null, pose);
        }
        final double[] start = startPose(glide, strip.x(), strip.z(), strip.yaw(), strip.columnWidth());
        final double startWidth = start[2];
        // Only 1-column field stubs glide width on spawn; multi-column slivers split if T+1 scale snaps ahead of light.
        final boolean widthGlides =
                allowWidthGlide && strip.width() == 1 && Math.abs(startWidth - strip.columnWidth()) > 0.01;
        final double spawnWidth = widthGlides ? startWidth : strip.columnWidth();
        final Strips.FieldAppearance spawnApp =
                widthGlides ? FieldWidthRamp.appearanceAt(strip.appearance(), spawnWidth) : strip.appearance();
        final int spawnBright = widthGlides ? WallPackets.fieldBright(viewer.underground(), spawnWidth) : bright;
        final Strips.FieldStrip atOld = new Strips.FieldStrip(
                strip.key(),
                start[0],
                start[1],
                strip.yaw(),
                strip.width(),
                spawnWidth,
                spawnApp,
                strip.grounded(),
                strip.sky());
        // Teleport fires one tick after spawn, so 3-tick interpolation arrives in lockstep with migrated 4-tick strips.
        packets.spawnFieldStrip(
                id, entity, atOld, y, viewRange, current, spawnBright, WallPackets.SPREAD_INTERP_TICKS - 1);
        FieldWidthRamp.PendingSpawn pendingRamp = null;
        if (widthGlides) {
            if (hideOnSpawn) {
                pendingRamp = new FieldWidthRamp.PendingSpawn(strip.key(), spawnWidth, spawnBright);
            } else {
                FieldWidthRamp.rampSpawned(
                        viewers,
                        packets,
                        clock,
                        nextTick,
                        id,
                        viewer,
                        entity,
                        strip,
                        spawnWidth,
                        spawnBright,
                        spawnApp,
                        bright);
            }
        }
        final StripMigration.Pose pose =
                new StripMigration.Pose(start[0], start[1], strip.yaw(), strip.width() * spawnWidth);
        return new StripSettle.SpawnedField(
                strip.key(), entity, strip.columnWidth(), true, widthGlides, hideOnSpawn, pendingRamp, pose);
    }

    private static double[] startPose(
            final StripMigration.SpawnGlide glide,
            final double targetX,
            final double targetZ,
            final float yaw,
            final double targetColWidth) {
        if (!glide.tip()) {
            return new double[] {
                glide.x() * 0.75 + targetX * 0.25,
                glide.z() * 0.75 + targetZ * 0.25,
                glide.width() * 0.75 + targetColWidth * 0.25
            };
        }
        // Uncovered tip stubs span [sOldOuter - pad, outerAtT1] at T+0 to bridge the prior strip's 1-tick prevPos lag.
        final double[] tangent = Grounds.tangent(yaw);
        final double dx = targetX - glide.x();
        final double dz = targetZ - glide.z();
        final double ds = dx * tangent[0] + dz * tangent[1];
        final double sign = ds >= 0.0 ? 1.0 : -1.0;
        final double dOuter = Math.abs(ds) + 0.5 * targetColWidth;
        final double pad = Math.min(0.04, 0.25 * dOuter);
        final double width = Math.max(0.01, 0.25 * dOuter + pad);
        final double dnx = dx - ds * tangent[0];
        final double dnz = dz - ds * tangent[1];
        final double tangCenter = sign * (0.125 * dOuter - 0.5 * pad);
        return new double[] {
            glide.x() + 0.25 * dnx + tangCenter * tangent[0], glide.z() + 0.25 * dnz + tangCenter * tangent[1], width
        };
    }

    private static boolean anyFieldMoved(final Viewer viewer, final Map<Strips.FieldKey, Strips.FieldStrip> targets) {
        for (final Strips.FieldStrip strip : targets.values()) {
            final Viewer.ShownField before = viewer.fieldStrips().get(strip.key());
            if (before != null
                    && (Math.abs(before.x() - strip.x()) > 1e-4
                            || Math.abs(before.z() - strip.z()) > 1e-4
                            || Math.abs(before.columnWidth() - strip.columnWidth()) > 1e-4)) {
                return true;
            }
        }
        return false;
    }

    private static boolean anyFallbackMoved(
            final Viewer viewer, final Map<Strips.FallbackKey, Strips.FallbackStrip> targets) {
        for (final Strips.FallbackStrip strip : targets.values()) {
            final Viewer.ShownFallback before = viewer.fallbackStrips().get(strip.key());
            if (before != null
                    && (Math.abs(before.x() - strip.x()) > 1e-4
                            || Math.abs(before.z() - strip.z()) > 1e-4
                            || Math.abs(before.columnWidth() - strip.columnWidth()) > 1e-4)) {
                return true;
            }
        }
        return false;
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
        final boolean swap = !removed.isEmpty() && appearing.size() > migrated.size();
        final boolean bundle = (!appearing.isEmpty() && !removed.isEmpty())
                || !migrated.isEmpty()
                || anyFallbackMoved(viewer, targetStrips);
        runBatch(id, bundle, () -> {
            final List<StripSettle.SpawnedFallback> spawned = new ArrayList<>();
            // Spawn or migrate new strips before deferring old ones so replacements swap cleanly at T+1.
            for (final Strips.FallbackStrip strip : targetStrips.values()) {
                syncOneFallback(
                        id, viewer, y, viewRange, brightness, strip, migrated.get(strip.key()), prior, swap, spawned);
            }
            final int[] removedIds = removed.isEmpty()
                    ? new int[0]
                    : StripSettle.retireShrinkingFallbackStubs(
                            viewers, packets, nextTick, id, viewer, removed, targetStrips.values(), spawned, swap);
            if (!spawned.isEmpty()) {
                StripSettle.settleFallbacks(viewers, packets, nextTick, id, viewer, look, viewRange, spawned);
            }
            StripSettle.finishFallbackSync(
                    viewers, packets, nextTick, id, viewer, look, viewRange, spawned, removedIds);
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
            final boolean swap,
            final List<StripSettle.SpawnedFallback> spawned) {
        if (oldKey != null) {
            final Viewer.ShownFallback before = viewer.rekeyFallback(oldKey, strip);
            final int entity = before.id();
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
            packets.teleportStrip(id, entity, strip.x(), y, strip.z());
            return;
        }
        final Viewer.ShownFallback before = viewer.fallbackStrips().get(strip.key());
        if (before == null) {
            final int entity = packets.newId();
            viewer.addFallback(strip, entity, y);
            final StripMigration.SpawnGlide glide = StripMigration.priorFallbackSpawn(strip, prior);
            final boolean hideOnSpawn = swap && StripMigration.fallbackCoveredByRemoved(strip, glide, prior);
            spawned.add(spawnFallbackWithGlide(id, entity, strip, y, viewRange, brightness, glide, hideOnSpawn));
            return;
        }
        final boolean posChanged = Math.abs(before.x() - strip.x()) > 1e-4 || Math.abs(before.z() - strip.z()) > 1e-4;
        final boolean widthChanged = Math.abs(before.columnWidth() - strip.columnWidth()) > 1e-4;
        final boolean modelChanged = !before.model().equals(strip.model());
        final boolean moved = reshaped(before, strip);
        if (posChanged || modelChanged || moved) {
            final int entity = viewer.updateFallback(strip);
            if (modelChanged) {
                packets.remodelFallbackStrip(id, entity, strip.model());
            }
            if (moved) {
                final int moveTicks = fallbackMoveTicks(strip.key().segmentY(), widthChanged);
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
            if (posChanged) {
                packets.teleportStrip(id, entity, strip.x(), before.y(), strip.z());
            }
        }
    }

    private static int fallbackMoveTicks(final int segmentY, final boolean widthChanged) {
        if (segmentY == Strips.RISING_SEGMENT_Y || segmentY == Strips.RISING_LOWER_SEGMENT_Y) {
            return SKY_RISE_INTERP_TICKS;
        }
        return widthChanged ? WallPackets.SPREAD_INTERP_TICKS : Band.GROUND_TICKS;
    }

    /**
     * The ticks a fallback strip takes to change shape, none when its slope changes.
     * The client blends the rotations of a shear, not the shear itself.
     */
    static int shapeTicks(final double slopeBefore, final double slopeAfter, final int ticks) {
        return Math.abs(slopeBefore - slopeAfter) > 0.05 ? 0 : ticks;
    }

    private StripSettle.SpawnedFallback spawnFallbackWithGlide(
            final UUID id,
            final int entity,
            final Strips.FallbackStrip strip,
            final double y,
            final float viewRange,
            final int brightness,
            final StripMigration.@Nullable SpawnGlide glide,
            final boolean hideOnSpawn) {
        if (glide == null) {
            packets.spawnFallbackStrip(id, entity, strip, y, viewRange, brightness, WallPackets.SPREAD_INTERP_TICKS);
            final StripMigration.Pose pose = new StripMigration.Pose(
                    strip.x(), strip.z(), strip.yaw(), strip.key().width() * strip.columnWidth());
            return new StripSettle.SpawnedFallback(
                    strip.key(), entity, strip.columnWidth(), false, false, hideOnSpawn, pose);
        }
        final double[] start = startPose(glide, strip.x(), strip.z(), strip.yaw(), strip.columnWidth());
        final double startWidth = start[2];
        final boolean widthGlides = Math.abs(startWidth - strip.columnWidth()) > 0.01;
        final double spawnWidth = widthGlides ? startWidth : strip.columnWidth();
        final Strips.FallbackStrip atOld = new Strips.FallbackStrip(
                strip.key(),
                start[0],
                start[1],
                strip.yaw(),
                spawnWidth,
                strip.anchorY(),
                strip.slope(),
                strip.model(),
                strip.tier());
        packets.spawnFallbackStrip(id, entity, atOld, y, viewRange, brightness, WallPackets.SPREAD_INTERP_TICKS - 1);
        final StripMigration.Pose pose = new StripMigration.Pose(
                start[0], start[1], strip.yaw(), strip.key().width() * spawnWidth);
        return new StripSettle.SpawnedFallback(
                strip.key(), entity, strip.columnWidth(), true, widthGlides, hideOnSpawn, pose);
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
