// Adapted from Ducula's RegionRenderer, PolygonRender, AbstractShapeRender and RegionLabels, see NOTICE.
package eu.nordtal.season.bridgemod.area;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import eu.nordtal.season.areaprotocol.AreaProtocol.BoxRegion;
import eu.nordtal.season.areaprotocol.AreaProtocol.SessionMode;
import eu.nordtal.season.areaprotocol.Corner;
import eu.nordtal.season.bridgemod.area.AreaTargeting.CornerTarget;
import eu.nordtal.season.bridgemod.area.AreaTargeting.EdgeTarget;
import eu.nordtal.season.bridgemod.area.AreaTargeting.FaceTarget;
import eu.nordtal.season.bridgemod.area.AreaTargeting.Target;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;

/**
 * Draws the editor's polygons into the world: edges as lines, walls and height faces as translucent faces.
 * Every corner block is outlined at the bottom and the top of the walls, with a faint pillar between. The hovered or
 * grabbed part is highlighted, and its polygon's label is large while the others stay small and apart.
 */
final class AreaRenderer {

    private static final int CROSSING = 0xFF453A;
    private static final int HOVER = 0xFFD60A;
    private static final int GRABBED = 0x30D158;
    private static final int GHOST = 0xFFFFFF;
    private static final int SHADOW = 0x0B1A2A;
    private static final int LINE_ALPHA = 235;
    private static final int OVERLAY_LINE_ALPHA = 210;
    private static final int OVERLAY_FACE_ALPHA = 32;
    private static final int CONTEXT_LINE_ALPHA = 120;
    private static final int CONTEXT_FACE_ALPHA = 20;
    private static final int BOX_FACE_ALPHA = 72;
    private static final int PILLAR_ALPHA = 120;
    private static final int AREA_FACE_ALPHA = 44;
    private static final int FLAT_FACE_ALPHA = 24;
    private static final int MARKER_FACE_ALPHA = 70;
    private static final int HIGHLIGHT_FACE_ALPHA = 80;
    private static final int COLUMN_FACE_ALPHA = 46;
    private static final float LINE_WIDTH = 2.0f;
    private static final float PILLAR_WIDTH = 1.5f;
    private static final float MARKER_WIDTH = 2.5f;
    private static final float HIGHLIGHT_WIDTH = 4.0f;
    // Corner blocks are drawn this much larger than the block, so their outline is not hidden in the terrain.
    private static final float FLUSH = 0.004f;
    private static final float PLUS = 0.5f;
    private static final double LABEL_ABOVE = 0.8;
    private static final double FLAT_LABEL_ABOVE = 2.5;
    private static final double LABEL_DISTANCE = 160;
    // Screen tangent per font unit: the active label's line is about 4 percent of the screen height, the others 2.5.
    private static final double ACTIVE_LABEL_SCALE = 0.0062;
    private static final double LABEL_SCALE = 0.0038;
    private static final double LABEL_GAP = 0.012;
    private static final int ACTIVE_LABEL_TEXT = 0xFFFFFFFF;
    private static final int ACTIVE_LABEL_BACKDROP = 0xC8101820;
    private static final int LABEL_TEXT = 0xD0DDEBFA;
    private static final int LABEL_BACKDROP = 0x70000000;
    private static final FootprintCache FOOTPRINTS = new FootprintCache();

    private AreaRenderer() {}

    /** Drops cached polygon outlines and triangulations, for example on disconnect or server switch. */
    static void clearCache() {
        FOOTPRINTS.clear();
    }

    /** Submits the active session and enabled admin overlay regions for this frame, seen from {@code camera}. */
    static void submit(
            final ServerLink link,
            final SubmitNodeCollector collector,
            final PoseStack poseStack,
            final CameraRenderState camera) {
        final List<AreaPolygon> overlayPolygons =
                link.visibleOverlayPolygons(link.mode() == SessionMode.SPAWN_EXCEPTIONS);
        final List<BoxRegion> overlayBoxes = link.visibleOverlayBoxes();
        if (!overlayPolygons.isEmpty() || !overlayBoxes.isEmpty()) {
            submitOverlay(overlayPolygons, overlayBoxes, collector, poseStack, camera);
        }
        if (link.mode() == SessionMode.POLYGON_EDITOR && link.editor() != null) {
            submitEditor(link.editor(), collector, poseStack, camera);
        } else if (link.mode() == SessionMode.SPAWN_EXCEPTIONS) {
            submitExceptions(link, collector, poseStack, camera);
        }
    }

    private static void submitOverlay(
            final List<AreaPolygon> polygons,
            final List<BoxRegion> boxes,
            final SubmitNodeCollector collector,
            final PoseStack poseStack,
            final CameraRenderState camera) {
        final Vec3 at = camera.pos;
        poseStack.pushPose();
        poseStack.translate(-at.x, -at.y, -at.z);
        collector.submitCustomGeometry(poseStack, RenderTypes.lines(), (pose, lines) -> {
            for (final AreaPolygon polygon : polygons) {
                readOnlyOutline(pose, lines, polygon, at.y, OVERLAY_LINE_ALPHA);
            }
            for (final BoxRegion region : boxes) {
                outlineBox(pose, lines, region, region.color(), OVERLAY_LINE_ALPHA, MARKER_WIDTH);
            }
        });
        collector.submitCustomGeometry(poseStack, RenderTypes.debugFilledBox(), (pose, faces) -> {
            for (final AreaPolygon polygon : polygons) {
                readOnlyFaces(pose.pose(), faces, polygon, polygon.heights() ? OVERLAY_FACE_ALPHA : CONTEXT_FACE_ALPHA);
            }
            for (final BoxRegion region : boxes) {
                fillBox(pose.pose(), faces, region, region.color(), BOX_FACE_ALPHA);
            }
        });
        if (!polygons.isEmpty()) {
            labels(polygons, collector, poseStack, camera, -1);
        }
        poseStack.popPose();
    }

    private static void submitEditor(
            final AreaEditor editor,
            final SubmitNodeCollector collector,
            final PoseStack poseStack,
            final CameraRenderState camera) {
        final Vec3 at = camera.pos;
        poseStack.pushPose();
        poseStack.translate(-at.x, -at.y, -at.z);
        final List<AreaPolygon> polygons = editor.polygons();
        final Target hover = editor.hover();
        final int[] grabbed = editor.grabbedCorner();
        final FaceTarget face = editor.grabbedFace();
        collector.submitCustomGeometry(poseStack, RenderTypes.lines(), (pose, lines) -> {
            for (int p = 0; p < polygons.size(); p++) {
                outline(pose, lines, polygons.get(p), base(editor, p), at.y);
            }
            highlightLines(pose, lines, polygons, hover, grabbed, face);
        });
        collector.submitCustomGeometry(poseStack, RenderTypes.debugFilledBox(), (pose, faces) -> {
            for (int p = 0; p < polygons.size(); p++) {
                faces(pose.pose(), faces, polygons.get(p), base(editor, p), at.y);
            }
            highlightFaces(pose.pose(), faces, polygons, hover, grabbed, face);
        });
        labels(polygons, collector, poseStack, camera, active(hover, grabbed, face));
        poseStack.popPose();
    }

    private static void submitExceptions(
            final ServerLink link,
            final SubmitNodeCollector collector,
            final PoseStack poseStack,
            final CameraRenderState camera) {
        final Vec3 at = camera.pos;
        poseStack.pushPose();
        poseStack.translate(-at.x, -at.y, -at.z);
        final List<AreaPolygon> context = link.contextPolygons();
        final List<BoxRegion> boxes = link.boxes();
        final int hovered = link.hoveredBox();
        collector.submitCustomGeometry(poseStack, RenderTypes.lines(), (pose, lines) -> {
            for (final AreaPolygon polygon : context) {
                readOnlyOutline(pose, lines, polygon, at.y, CONTEXT_LINE_ALPHA);
            }
            for (int i = 0; i < boxes.size(); i++) {
                final BoxRegion region = boxes.get(i);
                final boolean isHover = i == hovered;
                outlineBox(
                        pose,
                        lines,
                        region,
                        isHover ? HOVER : region.color(),
                        255,
                        isHover ? HIGHLIGHT_WIDTH : MARKER_WIDTH);
            }
        });
        collector.submitCustomGeometry(poseStack, RenderTypes.debugFilledBox(), (pose, faces) -> {
            for (final AreaPolygon polygon : context) {
                readOnlyFaces(pose.pose(), faces, polygon, CONTEXT_FACE_ALPHA);
            }
            for (int i = 0; i < boxes.size(); i++) {
                final BoxRegion region = boxes.get(i);
                final boolean isHover = i == hovered;
                fillBox(
                        pose.pose(),
                        faces,
                        region,
                        isHover ? HOVER : region.color(),
                        isHover ? HIGHLIGHT_FACE_ALPHA : BOX_FACE_ALPHA);
            }
        });
        labels(context, collector, poseStack, camera, -1);
        poseStack.popPose();
    }

    private static void outlineBox(
            final PoseStack.Pose pose,
            final VertexConsumer lines,
            final BoxRegion region,
            final int rgb,
            final int alpha,
            final float width) {
        box(
                pose,
                lines,
                region.minX() - FLUSH,
                region.minY() - FLUSH,
                region.minZ() - FLUSH,
                region.maxX() + 1 + FLUSH,
                region.maxY() + 1 + FLUSH,
                region.maxZ() + 1 + FLUSH,
                rgb,
                alpha,
                width);
    }

    private static void fillBox(
            final Matrix4f matrix, final VertexConsumer faces, final BoxRegion region, final int rgb, final int alpha) {
        solidBox(
                matrix,
                faces,
                region.minX() - FLUSH,
                region.minY() - FLUSH,
                region.minZ() - FLUSH,
                region.maxX() + 1 + FLUSH,
                region.maxY() + 1 + FLUSH,
                region.maxZ() + 1 + FLUSH,
                rgb,
                alpha);
    }

    private static void readOnlyOutline(
            final PoseStack.Pose pose,
            final VertexConsumer lines,
            final AreaPolygon polygon,
            final double eyeY,
            final int alpha) {
        final List<PolygonFootprint.Point> outline =
                FOOTPRINTS.of(polygon.corners()).outline();
        final float y1 = (float) AreaTargeting.wallBottom(polygon);
        final float y2 = (float) AreaTargeting.wallTop(polygon);
        final float marked = eyeLine(polygon, eyeY);
        final int rgb = polygon.color();
        for (int i = 0; i < outline.size(); i++) {
            final PolygonFootprint.Point a = outline.get(i);
            final PolygonFootprint.Point b = outline.get((i + 1) % outline.size());
            line(pose, lines, a.x(), y1, a.z(), b.x(), y1, b.z(), rgb, alpha, LINE_WIDTH);
            line(pose, lines, a.x(), y2, a.z(), b.x(), y2, b.z(), rgb, alpha, LINE_WIDTH);
            if (!polygon.heights()) {
                line(pose, lines, a.x(), marked, a.z(), b.x(), marked, b.z(), rgb, alpha / 2, LINE_WIDTH);
            }
        }
    }

    private static void readOnlyFaces(
            final Matrix4f matrix, final VertexConsumer faces, final AreaPolygon polygon, final int alpha) {
        final FootprintCache.Compiled footprint = FOOTPRINTS.of(polygon.corners());
        final List<PolygonFootprint.Point> outline = footprint.outline();
        final float y1 = (float) AreaTargeting.wallBottom(polygon);
        final float y2 = (float) AreaTargeting.wallTop(polygon);
        final int rgb = polygon.color();
        for (int i = 0; i < outline.size(); i++) {
            final PolygonFootprint.Point a = outline.get(i);
            final PolygonFootprint.Point b = outline.get((i + 1) % outline.size());
            quad(matrix, faces, a.x(), y1, a.z(), b.x(), y1, b.z(), b.x(), y2, b.z(), a.x(), y2, a.z(), rgb, alpha);
        }
        if (polygon.heights()) {
            final List<int[]> triangles = footprint.triangles();
            cap(matrix, faces, outline, triangles, y1, rgb, alpha, false);
            cap(matrix, faces, outline, triangles, y2, rgb, alpha, true);
        }
    }

    private static void solidBox(
            final Matrix4f matrix,
            final VertexConsumer faces,
            final float x1,
            final float b,
            final float z1,
            final float x2,
            final float t,
            final float z2,
            final int rgb,
            final int alpha) {
        quad(matrix, faces, x1, b, z1, x2, b, z1, x2, t, z1, x1, t, z1, rgb, alpha);
        quad(matrix, faces, x2, b, z2, x1, b, z2, x1, t, z2, x2, t, z2, rgb, alpha);
        quad(matrix, faces, x1, b, z2, x1, b, z1, x1, t, z1, x1, t, z2, rgb, alpha);
        quad(matrix, faces, x2, b, z1, x2, b, z2, x2, t, z2, x2, t, z1, rgb, alpha);
        quad(matrix, faces, x1, t, z1, x2, t, z1, x2, t, z2, x1, t, z2, rgb, alpha);
        quad(matrix, faces, x1, b, z2, x2, b, z2, x2, b, z1, x1, b, z1, rgb, alpha);
    }

    /** Returns the polygon the player works on, hovered or grabbed, or -1. */
    private static int active(final @Nullable Target hover, final int[] grabbed, final @Nullable FaceTarget face) {
        if (grabbed[0] >= 0) {
            return grabbed[0];
        }
        if (face != null) {
            return face.polygon();
        }
        return hover == null ? -1 : hover.polygon();
    }

    private record PlacedLabel(int polygon, Vec3 anchor, double depth, FormattedCharSequence text, int width) {}

    private static void labels(
            final List<AreaPolygon> polygons,
            final SubmitNodeCollector collector,
            final PoseStack poseStack,
            final CameraRenderState camera,
            final int active) {
        final Font font = Minecraft.getInstance().font;
        final Vec3 at = camera.pos;
        final double yaw = Math.toRadians(camera.yRot);
        final double pitch = Math.toRadians(camera.xRot);
        final Vec3 forward =
                new Vec3(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));
        final Vec3 up = new Vec3(-Math.sin(yaw) * Math.sin(pitch), Math.cos(pitch), Math.cos(yaw) * Math.sin(pitch));
        final Vec3 right = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw));
        final List<PlacedLabel> visible = new ArrayList<>();
        for (int p = 0; p < polygons.size(); p++) {
            final Vec3 anchor = labelAnchor(polygons.get(p), at.y);
            final Vec3 offset = anchor.subtract(at);
            final double depth = offset.dot(forward);
            if (depth > 0.5 && offset.lengthSqr() <= LABEL_DISTANCE * LABEL_DISTANCE) {
                final FormattedCharSequence text =
                        Component.literal(polygons.get(p).label()).getVisualOrderText();
                visible.add(new PlacedLabel(p, anchor, depth, text, font.width(text)));
            }
        }
        // The active label is placed first so it never moves, then the nearer labels before the farther ones.
        visible.sort(Comparator.comparing((PlacedLabel label) -> label.polygon() != active)
                .thenComparingDouble(PlacedLabel::depth));
        final List<LabelLayout.Label> layout = new ArrayList<>();
        for (final PlacedLabel label : visible) {
            final Vec3 offset = label.anchor().subtract(at);
            final double scale = label.polygon() == active ? ACTIVE_LABEL_SCALE : LABEL_SCALE;
            layout.add(new LabelLayout.Label(
                    offset.dot(right) / label.depth(),
                    offset.dot(up) / label.depth(),
                    (label.width() / 2.0 + 2) * scale,
                    (font.lineHeight + 2) * scale));
        }
        final double[] lifts = LabelLayout.lifts(layout, LABEL_GAP);
        for (int i = 0; i < visible.size(); i++) {
            final PlacedLabel label = visible.get(i);
            final boolean isActive = label.polygon() == active;
            final float scale = (float) ((isActive ? ACTIVE_LABEL_SCALE : LABEL_SCALE) * label.depth());
            final Vec3 anchor = label.anchor().add(up.scale(lifts[i] * label.depth()));
            poseStack.pushPose();
            poseStack.translate(anchor.x, anchor.y, anchor.z);
            poseStack.rotate(camera.orientation);
            poseStack.scale(scale, -scale, scale);
            collector.submitText(
                    poseStack,
                    -label.width() / 2.0f,
                    -font.lineHeight,
                    label.text(),
                    false,
                    Font.DisplayMode.SEE_THROUGH,
                    LightCoordsUtil.FULL_BRIGHT,
                    isActive ? ACTIVE_LABEL_TEXT : LABEL_TEXT,
                    isActive ? ACTIVE_LABEL_BACKDROP : LABEL_BACKDROP,
                    0);
            poseStack.popPose();
        }
    }

    private static int base(final AreaEditor editor, final int index) {
        if (editor.crosses(index)) {
            return CROSSING;
        }
        return editor.polygons().get(index).color();
    }

    private static Vec3 labelAnchor(final AreaPolygon polygon, final double eyeY) {
        double x = 0;
        double z = 0;
        for (final Corner corner : polygon.corners()) {
            x += corner.x() + 0.5;
            z += corner.z() + 0.5;
        }
        final int n = Math.max(1, polygon.corners().size());
        final double y = polygon.heights()
                ? AreaTargeting.wallTop(polygon) + LABEL_ABOVE
                : eyeLine(polygon, eyeY) + FLAT_LABEL_ABOVE;
        return new Vec3(x / n, y, z / n);
    }

    /** Returns the height at which a flat polygon marks its corners, the eye height within its walls. */
    private static float eyeLine(final AreaPolygon polygon, final double eyeY) {
        return (float)
                Math.floor(Math.clamp(eyeY, AreaTargeting.wallBottom(polygon), AreaTargeting.wallTop(polygon) - 1));
    }

    private static void outline(
            final PoseStack.Pose pose,
            final VertexConsumer lines,
            final AreaPolygon polygon,
            final int rgb,
            final double eyeY) {
        final List<PolygonFootprint.Point> outline =
                FOOTPRINTS.of(polygon.corners()).outline();
        final float y1 = (float) AreaTargeting.wallBottom(polygon);
        final float y2 = (float) AreaTargeting.wallTop(polygon);
        final float marked = eyeLine(polygon, eyeY);
        final int points = outline.size();
        for (int i = 0; i < points; i++) {
            final PolygonFootprint.Point a = outline.get(i);
            final PolygonFootprint.Point b = outline.get((i + 1) % points);
            line(pose, lines, a.x(), y1, a.z(), b.x(), y1, b.z(), rgb, LINE_ALPHA, LINE_WIDTH);
            line(pose, lines, a.x(), y2, a.z(), b.x(), y2, b.z(), rgb, LINE_ALPHA, LINE_WIDTH);
            if (!polygon.heights()) {
                // A tall flat wall shows its corners at eye height too, where the player aims.
                line(pose, lines, a.x(), marked, a.z(), b.x(), marked, b.z(), rgb, LINE_ALPHA / 2, LINE_WIDTH);
            }
        }
        for (final Corner corner : polygon.corners()) {
            pillar(pose, lines, corner, y1, y2, rgb, PILLAR_ALPHA, PILLAR_WIDTH);
            for (final float y : markerHeights(polygon, marked)) {
                block(pose, lines, corner, y, y + 1, rgb, LINE_ALPHA, MARKER_WIDTH);
            }
        }
    }

    /** Returns the bottom of every block a corner is marked on: the lowest and highest, and the eye line if flat. */
    private static float[] markerHeights(final AreaPolygon polygon, final float marked) {
        final float y1 = (float) AreaTargeting.wallBottom(polygon);
        final float y2 = (float) AreaTargeting.wallTop(polygon) - 1;
        return polygon.heights() ? new float[] {y1, y2} : new float[] {y1, marked, y2};
    }

    /** Draws the four vertical edges of the block column of {@code corner} from {@code y1} to {@code y2}. */
    private static void pillar(
            final PoseStack.Pose pose,
            final VertexConsumer lines,
            final Corner corner,
            final float y1,
            final float y2,
            final int rgb,
            final int alpha,
            final float width) {
        final float x1 = corner.x() - FLUSH;
        final float z1 = corner.z() - FLUSH;
        final float x2 = corner.x() + 1 + FLUSH;
        final float z2 = corner.z() + 1 + FLUSH;
        line(pose, lines, x1, y1, z1, x1, y2, z1, rgb, alpha, width);
        line(pose, lines, x2, y1, z1, x2, y2, z1, rgb, alpha, width);
        line(pose, lines, x2, y1, z2, x2, y2, z2, rgb, alpha, width);
        line(pose, lines, x1, y1, z2, x1, y2, z2, rgb, alpha, width);
    }

    /** Outlines the blocks of the column of {@code corner} from {@code y1} to {@code y2}, flush with their faces. */
    private static void block(
            final PoseStack.Pose pose,
            final VertexConsumer lines,
            final Corner corner,
            final float y1,
            final float y2,
            final int rgb,
            final int alpha,
            final float width) {
        box(
                pose,
                lines,
                corner.x() - FLUSH,
                y1 - FLUSH,
                corner.z() - FLUSH,
                corner.x() + 1 + FLUSH,
                y2 + FLUSH,
                corner.z() + 1 + FLUSH,
                rgb,
                alpha,
                width);
    }

    /** Fills the six sides of the blocks of the column of {@code corner} from {@code y1} to {@code y2}. */
    private static void solid(
            final Matrix4f matrix,
            final VertexConsumer faces,
            final Corner corner,
            final float y1,
            final float y2,
            final int rgb,
            final int alpha) {
        final float x1 = corner.x() - FLUSH;
        final float z1 = corner.z() - FLUSH;
        final float x2 = corner.x() + 1 + FLUSH;
        final float z2 = corner.z() + 1 + FLUSH;
        final float b = y1 - FLUSH;
        final float t = y2 + FLUSH;
        quad(matrix, faces, x1, b, z1, x2, b, z1, x2, t, z1, x1, t, z1, rgb, alpha);
        quad(matrix, faces, x2, b, z2, x1, b, z2, x1, t, z2, x2, t, z2, rgb, alpha);
        quad(matrix, faces, x1, b, z2, x1, b, z1, x1, t, z1, x1, t, z2, rgb, alpha);
        quad(matrix, faces, x2, b, z1, x2, b, z2, x2, t, z2, x2, t, z1, rgb, alpha);
        quad(matrix, faces, x1, t, z1, x2, t, z1, x2, t, z2, x1, t, z2, rgb, alpha);
        quad(matrix, faces, x1, b, z2, x2, b, z2, x2, b, z1, x1, b, z1, rgb, alpha);
    }

    private static void faces(
            final Matrix4f matrix,
            final VertexConsumer faces,
            final AreaPolygon polygon,
            final int rgb,
            final double eyeY) {
        final FootprintCache.Compiled footprint = FOOTPRINTS.of(polygon.corners());
        final List<PolygonFootprint.Point> outline = footprint.outline();
        final float y1 = (float) AreaTargeting.wallBottom(polygon);
        final float y2 = (float) AreaTargeting.wallTop(polygon);
        final int alpha = polygon.heights() ? AREA_FACE_ALPHA : FLAT_FACE_ALPHA;
        final int points = outline.size();
        for (int i = 0; i < points; i++) {
            final PolygonFootprint.Point a = outline.get(i);
            final PolygonFootprint.Point b = outline.get((i + 1) % points);
            quad(matrix, faces, a.x(), y1, a.z(), b.x(), y1, b.z(), b.x(), y2, b.z(), a.x(), y2, a.z(), rgb, alpha);
        }
        if (polygon.heights()) {
            final List<int[]> triangles = footprint.triangles();
            cap(matrix, faces, outline, triangles, y1, rgb, alpha, false);
            cap(matrix, faces, outline, triangles, y2, rgb, alpha, true);
        }
        final float marked = eyeLine(polygon, eyeY);
        for (final Corner corner : polygon.corners()) {
            for (final float y : markerHeights(polygon, marked)) {
                solid(matrix, faces, corner, y, y + 1, rgb, MARKER_FACE_ALPHA);
            }
        }
    }

    private static void cap(
            final Matrix4f matrix,
            final VertexConsumer faces,
            final List<PolygonFootprint.Point> outline,
            final List<int[]> triangles,
            final float y,
            final int rgb,
            final int alpha,
            final boolean top) {
        for (final int[] triangle : triangles) {
            final PolygonFootprint.Point v0 = outline.get(triangle[0]);
            final PolygonFootprint.Point v1 = outline.get(top ? triangle[2] : triangle[1]);
            final PolygonFootprint.Point v2 = outline.get(top ? triangle[1] : triangle[2]);
            // The filled box type draws quads, so each triangle repeats its first vertex.
            quad(matrix, faces, v0.x(), y, v0.z(), v1.x(), y, v1.z(), v2.x(), y, v2.z(), v0.x(), y, v0.z(), rgb, alpha);
        }
    }

    private static void highlightLines(
            final PoseStack.Pose pose,
            final VertexConsumer lines,
            final List<AreaPolygon> polygons,
            final @Nullable Target hover,
            final int[] grabbed,
            final @Nullable FaceTarget face) {
        if (grabbed[0] >= 0) {
            column(
                    pose,
                    lines,
                    polygons.get(grabbed[0]),
                    polygons.get(grabbed[0]).corners().get(grabbed[1]),
                    GRABBED);
        }
        if (face != null) {
            capOutline(pose, lines, polygons.get(face.polygon()), face.top(), GRABBED);
        }
        switch (hover) {
            case CornerTarget corner ->
                column(
                        pose,
                        lines,
                        polygons.get(corner.polygon()),
                        polygons.get(corner.polygon()).corners().get(corner.corner()),
                        HOVER);
            case EdgeTarget edge -> {
                final AreaPolygon polygon = polygons.get(edge.polygon());
                final List<Corner> corners = polygon.corners();
                final Corner from = corners.get(edge.edge());
                final Corner to = corners.get((edge.edge() + 1) % corners.size());
                final List<PolygonFootprint.Point> outline =
                        FOOTPRINTS.of(corners).outline();
                final boolean matching = outline.size() == corners.size();
                final PolygonFootprint.Point a = matching
                        ? outline.get(edge.edge())
                        : new PolygonFootprint.Point(from.x() + 0.5f, from.z() + 0.5f);
                final PolygonFootprint.Point b = matching
                        ? outline.get((edge.edge() + 1) % corners.size())
                        : new PolygonFootprint.Point(to.x() + 0.5f, to.z() + 0.5f);
                final float y = (float) edge.point().y;
                line(pose, lines, a.x(), y, a.z(), b.x(), y, b.z(), HOVER, 255, HIGHLIGHT_WIDTH);
                column(pose, lines, polygon, edge.ghost(), GHOST);
                plus(pose, lines, onWall(a, b, edge.ghost(), y), b.x() - a.x(), b.z() - a.z());
            }
            case FaceTarget target -> capOutline(pose, lines, polygons.get(target.polygon()), target.top(), HOVER);
            case null -> {}
        }
    }

    private static void highlightFaces(
            final Matrix4f matrix,
            final VertexConsumer faces,
            final List<AreaPolygon> polygons,
            final @Nullable Target hover,
            final int[] grabbed,
            final @Nullable FaceTarget face) {
        if (grabbed[0] >= 0) {
            final AreaPolygon polygon = polygons.get(grabbed[0]);
            columnFill(matrix, faces, polygon, polygon.corners().get(grabbed[1]), GRABBED);
        }
        switch (hover) {
            case CornerTarget corner -> {
                final AreaPolygon polygon = polygons.get(corner.polygon());
                columnFill(matrix, faces, polygon, polygon.corners().get(corner.corner()), HOVER);
            }
            case EdgeTarget edge -> columnFill(matrix, faces, polygons.get(edge.polygon()), edge.ghost(), GHOST);
            case null, default -> {}
        }
        if (face != null) {
            highlightCap(matrix, faces, polygons.get(face.polygon()), face.top(), GRABBED);
        }
        if (hover instanceof FaceTarget target) {
            highlightCap(matrix, faces, polygons.get(target.polygon()), target.top(), HOVER);
        }
    }

    private static void highlightCap(
            final Matrix4f matrix,
            final VertexConsumer faces,
            final AreaPolygon polygon,
            final boolean top,
            final int rgb) {
        final FootprintCache.Compiled footprint = FOOTPRINTS.of(polygon.corners());
        final float y = (float) (top ? AreaTargeting.wallTop(polygon) : AreaTargeting.wallBottom(polygon));
        cap(matrix, faces, footprint.outline(), footprint.triangles(), y, rgb, HIGHLIGHT_FACE_ALPHA, top);
    }

    private static void capOutline(
            final PoseStack.Pose pose,
            final VertexConsumer lines,
            final AreaPolygon polygon,
            final boolean top,
            final int rgb) {
        final List<PolygonFootprint.Point> outline =
                FOOTPRINTS.of(polygon.corners()).outline();
        final float y = (float) (top ? AreaTargeting.wallTop(polygon) : AreaTargeting.wallBottom(polygon));
        for (int i = 0; i < outline.size(); i++) {
            final PolygonFootprint.Point a = outline.get(i);
            final PolygonFootprint.Point b = outline.get((i + 1) % outline.size());
            line(pose, lines, a.x(), y, a.z(), b.x(), y, b.z(), rgb, 255, HIGHLIGHT_WIDTH);
        }
    }

    /** Outlines the block column of {@code corner} over the height of the polygon's walls. */
    private static void column(
            final PoseStack.Pose pose,
            final VertexConsumer lines,
            final AreaPolygon polygon,
            final Corner corner,
            final int rgb) {
        final float y1 = (float) AreaTargeting.wallBottom(polygon);
        final float y2 = (float) AreaTargeting.wallTop(polygon);
        block(pose, lines, corner, y1, y2, rgb, 255, HIGHLIGHT_WIDTH);
        block(pose, lines, corner, y1, y1 + 1, rgb, 255, HIGHLIGHT_WIDTH);
        block(pose, lines, corner, y2 - 1, y2, rgb, 255, HIGHLIGHT_WIDTH);
    }

    private static void columnFill(
            final Matrix4f matrix,
            final VertexConsumer faces,
            final AreaPolygon polygon,
            final Corner corner,
            final int rgb) {
        solid(
                matrix,
                faces,
                corner,
                (float) AreaTargeting.wallBottom(polygon),
                (float) AreaTargeting.wallTop(polygon),
                rgb,
                COLUMN_FACE_ALPHA);
    }

    /** Returns the point of the wall from {@code a} to {@code b} at height {@code y} nearest to {@code ghost}. */
    private static Vec3 onWall(
            final PolygonFootprint.Point a, final PolygonFootprint.Point b, final Corner ghost, final float y) {
        final double dx = b.x() - a.x();
        final double dz = b.z() - a.z();
        final double length = dx * dx + dz * dz;
        final double s = length == 0
                ? 0
                : Math.clamp(((ghost.x() + 0.5 - a.x()) * dx + (ghost.z() + 0.5 - a.z()) * dz) / length, 0, 1);
        return new Vec3(a.x() + s * dx, y, a.z() + s * dz);
    }

    /** Draws the plus of an inserted corner at {@code at}, upright and along the edge, on a dark outline. */
    private static void plus(
            final PoseStack.Pose pose, final VertexConsumer lines, final Vec3 at, final double dx, final double dz) {
        final double length = Math.max(1e-9, Math.hypot(dx, dz));
        final float ex = (float) (dx / length * PLUS);
        final float ez = (float) (dz / length * PLUS);
        final float x = (float) at.x;
        final float y = (float) at.y;
        final float z = (float) at.z;
        line(pose, lines, x - ex, y, z - ez, x + ex, y, z + ez, SHADOW, 200, HIGHLIGHT_WIDTH + 4);
        line(pose, lines, x, y - PLUS, z, x, y + PLUS, z, SHADOW, 200, HIGHLIGHT_WIDTH + 4);
        line(pose, lines, x - ex, y, z - ez, x + ex, y, z + ez, GHOST, 255, HIGHLIGHT_WIDTH);
        line(pose, lines, x, y - PLUS, z, x, y + PLUS, z, GHOST, 255, HIGHLIGHT_WIDTH);
    }

    private static void box(
            final PoseStack.Pose pose,
            final VertexConsumer lines,
            final float x1,
            final float y1,
            final float z1,
            final float x2,
            final float y2,
            final float z2,
            final int rgb,
            final int alpha,
            final float width) {
        for (final float y : new float[] {y1, y2}) {
            line(pose, lines, x1, y, z1, x2, y, z1, rgb, alpha, width);
            line(pose, lines, x2, y, z1, x2, y, z2, rgb, alpha, width);
            line(pose, lines, x2, y, z2, x1, y, z2, rgb, alpha, width);
            line(pose, lines, x1, y, z2, x1, y, z1, rgb, alpha, width);
        }
        line(pose, lines, x1, y1, z1, x1, y2, z1, rgb, alpha, width);
        line(pose, lines, x2, y1, z1, x2, y2, z1, rgb, alpha, width);
        line(pose, lines, x2, y1, z2, x2, y2, z2, rgb, alpha, width);
        line(pose, lines, x1, y1, z2, x1, y2, z2, rgb, alpha, width);
    }

    private static void line(
            final PoseStack.Pose pose,
            final VertexConsumer lines,
            final float x1,
            final float y1,
            final float z1,
            final float x2,
            final float y2,
            final float z2,
            final int rgb,
            final int alpha,
            final float width) {
        final float dx = x2 - x1;
        final float dy = y2 - y1;
        final float dz = z2 - z1;
        final float length = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        final float nx = length > 0 ? dx / length : 0;
        final float ny = length > 0 ? dy / length : 1;
        final float nz = length > 0 ? dz / length : 0;
        final int r = rgb >> 16 & 0xFF;
        final int g = rgb >> 8 & 0xFF;
        final int b = rgb & 0xFF;
        lines.addVertex(pose, x1, y1, z1)
                .setColor(r, g, b, alpha)
                .setNormal(pose, nx, ny, nz)
                .setLineWidth(width);
        lines.addVertex(pose, x2, y2, z2)
                .setColor(r, g, b, alpha)
                .setNormal(pose, nx, ny, nz)
                .setLineWidth(width);
    }

    private static void quad(
            final Matrix4f matrix,
            final VertexConsumer faces,
            final float x1,
            final float y1,
            final float z1,
            final float x2,
            final float y2,
            final float z2,
            final float x3,
            final float y3,
            final float z3,
            final float x4,
            final float y4,
            final float z4,
            final int rgb,
            final int alpha) {
        final int r = rgb >> 16 & 0xFF;
        final int g = rgb >> 8 & 0xFF;
        final int b = rgb & 0xFF;
        faces.addVertex(matrix, x1, y1, z1).setColor(r, g, b, alpha);
        faces.addVertex(matrix, x2, y2, z2).setColor(r, g, b, alpha);
        faces.addVertex(matrix, x3, y3, z3).setColor(r, g, b, alpha);
        faces.addVertex(matrix, x4, y4, z4).setColor(r, g, b, alpha);
    }
}
