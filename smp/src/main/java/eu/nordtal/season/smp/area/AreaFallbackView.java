package eu.nordtal.season.smp.area;

import eu.nordtal.season.database.inbox.AreaShape;
import eu.nordtal.season.smp.feedback.WorldEffects;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * Fallback BlockDisplay handles and dust particle edges for admins editing without {@code bridge-mod}.
 */
final class AreaFallbackView {

    private AreaFallbackView() {}

    record Handle(BlockDisplay display, Interaction hitbox) {
        boolean valid() {
            return display.isValid() && hitbox.isValid();
        }

        void remove() {
            display.remove();
            hitbox.remove();
        }
    }

    static Color glow(final boolean corner, final boolean top, final boolean carried) {
        if (carried) {
            return Color.WHITE;
        }
        return corner ? Color.AQUA : top ? Color.LIME : Color.ORANGE;
    }

    static Handle spawn(
            final Plugin plugin,
            final Player admin,
            final Location at,
            final boolean corner,
            final boolean top,
            final boolean carried) {
        final World world = at.getWorld();
        final BlockDisplay display = world.spawn(at, BlockDisplay.class, block -> {
            block.setBlock((corner ? Material.SEA_LANTERN : Material.OCHRE_FROGLIGHT).createBlockData());
            block.setPersistent(false);
            block.setVisibleByDefault(false);
            block.setGlowing(true);
            block.setGlowColorOverride(glow(corner, top, carried));
            block.setBrightness(new Display.Brightness(15, 15));
            // A BlockDisplay is drawn from its corner, so the translation centres the half block on the handle.
            block.setTransformation(new Transformation(
                    new Vector3f(-0.25f, -0.25f, -0.25f),
                    new AxisAngle4f(),
                    new Vector3f(0.5f, 0.5f, 0.5f),
                    new AxisAngle4f()));
        });
        final Interaction hitbox = world.spawn(at.clone().subtract(0, 0.4, 0), Interaction.class, box -> {
            box.setInteractionWidth(0.8f);
            box.setInteractionHeight(0.8f);
            box.setResponsive(true);
            box.setPersistent(false);
            box.setVisibleByDefault(false);
        });
        admin.showEntity(plugin, display);
        admin.showEntity(plugin, hitbox);
        return new Handle(display, hitbox);
    }

    /** The block above the ground at a corner, or the admin's height where the ground is not loaded. */
    static double ground(final World world, final int x, final int z, final Location admin) {
        return world.isChunkLoaded(x >> 4, z >> 4) ? world.getHighestBlockYAt(x, z) + 1 : admin.getY();
    }

    /** Draws each edge near the admin as dust, red while its shape could not be saved. */
    static void drawEdges(
            final WorldEffects effects, final Player admin, final AreaDraft draft, final boolean inOverworld) {
        if (!admin.getWorld().getName().equals(draft.world())) {
            return;
        }
        final Location at = Objects.requireNonNull(admin.getLocation());
        for (int shape = 0; shape < draft.size(); shape++) {
            final AreaShape area = draft.shape(shape);
            final boolean valid = Polygons.problem(area, draft.heights(), inOverworld) == null;
            final List<double[]> rings = new ArrayList<>();
            if (draft.heights()) {
                rings.add(new double[] {area.bottom()});
                rings.add(new double[] {AreaEditor.topEdge(area)});
            } else {
                rings.add(new double[] {Double.NaN});
            }
            final List<AreaShape.Corner> corners = area.corners();
            for (int i = 0; i < corners.size(); i++) {
                final AreaShape.Corner from = corners.get(i);
                final AreaShape.Corner to = corners.get((i + 1) % corners.size());
                for (final double[] ring : rings) {
                    final double fromY =
                            Double.isNaN(ring[0]) ? ground(admin.getWorld(), from.x(), from.z(), at) : ring[0];
                    final double toY = Double.isNaN(ring[0]) ? ground(admin.getWorld(), to.x(), to.z(), at) : ring[0];
                    AreaEdgePainter.trace(
                            effects,
                            admin,
                            valid,
                            at,
                            AreaEditor.SIGHT,
                            from.x() + 0.5,
                            fromY,
                            from.z() + 0.5,
                            to.x() + 0.5,
                            toY,
                            to.z() + 0.5);
                }
                if (draft.heights()) {
                    AreaEdgePainter.trace(
                            effects,
                            admin,
                            valid,
                            at,
                            AreaEditor.SIGHT,
                            from.x() + 0.5,
                            area.bottom(),
                            from.z() + 0.5,
                            from.x() + 0.5,
                            AreaEditor.topEdge(area),
                            from.z() + 0.5);
                }
            }
        }
    }
}
