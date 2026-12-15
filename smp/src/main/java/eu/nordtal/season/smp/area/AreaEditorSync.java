package eu.nordtal.season.smp.area;

import eu.nordtal.season.areaprotocol.AreaProtocol.Cancel;
import eu.nordtal.season.areaprotocol.AreaProtocol.InsertCorner;
import eu.nordtal.season.areaprotocol.AreaProtocol.Message;
import eu.nordtal.season.areaprotocol.AreaProtocol.MoveCorner;
import eu.nordtal.season.areaprotocol.AreaProtocol.Redo;
import eu.nordtal.season.areaprotocol.AreaProtocol.Region;
import eu.nordtal.season.areaprotocol.AreaProtocol.RegionAdd;
import eu.nordtal.season.areaprotocol.AreaProtocol.RegionBatch;
import eu.nordtal.season.areaprotocol.AreaProtocol.RegionsClear;
import eu.nordtal.season.areaprotocol.AreaProtocol.RemoveCorner;
import eu.nordtal.season.areaprotocol.AreaProtocol.SessionMode;
import eu.nordtal.season.areaprotocol.AreaProtocol.SetHeight;
import eu.nordtal.season.areaprotocol.AreaProtocol.Undo;
import eu.nordtal.season.database.inbox.AreaShape;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.World;
import org.bukkit.entity.Player;

/** Translates between {@link AreaDraft} state and {@code nordtal:areas} wire messages for {@link AreaEditor}. */
final class AreaEditorSync {

    private AreaEditorSync() {}

    /** Pushes the full draft to {@code admin} if they are in the draft's world, or clears their view otherwise. */
    static void sendBatch(final AreaChannel channel, final Player admin, final AreaDraft draft) {
        if (!admin.getWorld().getName().equals(draft.world())) {
            channel.send(admin, new RegionsClear());
            return;
        }
        final World world = admin.getWorld();
        final List<AreaShape> shapes = draft.shapes();
        final List<Region> regions = new ArrayList<>(shapes.size());
        for (int i = 0; i < shapes.size(); i++) {
            regions.add(AreaChannel.polygonRegion(i, shapes.get(i), draft.heights(), world));
        }
        channel.send(
                admin,
                new RegionBatch(SessionMode.POLYGON_EDITOR, draft.world(), draft.canUndo(), draft.canRedo(), regions));
    }

    /** Applies one client edit message to {@code draft} and sends the authoritative update back to {@code admin}. */
    static void apply(
            final AreaChannel channel,
            final Player admin,
            final AreaDraft draft,
            final Message message,
            final Runnable onTooFewCorners,
            final Runnable onCancel) {
        if (message instanceof Cancel) {
            onCancel.run();
            return;
        }
        if (!admin.getWorld().getName().equals(draft.world())) {
            return;
        }
        if (message instanceof Undo) {
            if (draft.undo()) {
                sendBatch(channel, admin, draft);
            }
            return;
        }
        if (message instanceof Redo) {
            if (draft.redo()) {
                sendBatch(channel, admin, draft);
            }
            return;
        }
        switch (message) {
            case MoveCorner move -> {
                final int shape = AreaChannel.shapeIndex(move.regionId());
                if (draft.move(shape, move.corner(), move.x(), move.z())) {
                    sendShape(channel, admin, draft, shape);
                }
            }
            case InsertCorner insert -> {
                final int shape = AreaChannel.shapeIndex(insert.regionId());
                if (draft.insert(shape, insert.edge(), insert.x(), insert.z()) >= 0) {
                    sendShape(channel, admin, draft, shape);
                }
            }
            case RemoveCorner remove -> {
                final int shape = AreaChannel.shapeIndex(remove.regionId());
                if (shape >= 0 && shape < draft.size()) {
                    if (!draft.remove(shape, remove.corner())) {
                        onTooFewCorners.run();
                    }
                    sendShape(channel, admin, draft, shape);
                }
            }
            case SetHeight height -> applyHeight(channel, admin, draft, height);
            default -> {}
        }
    }

    private static void applyHeight(
            final AreaChannel channel, final Player admin, final AreaDraft draft, final SetHeight height) {
        if (!draft.heights()) {
            return;
        }
        final int shape = AreaChannel.shapeIndex(height.regionId());
        if (shape < 0 || shape >= draft.size()) {
            return;
        }
        final World world = admin.getWorld();
        final AreaShape current = draft.shape(shape);
        final int clamped = Math.clamp(height.y(), world.getMinHeight(), world.getMaxHeight() - 1);
        final int bounded = height.top() ? Math.max(clamped, current.bottom()) : Math.min(clamped, current.top());
        if (draft.height(shape, height.top(), bounded) || height.y() != bounded) {
            sendShape(channel, admin, draft, shape);
        }
    }

    private static void sendShape(
            final AreaChannel channel, final Player admin, final AreaDraft draft, final int shape) {
        final Region region = AreaChannel.polygonRegion(shape, draft.shape(shape), draft.heights(), admin.getWorld());
        channel.send(admin, new RegionAdd(region, draft.canUndo(), draft.canRedo()));
    }
}
