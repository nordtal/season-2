package eu.nordtal.season.bridgemod.area;

import eu.nordtal.season.bridgemod.area.AreaPolygon.Corner;
import eu.nordtal.season.bridgemod.area.AreaTargeting.CornerTarget;
import eu.nordtal.season.bridgemod.area.AreaTargeting.EdgeTarget;
import eu.nordtal.season.bridgemod.area.AreaTargeting.FaceTarget;
import eu.nordtal.season.bridgemod.area.AreaTargeting.Target;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The click-first editing of a set of polygons, free of the client.
 * It decides what the player looks at, what a click does and what an undo restores. Right-click grabs and
 * places, left-click removes or puts back.
 */
public final class AreaEditor {

    /** The fewest corners a polygon keeps. */
    public static final int MIN_CORNERS = 3;

    /** What a mouse button does at the moment, as the crosshair names it. */
    public enum Action {
        MOVE_CORNER,
        REMOVE_CORNER,
        ADD_CORNER,
        CHANGE_BOTTOM,
        CHANGE_TOP,
        OPEN_MENU,
        PLACE_CORNER,
        PUT_BACK,
        SET_HEIGHT,
        WHEEL_HEIGHT
    }

    /** One mouse button and what it does. */
    public enum Button {
        RIGHT,
        LEFT,
        WHEEL
    }

    /** One line of the crosshair's hint. */
    public record Hint(Button button, Action action) {}

    /** What a click led to that the client shows beyond the drawing. */
    public enum Outcome {
        NONE,
        OPEN_MENU,
        TOO_FEW_CORNERS
    }

    private sealed interface Grab {
        List<AreaPolygon> before();
    }

    private record CornerGrab(int polygon, int corner, List<AreaPolygon> before, double planeY) implements Grab {}

    private record HeightGrab(int polygon, boolean top, List<AreaPolygon> before, double x, double z, boolean wheel)
            implements Grab {}

    private final List<AreaPolygon> start;
    private List<AreaPolygon> polygons;
    private final History history = new History();
    private Snapping snapping = Snapping.OFF;
    private @Nullable Target hover;
    private @Nullable Grab grab;

    public AreaEditor(final List<AreaPolygon> polygons) {
        this.start = List.copyOf(polygons);
        this.polygons = this.start;
    }

    public List<AreaPolygon> polygons() {
        return polygons;
    }

    /** Returns the part the player looks at while nothing is grabbed, or null. */
    public @Nullable Target hover() {
        return grab == null ? hover : null;
    }

    /** Returns the polygon and corner that is grabbed, or -1 for both when no corner is. */
    public int[] grabbedCorner() {
        return grab
                        instanceof
                        CornerGrab(final int polygon, final int corner, final List<AreaPolygon> b, final double y)
                ? new int[] {polygon, corner}
                : new int[] {-1, -1};
    }

    /** Returns the polygon whose face is grabbed and whether it is the top, or null when no face is. */
    public @Nullable FaceTarget grabbedFace() {
        return grab instanceof HeightGrab heightGrab
                ? new FaceTarget(heightGrab.polygon(), heightGrab.top(), new Vec3(heightGrab.x(), 0, heightGrab.z()))
                : null;
    }

    public Snapping snapping() {
        return snapping;
    }

    public void cycleSnapping() {
        snapping = snapping.next();
    }

    public boolean canUndo() {
        return grab == null && history.canUndo();
    }

    public boolean canRedo() {
        return grab == null && history.canRedo();
    }

    /** Whether the edges of polygon {@code index} cross or touch, which blocks saving. */
    public boolean crosses(final int index) {
        return Crossing.selfIntersects(polygons.get(index).corners());
    }

    /**
     * Follows the look from {@code eye} along {@code direction}: hovers a part, or moves what is grabbed.
     *
     * @param aimed the block column the look hits within {@link AreaTargeting#REACH}, or null for the sky
     */
    public void look(final Vec3 eye, final Vec3 direction, final @Nullable Corner aimed) {
        switch (grab) {
            case null -> hover = AreaTargeting.target(polygons, eye, direction).orElse(null);
            case CornerGrab cornerGrab -> moveCorner(cornerGrab, eye, direction.normalize(), aimed);
            case HeightGrab heightGrab -> {
                if (!heightGrab.wheel()) {
                    final double height = heightAt(eye, direction, heightGrab.x(), heightGrab.z());
                    setHeight(heightGrab, (int) Math.round(height));
                }
            }
        }
    }

    /** Acts on a right-click: places what is grabbed, grabs the hovered part, or asks for the menu. */
    public Outcome rightClick() {
        if (grab != null) {
            if (!grab.before().equals(polygons)) {
                history.record(grab.before());
            }
            grab = null;
            return Outcome.NONE;
        }
        switch (hover) {
            case CornerTarget corner -> {
                final AreaPolygon polygon = polygons.get(corner.polygon());
                grab = new CornerGrab(corner.polygon(), corner.corner(), polygons, AreaTargeting.wallBottom(polygon));
            }
            case EdgeTarget edge -> {
                final List<AreaPolygon> before = polygons;
                replace(edge.polygon(), polygons.get(edge.polygon()).withInserted(edge.edge() + 1, edge.ghost()));
                grab = new CornerGrab(edge.polygon(), edge.edge() + 1, before, Math.floor(edge.point().y));
            }
            case FaceTarget face ->
                grab = new HeightGrab(face.polygon(), face.top(), polygons, face.point().x, face.point().z, false);
            case null -> {
                return Outcome.OPEN_MENU;
            }
        }
        return Outcome.NONE;
    }

    /** Acts on a left-click: puts back what is grabbed, or removes the hovered corner. */
    public Outcome leftClick() {
        if (grab != null) {
            polygons = grab.before();
            grab = null;
            return Outcome.NONE;
        }
        if (hover instanceof CornerTarget corner) {
            final AreaPolygon polygon = polygons.get(corner.polygon());
            if (polygon.corners().size() <= MIN_CORNERS) {
                return Outcome.TOO_FEW_CORNERS;
            }
            history.record(polygons);
            replace(corner.polygon(), polygon.withoutCorner(corner.corner()));
            hover = null;
        }
        return Outcome.NONE;
    }

    /** Moves a grabbed face by one block per wheel step, and stops it following the look. Returns whether it did. */
    public boolean scroll(final double amount) {
        if (!(grab instanceof HeightGrab heightGrab) || amount == 0) {
            return false;
        }
        final AreaPolygon polygon = polygons.get(heightGrab.polygon());
        final int step = amount > 0 ? 1 : -1;
        final int current = heightGrab.top() ? polygon.top() + 1 : polygon.bottom();
        final HeightGrab locked = new HeightGrab(
                heightGrab.polygon(), heightGrab.top(), heightGrab.before(), heightGrab.x(), heightGrab.z(), true);
        grab = locked;
        setHeight(locked, current + step);
        return true;
    }

    public void undo() {
        if (grab == null) {
            final List<AreaPolygon> previous = history.undo(polygons);
            if (previous != null) {
                polygons = previous;
            }
        }
    }

    public void redo() {
        if (grab == null) {
            final List<AreaPolygon> next = history.redo(polygons);
            if (next != null) {
                polygons = next;
            }
        }
    }

    /** Drops every change and returns to the polygons the editor started with. */
    public void cancel() {
        grab = null;
        hover = null;
        history.clear();
        polygons = start;
    }

    /** Returns the one or two mouse actions the crosshair names now. */
    public List<Hint> hints() {
        return switch (grab) {
            case CornerGrab g ->
                List.of(new Hint(Button.RIGHT, Action.PLACE_CORNER), new Hint(Button.LEFT, Action.PUT_BACK));
            case HeightGrab g ->
                List.of(new Hint(Button.RIGHT, Action.SET_HEIGHT), new Hint(Button.WHEEL, Action.WHEEL_HEIGHT));
            case null ->
                switch (hover) {
                    case CornerTarget c ->
                        List.of(
                                new Hint(Button.RIGHT, Action.MOVE_CORNER),
                                new Hint(Button.LEFT, Action.REMOVE_CORNER));
                    case EdgeTarget e -> List.of(new Hint(Button.RIGHT, Action.ADD_CORNER));
                    case FaceTarget f ->
                        List.of(new Hint(Button.RIGHT, f.top() ? Action.CHANGE_TOP : Action.CHANGE_BOTTOM));
                    case null -> List.of(new Hint(Button.RIGHT, Action.OPEN_MENU));
                };
        };
    }

    private void moveCorner(
            final CornerGrab cornerGrab, final Vec3 eye, final Vec3 look, final @Nullable Corner aimed) {
        final Corner raw = aimed != null ? aimed : onPlane(eye, look, cornerGrab.planeY());
        final List<Corner> corners = polygons.get(cornerGrab.polygon()).corners();
        final Corner previous = corners.get((cornerGrab.corner() + corners.size() - 1) % corners.size());
        final Corner placed = snapping.apply(raw, previous);
        replace(cornerGrab.polygon(), polygons.get(cornerGrab.polygon()).withCorner(cornerGrab.corner(), placed));
    }

    /** Returns the block column where the look meets the height {@code y}, or the farthest one straight ahead. */
    static Corner onPlane(final Vec3 eye, final Vec3 look, final double y) {
        final double t = Math.abs(look.y) < 1e-9 ? -1 : (y - eye.y) / look.y;
        final double distance = t > 0 && t <= AreaTargeting.REACH ? t : AreaTargeting.REACH;
        final Vec3 flat = t > 0 && t <= AreaTargeting.REACH ? look : new Vec3(look.x, 0, look.z).normalize();
        final Vec3 at = eye.add(flat.scale(distance));
        return new Corner((int) Math.floor(at.x), (int) Math.floor(at.z));
    }

    /** Returns the height on the vertical line through {@code x}, {@code z} nearest to the look. */
    static double heightAt(final Vec3 eye, final Vec3 direction, final double x, final double z) {
        final double horizontal = direction.x * direction.x + direction.z * direction.z;
        if (horizontal < 1e-9) {
            return eye.y;
        }
        final double t = Math.max(0, ((x - eye.x) * direction.x + (z - eye.z) * direction.z) / horizontal);
        return eye.y + t * direction.y;
    }

    /** Sets the grabbed face to the block boundary {@code height}, keeping the bottom at or below the top. */
    private void setHeight(final HeightGrab heightGrab, final int height) {
        final AreaPolygon polygon = polygons.get(heightGrab.polygon());
        final AreaPolygon changed = heightGrab.top()
                ? polygon.withHeights(polygon.bottom(), Math.max(height - 1, polygon.bottom()))
                : polygon.withHeights(Math.min(height, polygon.top()), polygon.top());
        replace(heightGrab.polygon(), changed);
    }

    private void replace(final int index, final AreaPolygon polygon) {
        final List<AreaPolygon> changed = new ArrayList<>(polygons);
        changed.set(index, polygon);
        polygons = List.copyOf(changed);
    }
}
