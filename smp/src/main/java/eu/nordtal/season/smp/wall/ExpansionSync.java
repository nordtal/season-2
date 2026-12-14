package eu.nordtal.season.smp.wall;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

/** Pre-warms and commits expansion steps and final static settles for one viewer. */
final class ExpansionSync {

    private ExpansionSync() {}

    /** Pre-warms replacement field and fallback strips for an active expansion step two ticks before commit. */
    static void prewarmExpansion(
            final WallDisplay display,
            final WallSink packets,
            final Grounds grounds,
            final UUID id,
            final Viewer viewer,
            final Walls.Drawn fromDrawn,
            final Walls.Drawn toDrawn,
            final ExpansionPlan plan,
            final Player player,
            final Location at,
            final long now,
            final long commitAtMs,
            final long glideEndMs) {
        final World world = at.getWorld();
        final Look look = toDrawn.look();
        final int feetAnchor = viewer.anchorFeet(at.getY());
        final int eye = (int) Math.floor(at.getY() + player.getEyeHeight());
        final List<ExpansionPlan.StepPanel> steps = plan.near(at.getX(), at.getZ(), Band.reach(look));
        final Set<Panel> isolated = new HashSet<>();
        final Map<Panel, Band.Ground> panelGrounds =
                sampleStepGrounds(grounds, world, look, fromDrawn.wall(), toDrawn.wall(), steps, eye, now, isolated);
        final double anchorY = Band.anchor(world.getMaxHeight());
        final float viewRange = Band.viewRange(world.getMinHeight(), world.getMaxHeight());
        final boolean underground = Grounds.isUnderground(look, world, at);
        viewer.markUnderground(underground);
        final double startStretched = viewer.stretched(commitAtMs);
        final double endStretched = viewer.stretched(glideEndMs);

        final Map<Strips.FieldKey, Strips.FieldStrip> fields =
                Strips.fieldStrips(look, panelGrounds, feetAnchor, underground, world.getMinHeight(), isolated);
        final List<ExpansionPlan.TargetField> fieldTargets = new ArrayList<>(fields.size());
        for (final Strips.FieldStrip strip : fields.values()) {
            fieldTargets.add(plan.targetField(strip));
        }
        FieldSync.stage(
                packets,
                id,
                viewer,
                anchorY,
                viewRange,
                startStretched,
                WallPackets.SPREAD_INTERP_TICKS,
                true,
                fieldTargets);
        stageExpansionFallbacks(
                display,
                packets,
                id,
                viewer,
                look,
                world,
                at,
                feetAnchor,
                underground,
                anchorY,
                viewRange,
                startStretched,
                endStretched,
                panelGrounds,
                isolated,
                plan);
    }

    private static Map<Panel, Band.Ground> sampleStepGrounds(
            final Grounds grounds,
            final World world,
            final Look look,
            final Wall fromWall,
            final Wall toWall,
            final List<ExpansionPlan.StepPanel> steps,
            final int eye,
            final long now,
            final Set<Panel> isolated) {
        final Map<Panel, Band.Ground> panelGrounds = new HashMap<>(steps.size());
        final Map<Panel, Band.Ground> normalGrounds = new HashMap<>(steps.size());
        for (final ExpansionPlan.StepPanel step : steps) {
            final Panel endPanel = step.endPanel();
            if (step.isolated()) {
                isolated.add(endPanel);
            }
            if (step.vanishes()) {
                final Panel probe = new Panel(
                        step.startX(),
                        step.startZ(),
                        endPanel.yaw(),
                        endPanel.slot(),
                        endPanel.edgeSeed(),
                        endPanel.slotsAscend(),
                        step.startWidth());
                panelGrounds.put(endPanel, grounds.at(world, fromWall, probe, eye, now));
            } else {
                normalGrounds.put(endPanel, grounds.at(world, toWall, endPanel, eye, now));
            }
        }
        Grounds.fillUnknown(normalGrounds, look == Look.END ? Grounds.END_VOID_GROUND : null);
        Grounds.enforceContinuousSeams(normalGrounds);
        panelGrounds.putAll(normalGrounds);
        return panelGrounds;
    }

    /** Pre-warms the final static settle after expansion ends so end-stubs receive sheared ground slopes atomically. */
    static void prewarmStaticSettle(
            final WallDisplay display,
            final WallSink packets,
            final Grounds grounds,
            final UUID id,
            final Viewer viewer,
            final Walls.Drawn drawn,
            final Player player,
            final Location at,
            final long now,
            final long commitAtMs) {
        final World world = at.getWorld();
        final Look look = drawn.look();
        final int feetAnchor = viewer.anchorFeet(at.getY());
        final int eye = (int) Math.floor(at.getY() + player.getEyeHeight());
        final Map<Panel, Band.Ground> panelGrounds = new HashMap<>();
        for (final Panel panel : drawn.wall().near(at.getX(), at.getZ(), Band.reach(look))) {
            panelGrounds.put(panel, grounds.at(world, drawn.wall(), panel, eye, now));
        }
        Grounds.fillUnknown(panelGrounds, look == Look.END ? Grounds.END_VOID_GROUND : null);
        Grounds.enforceContinuousSeams(panelGrounds);
        final double anchorY = Band.anchor(world.getMaxHeight());
        final float viewRange = Band.viewRange(world.getMinHeight(), world.getMaxHeight());
        final boolean underground = Grounds.isUnderground(look, world, at);
        viewer.markUnderground(underground);
        final double stretched = viewer.stretched(commitAtMs);

        final List<ExpansionPlan.TargetField> fieldTargets =
                Strips.fieldStrips(look, panelGrounds, feetAnchor, underground, world.getMinHeight()).values().stream()
                        .map(ExpansionPlan::stationaryField)
                        .toList();
        FieldSync.stage(packets, id, viewer, anchorY, viewRange, stretched, 0, true, fieldTargets);

        final int reveal =
                WallDisplay.skyReveal(viewer, feetAnchor, stretched, world.getMinHeight(), world.getMaxHeight(), false);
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
        display.syncLighting(id, look, world.getTime());
        FallbackSync.stage(
                packets,
                id,
                viewer,
                anchorY,
                viewRange,
                WallPackets.fallbackBright(look, viewer.fallbackNight()),
                0,
                true,
                Viewer.FallbackPhase.of(stretched),
                Map.of(),
                fbTargets);
    }

    /** Stages the current fallback layer after a flight toggle inside an expansion step's 2-tick warm-up window. */
    static void stageFallbackLayer(
            final WallDisplay display,
            final WallSink packets,
            final Grounds grounds,
            final UUID id,
            final Viewer viewer,
            final Walls.Drawn drawn,
            final Player player,
            final Location at,
            final long now,
            final int interpTicks) {
        final World world = at.getWorld();
        final Look look = drawn.look();
        final int feetAnchor = viewer.anchorFeet(at.getY());
        final int eye = (int) Math.floor(at.getY() + player.getEyeHeight());
        final Map<Panel, Band.Ground> panelGrounds = new HashMap<>();
        for (final Panel panel : drawn.wall().near(at.getX(), at.getZ(), Band.reach(look))) {
            panelGrounds.put(panel, grounds.at(world, drawn.wall(), panel, eye, now));
        }
        Grounds.fillUnknown(panelGrounds, look == Look.END ? Grounds.END_VOID_GROUND : null);
        Grounds.enforceContinuousSeams(panelGrounds);
        final double stretched = viewer.stretched(now + Viewer.WARMUP_TICKS * 50L);
        final int reveal =
                WallDisplay.skyReveal(viewer, feetAnchor, stretched, world.getMinHeight(), world.getMaxHeight(), false);
        final List<ExpansionPlan.TargetFallback> fbTargets = Strips.fallbackStrips(
                        look,
                        panelGrounds,
                        at.getX(),
                        feetAnchor,
                        at.getZ(),
                        stretched,
                        viewer.underground(),
                        world.getMinHeight(),
                        world.getMaxHeight(),
                        reveal,
                        viewer.fallbackTiers())
                .values()
                .stream()
                .map(ExpansionPlan::stationaryFallback)
                .toList();
        display.syncLighting(id, look, world.getTime());
        FallbackSync.stage(
                packets,
                id,
                viewer,
                Band.anchor(world.getMaxHeight()),
                Band.viewRange(world.getMinHeight(), world.getMaxHeight()),
                WallPackets.fallbackBright(look, viewer.fallbackNight()),
                interpTicks,
                false,
                Viewer.FallbackPhase.of(stretched),
                Map.of(),
                fbTargets);
    }

    private static void stageExpansionFallbacks(
            final WallDisplay display,
            final WallSink packets,
            final UUID id,
            final Viewer viewer,
            final Look look,
            final World world,
            final Location at,
            final int feetAnchor,
            final boolean underground,
            final double anchorY,
            final float viewRange,
            final double startStretched,
            final double endStretched,
            final Map<Panel, Band.Ground> panelGrounds,
            final Set<Panel> isolated,
            final ExpansionPlan plan) {
        final int reveal = WallDisplay.skyReveal(
                viewer, feetAnchor, startStretched, world.getMinHeight(), world.getMaxHeight(), false);
        final double fbEndStretched = risingEndStretched(startStretched, endStretched);
        final Map<Strips.FallbackKey, Strips.FallbackStrip> endFallbacks = Strips.fallbackStrips(
                look,
                panelGrounds,
                at.getX(),
                feetAnchor,
                at.getZ(),
                fbEndStretched,
                underground,
                world.getMinHeight(),
                world.getMaxHeight(),
                reveal,
                viewer.fallbackTiers(),
                isolated);
        final Map<Strips.FallbackKey, Double> startAnchorYs = startStretched > 1e-9 && startStretched < 1.0 - 1e-9
                ? risingStartAnchorYs(
                        look,
                        panelGrounds,
                        at,
                        feetAnchor,
                        startStretched,
                        underground,
                        world,
                        reveal,
                        viewer,
                        isolated)
                : Map.of();
        final List<ExpansionPlan.TargetFallback> fbTargets = new ArrayList<>(endFallbacks.size());
        for (final Strips.FallbackStrip strip : endFallbacks.values()) {
            fbTargets.add(plan.targetFallback(strip));
        }
        display.syncLighting(id, look, world.getTime());
        FallbackSync.stage(
                packets,
                id,
                viewer,
                anchorY,
                viewRange,
                WallPackets.fallbackBright(look, viewer.fallbackNight()),
                WallPackets.SPREAD_INTERP_TICKS,
                true,
                Viewer.FallbackPhase.of(startStretched),
                startAnchorYs,
                fbTargets);
    }

    private static Map<Strips.FallbackKey, Double> risingStartAnchorYs(
            final Look look,
            final Map<Panel, Band.Ground> panelGrounds,
            final Location at,
            final int feetAnchor,
            final double startStretched,
            final boolean underground,
            final World world,
            final int reveal,
            final Viewer viewer,
            final Set<Panel> isolated) {
        final Map<Strips.FallbackKey, Strips.FallbackStrip> startStrips = Strips.fallbackStrips(
                look,
                panelGrounds,
                at.getX(),
                feetAnchor,
                at.getZ(),
                startStretched,
                underground,
                world.getMinHeight(),
                world.getMaxHeight(),
                reveal,
                viewer.fallbackTiers(),
                isolated);
        final Map<Strips.FallbackKey, Double> anchorYs = new HashMap<>(startStrips.size());
        startStrips.forEach((k, s) -> anchorYs.put(k, s.anchorY()));
        return anchorYs;
    }

    private static double risingEndStretched(final double startStretched, final double endStretched) {
        if (startStretched <= 1e-9) {
            return 0.0;
        }
        if (startStretched >= 1.0 - 1e-9) {
            return 1.0;
        }
        return Math.clamp(endStretched, 1e-4, 1.0 - 1e-4);
    }
}
