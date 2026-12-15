package eu.nordtal.season.smp.wall;

import java.time.Clock;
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
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;

/** Manages packet-based wall strips, ground heights, lighting and skyward stretches for online viewers. */
final class WallDisplay {

    /** Client interpolation duration in ticks for each discrete step of a rising or sinking fallback curtain. */
    private static final int SKY_RISE_INTERP_TICKS = 2;

    /** Teleport distance threshold beyond which an active expansion view resets immediately instead of deferring. */
    private static final double TELEPORT_RESET_DIST = 40.0;

    private final WallSink packets;
    private final Grounds grounds;
    private final Map<UUID, Viewer> viewers = new HashMap<>();
    private final Set<UUID> pendingChunkRedraws = new HashSet<>();
    private final Clock clock;

    WallDisplay(final Clock clock, final Consumer<Runnable> ignoredNextTick) {
        this(clock, ignoredNextTick, new WallPackets(), new Grounds());
    }

    WallDisplay(final Clock clock, final Consumer<Runnable> ignoredNextTick, final WallSink packets) {
        this(clock, ignoredNextTick, packets, new Grounds());
    }

    WallDisplay(
            final Clock clock,
            final Consumer<Runnable> ignoredNextTick,
            final WallSink packets,
            final Grounds grounds) {
        this.clock = clock;
        this.packets = packets;
        this.grounds = grounds;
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

    /** Releases transport resources such as packet listeners when the border wall stops. */
    void close() {
        packets.close();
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
    void redrawNear(final Map<String, Walls.Drawn> walls, final Location at, final boolean expansionActive) {
        final double reach = Band.reach(Look.FIELD) + Grounds.SPREAD + 16.0;
        for (final Player player : at.getWorld().getPlayers()) {
            final Location location = Objects.requireNonNull(player.getLocation());
            final double dx = location.getX() - at.getX();
            final double dz = location.getZ() - at.getZ();
            if (player.isOnline() && viewers.containsKey(player.getUniqueId()) && dx * dx + dz * dz <= reach * reach) {
                show(walls, player, location, expansionActive);
            }
        }
    }

    /** Immediately snaps a viewer to full flight height when they arrive at a destination already flying. */
    void snapIfFlying(final Map<String, Walls.Drawn> walls, final Player player, final Location at) {
        if (!player.isFlying()) {
            return;
        }
        final World world = at.getWorld();
        final Walls.Drawn drawn = walls.get(world.getName());
        if (drawn == null || !drawn.look().field()) {
            return;
        }
        final UUID id = player.getUniqueId();
        final Viewer before = viewers.get(id);
        if (before != null && !before.world().equals(world.getName())) {
            viewers.remove(id);
        }
        final Viewer viewer = viewers.computeIfAbsent(id, ignored -> new Viewer(world.getName()));
        final int total = Strips.skySegments(viewer.anchorFeet(at.getY()), world.getMinHeight(), world.getMaxHeight())
                .size();
        viewer.snapSkyward(clock.millis(), total);
    }

    /** Sends the player what changed in their part of the wall at {@code at}. */
    void show(final Map<String, Walls.Drawn> walls, final Player player, final Location at) {
        show(walls, player, at, false);
    }

    void show(
            final Map<String, Walls.Drawn> walls,
            final Player player,
            final Location at,
            final boolean expansionActive) {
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
            if (expansionActive && !viewer.liveFields().isEmpty()) {
                final double moved = Double.isNaN(viewer.lastShowX())
                        ? 0.0
                        : Math.hypot(at.getX() - viewer.lastShowX(), at.getZ() - viewer.lastShowZ());
                if (moved < TELEPORT_RESET_DIST) {
                    viewer.markPendingRedraw();
                    return;
                }
                FieldSync.cancelStaged(packets, id, viewer);
                FallbackSync.cancelStaged(packets, id, viewer);
            }
            viewer.markShowPosition(at.getX(), at.getZ());
            showStaticStrips(id, viewer, drawn, player, at);
            return;
        }
        packets.remove(id, viewer.forgetAllStrips());
        final Map<Panel, Band.Seen> seen =
                Band.seen(drawn.wall(), look, at.getX(), at.getZ(), false, panel -> Band.Ground.UNKNOWN);
        final Band.Change change = Band.change(viewer.seen(), seen);
        packets.remove(id, viewer.forget(change.removed()));
        change.remodelled()
                .forEach((panel, after) ->
                        packets.remodel(id, viewer.remodel(panel, after, new Band.Range(0, 0)), after));
        showPixel(id, viewer, change, Band.base(at.getY()));
    }

    /** Pre-warms replacement strips for one expansion step or final static settle two ticks ahead of commit. */
    void prewarmStep(
            final String overworld,
            final Walls.Drawn fromDrawn,
            final Walls.Drawn toDrawn,
            final Collection<? extends Player> online,
            final long commitAtMs,
            final long glideEndMs,
            final boolean staticSettle) {
        if (!toDrawn.look().field()) {
            return;
        }
        final long now = clock.millis();
        final ExpansionPlan plan = staticSettle ? null : ExpansionPlan.between(fromDrawn.wall(), toDrawn.wall());
        for (final Player player : online) {
            final Location at = Objects.requireNonNull(player.getLocation());
            if (!at.getWorld().getName().equals(overworld)) {
                continue;
            }
            final UUID id = player.getUniqueId();
            final Viewer viewer = viewers.computeIfAbsent(id, ignored -> new Viewer(overworld));
            if (viewer.liveFields().isEmpty()) {
                showStaticStrips(id, viewer, fromDrawn, player, at);
            }
            viewer.markShowPosition(at.getX(), at.getZ());
            if (staticSettle) {
                ExpansionSync.prewarmStaticSettle(
                        this, packets, grounds, id, viewer, toDrawn, player, at, now, commitAtMs);
            } else {
                ExpansionSync.prewarmExpansion(
                        this,
                        packets,
                        grounds,
                        id,
                        viewer,
                        fromDrawn,
                        toDrawn,
                        Objects.requireNonNull(plan),
                        player,
                        at,
                        now,
                        commitAtMs,
                        glideEndMs);
            }
            if (hasStagedEntities(viewer)) {
                viewer.attachStagePing(packets.ping(id));
            }
        }
    }

    private static boolean hasStagedEntities(final Viewer viewer) {
        final Viewer.StagedFields sf = viewer.stagedFields();
        final Viewer.StagedFallbacks sfb = viewer.stagedFallbacks();
        return (sf != null && !sf.staged().isEmpty())
                || (sfb != null && !sfb.staged().isEmpty());
    }

    /** Returns whether every viewer in {@code overworld} has warmed up staged entities on the client. */
    boolean readyToCommit(
            final String overworld, final Collection<? extends Player> online, final boolean staticSettle) {
        for (final Player player : online) {
            final Location at = Objects.requireNonNull(player.getLocation());
            if (!at.getWorld().getName().equals(overworld)) {
                continue;
            }
            final UUID id = player.getUniqueId();
            final Viewer viewer = viewers.get(id);
            if (viewer == null) {
                continue;
            }
            final Viewer.StagedFields fields = viewer.stagedFields();
            if (fields != null && fields.expansionStep() && !fields.ready(packets, id, viewer.tick())) {
                return false;
            }
            final Viewer.StagedFallbacks fallbacks = viewer.stagedFallbacks();
            if (fallbacks != null && fallbacks.expansionStep() && !fallbacks.ready(packets, id, viewer.tick())) {
                return false;
            }
            if (!viewer.commitSettled(packets, id)) {
                return false;
            }
        }
        return true;
    }

    /** Commits the pre-warmed expansion step or static settle in one atomic bundle per viewer layer. */
    void commitStep(
            final Map<String, Walls.Drawn> walls,
            final String overworld,
            final Collection<? extends Player> online,
            final long now,
            final long glideEndMs,
            final boolean staticSettle) {
        final Walls.Drawn drawn = walls.get(overworld);
        if (drawn == null) {
            return;
        }
        for (final Player player : online) {
            final Location at = Objects.requireNonNull(player.getLocation());
            if (!at.getWorld().getName().equals(overworld)) {
                continue;
            }
            final UUID id = player.getUniqueId();
            final Viewer viewer = viewers.get(id);
            if (viewer == null || !drawn.look().field()) {
                show(walls, player, at, false);
                continue;
            }
            if (viewer.stagedFields() == null && viewer.stagedFallbacks() == null) {
                showStaticStrips(id, viewer, drawn, player, at);
                continue;
            }
            final int glideTicks = staticSettle ? 0 : WallPackets.SPREAD_INTERP_TICKS;
            final double endStretched = staticSettle ? viewer.stretched(now) : viewer.stretched(glideEndMs);
            final boolean stretchActive = viewer.left(now) > 0;
            syncLighting(id, drawn.look(), at.getWorld().getTime());
            final int fbBright = WallPackets.fallbackBright(drawn.look(), viewer.fallbackNight());
            final Viewer.FallbackPhase currentPhase = Viewer.FallbackPhase.of(viewer.stretched(now));
            final Viewer.StagedFallbacks stagedFb = viewer.stagedFallbacks();
            final boolean phaseMismatch = !staticSettle
                    && stagedFb != null
                    && stagedFb.plannedPhase() != null
                    && stagedFb.plannedPhase() != currentPhase;
            // Field and fallback render mutually exclusively; separate bundles keep peak packet counts halved.
            FieldSync.commit(packets, id, viewer, endStretched, glideTicks, stretchActive);
            FallbackSync.commit(packets, id, viewer, fbBright, glideTicks);
            viewer.markCommitPing(staticSettle ? 0 : packets.ping(id), !staticSettle);
            viewer.markGlideUntil(staticSettle ? 0L : glideEndMs);
            if (staticSettle) {
                if (viewer.consumePendingRedraw()) {
                    pendingChunkRedraws.add(id);
                }
            } else {
                viewer.markFallbackRise(Strips.fadeState(viewer.stretched(now)));
            }
            if (phaseMismatch) {
                ExpansionSync.stageFallbackLayer(
                        this, packets, grounds, id, viewer, drawn, player, at, now, SKY_RISE_INTERP_TICKS);
            }
        }
    }

    /** Advances tick timers, commits non-expansion swaps, destroys retired strips, stretches and syncs light. */
    void tick(final Map<String, Walls.Drawn> walls, final Player player) {
        tick(walls, player, false);
    }

    void tick(final Map<String, Walls.Drawn> walls, final Player player, final boolean expansionActive) {
        final UUID id = player.getUniqueId();
        final Viewer viewer = viewers.get(id);
        final long now = clock.millis();
        if (viewer != null) {
            viewer.advanceTick();
            final int[] due = viewer.drainDueRetirements();
            if (due.length > 0) {
                packets.remove(id, due);
            }
            commitReadyNonExpansionSwaps(walls, player, viewer, now);
        }
        if (pendingChunkRedraws.remove(id) && player.isOnline()) {
            show(walls, player, Objects.requireNonNull(player.getLocation()), expansionActive);
        }
        stretch(walls, player, expansionActive);
        final Walls.Drawn drawn = walls.get(player.getWorld().getName());
        if (drawn != null && drawn.look() == Look.FIELD) {
            syncLighting(id, drawn.look(), player.getWorld().getTime());
        }
    }

    /** Advances one viewer tick directly for unit tests without needing a Bukkit {@link Player}. */
    void tickViewerForTest(final UUID id, final Viewer viewer, final Look look, final long now) {
        viewer.advanceTick();
        final int[] due = viewer.drainDueRetirements();
        if (due.length > 0) {
            packets.remove(id, due);
        }
        final Viewer.StagedFields sf = viewer.stagedFields();
        if (sf != null && !sf.expansionStep() && sf.ready(packets, id, viewer.tick())) {
            final int left = viewer.left(now);
            final double targetStretched = left > 0 ? (viewer.skyward() ? 1.0 : 0.0) : viewer.stretched(now);
            FieldSync.commit(packets, id, viewer, targetStretched, left > 0 ? left : sf.glideTicks(), left > 0);
        }
        final Viewer.StagedFallbacks sfb = viewer.stagedFallbacks();
        if (sfb != null && !sfb.expansionStep() && sfb.ready(packets, id, viewer.tick())) {
            final int bright = WallPackets.fallbackBright(look, viewer.fallbackNight());
            FallbackSync.commit(packets, id, viewer, bright, sfb.glideTicks());
        }
    }

    private void commitReadyNonExpansionSwaps(
            final Map<String, Walls.Drawn> walls, final Player player, final Viewer viewer, final long now) {
        final UUID id = player.getUniqueId();
        final Walls.Drawn drawn = walls.get(player.getWorld().getName());
        if (drawn == null || !drawn.look().field()) {
            return;
        }
        final int remGlide = viewer.remainingGlideTicks(now);
        final Viewer.StagedFields sf = viewer.stagedFields();
        final boolean commitFields = sf != null && !sf.expansionStep() && sf.ready(packets, id, viewer.tick());
        final Viewer.StagedFallbacks sfb = viewer.stagedFallbacks();
        // Hold stationary fallback phase corrections until the active horizontal glide finishes.
        final boolean commitFallbacks =
                sfb != null && !sfb.expansionStep() && remGlide == 0 && sfb.ready(packets, id, viewer.tick());
        if (!commitFields && !commitFallbacks) {
            return;
        }
        final int fieldGlideTicks = sf == null ? 0 : sf.glideTicks();
        final int fbGlideTicks = sfb == null ? 0 : sfb.glideTicks();
        syncLighting(id, drawn.look(), player.getWorld().getTime());
        final int fbBright = WallPackets.fallbackBright(drawn.look(), viewer.fallbackNight());
        final int left = viewer.left(now);
        packets.bundle(id, () -> {
            if (commitFields) {
                final double endStretched = remGlide > 0
                        ? viewer.stretched(viewer.glideEndMs())
                        : (left > 0 ? (viewer.skyward() ? 1.0 : 0.0) : viewer.stretched(now));
                final int ticks = remGlide > 0 ? remGlide : (left > 0 ? left : fieldGlideTicks);
                FieldSync.commit(packets, id, viewer, endStretched, ticks, left > 0);
            }
            if (commitFallbacks) {
                FallbackSync.commit(packets, id, viewer, fbBright, remGlide > 0 ? remGlide : fbGlideTicks);
            }
        });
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
        for (final Viewer.LiveFallback live : viewer.liveFallbacks().values()) {
            packets.updateFallbackBrightness(id, live.id(), brightness);
        }
    }

    /** Stretches the field's strips up to the build limit once the player flies, and back once they are down. */
    void stretch(final Map<String, Walls.Drawn> walls, final Player player) {
        stretch(walls, player, false);
    }

    void stretch(final Map<String, Walls.Drawn> walls, final Player player, final boolean expansionActive) {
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
        final int reveal = skyReveal(
                viewer, viewer.anchorFeet(at.getY()), stretched, world.getMinHeight(), world.getMaxHeight(), true);
        final int fade = Strips.fadeState(stretched);
        if (expansionActive && !viewer.liveFields().isEmpty()) {
            viewer.markSkyReveal(reveal);
            if (turned) {
                final int remGlide = viewer.remainingGlideTicks(now);
                final int stretchTicks = remGlide > 0 ? remGlide : Math.max(1, viewer.left(now));
                final double targetStretched =
                        remGlide > 0 ? viewer.stretched(viewer.glideEndMs()) : (skyward ? 1.0 : 0.0);
                FieldSync.stretchLive(packets, id, viewer, targetStretched, stretchTicks);
                viewer.markFallbackRise(fade);
                if (viewer.stagedFallbacks() == null
                        || !viewer.stagedFallbacks().expansionStep()) {
                    ExpansionSync.stageFallbackLayer(
                            this, packets, grounds, id, viewer, drawn, player, at, now, SKY_RISE_INTERP_TICKS);
                }
            }
            return;
        }
        if (turned || reveal != viewer.lastSkyReveal() || fade != viewer.lastFallbackRise()) {
            viewer.markSkyReveal(reveal);
            viewer.markFallbackRise(fade);
            showStaticStrips(id, viewer, drawn, player, at);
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

    private void showStaticStrips(
            final UUID id, final Viewer viewer, final Walls.Drawn drawn, final Player player, final Location at) {
        final World world = at.getWorld();
        final Look look = drawn.look();
        final int feetAnchor = viewer.anchorFeet(at.getY());
        final long now = clock.millis();
        final Map<Panel, Band.Ground> panelGrounds = sampleStaticGrounds(drawn, player, at, now);
        final double anchorY = Band.anchor(world.getMaxHeight());
        final float viewRange = Band.viewRange(world.getMinHeight(), world.getMaxHeight());
        final double stretched = viewer.stretched(now);
        final int left = viewer.left(now);
        final boolean underground = Grounds.isUnderground(look, world, at);
        viewer.markUnderground(underground);

        final List<ExpansionPlan.TargetField> fieldTargets =
                Strips.fieldStrips(look, panelGrounds, feetAnchor, underground, world.getMinHeight()).values().stream()
                        .map(ExpansionPlan::stationaryField)
                        .toList();
        final double targetStretched = left > 0 ? (viewer.skyward() ? 1.0 : 0.0) : stretched;
        FieldSync.syncImmediateOrStage(
                packets,
                id,
                viewer,
                anchorY,
                viewRange,
                stretched,
                targetStretched,
                left > 0 ? left : Band.GROUND_TICKS,
                fieldTargets);

        final int reveal = skyReveal(viewer, feetAnchor, stretched, world.getMinHeight(), world.getMaxHeight(), false);
        final List<ExpansionPlan.TargetFallback> fbTargets = Strips.fallbackStrips(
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
                        viewer.fallbackTiers())
                .values()
                .stream()
                .map(ExpansionPlan::stationaryFallback)
                .toList();
        viewer.markSkyReveal(reveal);
        syncLighting(id, look, world.getTime());
        final int fbTicks = stretched > 1e-9 && stretched < 1.0 - 1e-9 ? SKY_RISE_INTERP_TICKS : Band.GROUND_TICKS;
        FallbackSync.syncImmediateOrStage(
                packets,
                id,
                viewer,
                anchorY,
                viewRange,
                WallPackets.fallbackBright(look, viewer.fallbackNight()),
                fbTicks,
                Viewer.FallbackPhase.of(stretched),
                fbTargets);
    }

    private Map<Panel, Band.Ground> sampleStaticGrounds(
            final Walls.Drawn drawn, final Player player, final Location at, final long now) {
        final World world = at.getWorld();
        final Look look = drawn.look();
        final int eye = (int) Math.floor(at.getY() + player.getEyeHeight());
        final Map<Panel, Band.Ground> panelGrounds = new HashMap<>();
        for (final Panel panel : drawn.wall().near(at.getX(), at.getZ(), Band.reach(look))) {
            panelGrounds.put(panel, grounds.at(world, drawn.wall(), panel, eye, now));
        }
        Grounds.fillUnknown(panelGrounds, look == Look.END ? Grounds.END_VOID_GROUND : null);
        Grounds.enforceContinuousSeams(panelGrounds);
        return panelGrounds;
    }

    /** Direct entry point for unit tests testing field strip sync without a Bukkit world. */
    void syncFieldStrips(
            final UUID id,
            final Viewer viewer,
            final double y,
            final float viewRange,
            final double stretched,
            final int left,
            final Map<Strips.FieldKey, Strips.FieldStrip> targetStrips) {
        viewers.putIfAbsent(id, viewer);
        final List<ExpansionPlan.TargetField> targets = targetStrips.values().stream()
                .map(ExpansionPlan::stationaryField)
                .toList();
        final double targetStretched = left > 0 ? (viewer.skyward() ? 1.0 : 0.0) : stretched;
        FieldSync.syncImmediateOrStage(
                packets,
                id,
                viewer,
                y,
                viewRange,
                stretched,
                targetStretched,
                left > 0 ? left : Band.GROUND_TICKS,
                targets);
    }

    /** Direct entry point for unit tests testing fallback strip sync without a Bukkit world. */
    void syncFallbackStrips(
            final UUID id,
            final Viewer viewer,
            final Look look,
            final double y,
            final float viewRange,
            final int brightness,
            final Map<Strips.FallbackKey, Strips.FallbackStrip> targetStrips) {
        viewers.putIfAbsent(id, viewer);
        final List<ExpansionPlan.TargetFallback> targets = targetStrips.values().stream()
                .map(ExpansionPlan::stationaryFallback)
                .toList();
        FallbackSync.syncImmediateOrStage(
                packets, id, viewer, y, viewRange, brightness, Band.GROUND_TICKS, Viewer.FallbackPhase.GROUND, targets);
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
