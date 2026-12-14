// Adapted from Ducula's RegionRenderer, PolygonRender, AbstractShapeRender and RegionLabels, see NOTICE.
package eu.nordtal.season.bridgemod.area;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import eu.nordtal.season.bridgemod.area.AreaPolygon.Corner;
import eu.nordtal.season.bridgemod.area.AreaTargeting.CornerTarget;
import eu.nordtal.season.bridgemod.area.AreaTargeting.EdgeTarget;
import eu.nordtal.season.bridgemod.area.AreaTargeting.FaceTarget;
import eu.nordtal.season.bridgemod.area.AreaTargeting.Target;
import java.util.List;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;

/**
 * Draws the editor's polygons into the world.
 * Edges are lines, and walls and the bottom and top of an area with heights are translucent faces. The hovered or
 * grabbed part is highlighted. A flat polygon gets light walls only.
 */
final class AreaRenderer {

    private static final int AREA = 0x3FA9F5;
    private static final int FLAT = 0xE8F4FF;
    private static final int CROSSING = 0xFF3B30;
    private static final int HOVER = 0xFFD60A;
    private static final int GRABBED = 0x34C759;
    private static final int GHOST = 0xFFFFFF;
    private static final int LINE_ALPHA = 230;
    private static final int AREA_FACE_ALPHA = 60;
    private static final int FLAT_FACE_ALPHA = 34;
    private static final int HIGHLIGHT_FACE_ALPHA = 90;
    private static final float LINE_WIDTH = 2.0f;
    private static final float HIGHLIGHT_WIDTH = 4.0f;
    private static final float MARKER = 0.18f;
    private static final float PLUS = 0.45f;
    private static final double LABEL_ABOVE = 0.6;
    private static final double LABEL_DISTANCE = 96;

    private AreaRenderer() {}

    /** Submits every polygon of {@code editor} for this frame, seen from {@code camera}. */
    static void submit(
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
                faces(pose.pose(), faces, polygons.get(p), base(editor, p));
            }
            highlightFaces(pose.pose(), faces, polygons, hover, face);
        });
        for (final AreaPolygon polygon : polygons) {
            final Vec3 anchor = labelAnchor(polygon);
            if (anchor.distanceToSqr(at) <= LABEL_DISTANCE * LABEL_DISTANCE) {
                collector.submitNameTag(
                        poseStack,
                        anchor,
                        0,
                        Component.literal(polygon.label()),
                        true,
                        LightCoordsUtil.FULL_BRIGHT,
                        camera);
            }
        }
        poseStack.popPose();
    }

    private static int base(final AreaEditor editor, final int index) {
        if (editor.crosses(index)) {
            return CROSSING;
        }
        return editor.polygons().get(index).heights() ? AREA : FLAT;
    }

    private static Vec3 labelAnchor(final AreaPolygon polygon) {
        double x = 0;
        double z = 0;
        for (final Corner corner : polygon.corners()) {
            x += corner.x() + 0.5;
            z += corner.z() + 0.5;
        }
        final int n = Math.max(1, polygon.corners().size());
        return new Vec3(x / n, AreaTargeting.wallTop(polygon) + LABEL_ABOVE, z / n);
    }

    private static void outline(
            final PoseStack.Pose pose,
            final VertexConsumer lines,
            final AreaPolygon polygon,
            final int rgb,
            final double eyeY) {
        final List<PolygonFootprint.Point> outline = PolygonFootprint.outline(polygon.corners());
        final float y1 = (float) AreaTargeting.wallBottom(polygon);
        final float y2 = (float) AreaTargeting.wallTop(polygon);
        final float marked = (float) Math.clamp(eyeY, y1, y2);
        final int points = outline.size();
        for (int i = 0; i < points; i++) {
            final PolygonFootprint.Point a = outline.get(i);
            final PolygonFootprint.Point b = outline.get((i + 1) % points);
            line(pose, lines, a.x(), y1, a.z(), b.x(), y1, b.z(), rgb, LINE_ALPHA, LINE_WIDTH);
            line(pose, lines, a.x(), y2, a.z(), b.x(), y2, b.z(), rgb, LINE_ALPHA, LINE_WIDTH);
            line(pose, lines, a.x(), y1, a.z(), a.x(), y2, a.z(), rgb, LINE_ALPHA, LINE_WIDTH);
            if (!polygon.heights()) {
                // A tall flat wall shows its corners at eye height too, where the player aims.
                line(pose, lines, a.x(), marked, a.z(), b.x(), marked, b.z(), rgb, LINE_ALPHA / 2, LINE_WIDTH);
            }
        }
        for (final Corner corner : polygon.corners()) {
            final float x = corner.x() + 0.5f;
            final float z = corner.z() + 0.5f;
            box(pose, lines, x - MARKER, y1, z - MARKER, x + MARKER, y1 + 2 * MARKER, z + MARKER, rgb, LINE_WIDTH);
            box(pose, lines, x - MARKER, y2 - 2 * MARKER, z - MARKER, x + MARKER, y2, z + MARKER, rgb, LINE_WIDTH);
            if (!polygon.heights()) {
                box(
                        pose,
                        lines,
                        x - MARKER,
                        marked - MARKER,
                        z - MARKER,
                        x + MARKER,
                        marked + MARKER,
                        z + MARKER,
                        rgb,
                        LINE_WIDTH);
            }
        }
    }

    private static void faces(
            final Matrix4f matrix, final VertexConsumer faces, final AreaPolygon polygon, final int rgb) {
        final List<PolygonFootprint.Point> outline = PolygonFootprint.outline(polygon.corners());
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
            cap(matrix, faces, outline, y1, rgb, alpha, false);
            cap(matrix, faces, outline, y2, rgb, alpha, true);
        }
    }

    private static void cap(
            final Matrix4f matrix,
            final VertexConsumer faces,
            final List<PolygonFootprint.Point> outline,
            final float y,
            final int rgb,
            final int alpha,
            final boolean top) {
        for (final int[] triangle : PolygonFootprint.triangulate(outline)) {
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
                final float y = (float) edge.point().y;
                line(
                        pose,
                        lines,
                        from.x() + 0.5f,
                        y,
                        from.z() + 0.5f,
                        to.x() + 0.5f,
                        y,
                        to.z() + 0.5f,
                        HOVER,
                        255,
                        HIGHLIGHT_WIDTH);
                plus(pose, lines, edge.point(), to.x() - from.x(), to.z() - from.z());
                column(pose, lines, polygon, edge.ghost(), GHOST);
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
            final @Nullable FaceTarget face) {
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
        final List<PolygonFootprint.Point> outline = PolygonFootprint.outline(polygon.corners());
        final float y = (float) (top ? AreaTargeting.wallTop(polygon) : AreaTargeting.wallBottom(polygon));
        cap(matrix, faces, outline, y, rgb, HIGHLIGHT_FACE_ALPHA, top);
    }

    private static void capOutline(
            final PoseStack.Pose pose,
            final VertexConsumer lines,
            final AreaPolygon polygon,
            final boolean top,
            final int rgb) {
        final List<PolygonFootprint.Point> outline = PolygonFootprint.outline(polygon.corners());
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
        box(
                pose,
                lines,
                corner.x(),
                (float) AreaTargeting.wallBottom(polygon),
                corner.z(),
                corner.x() + 1,
                (float) AreaTargeting.wallTop(polygon),
                corner.z() + 1,
                rgb,
                HIGHLIGHT_WIDTH);
    }

    /** Draws the plus of an inserted corner at {@code at}, upright and along the edge. */
    private static void plus(
            final PoseStack.Pose pose, final VertexConsumer lines, final Vec3 at, final double dx, final double dz) {
        final double length = Math.max(1e-9, Math.hypot(dx, dz));
        final float ex = (float) (dx / length * PLUS);
        final float ez = (float) (dz / length * PLUS);
        final float x = (float) at.x;
        final float y = (float) at.y;
        final float z = (float) at.z;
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
            final float width) {
        for (final float y : new float[] {y1, y2}) {
            line(pose, lines, x1, y, z1, x2, y, z1, rgb, LINE_ALPHA, width);
            line(pose, lines, x2, y, z1, x2, y, z2, rgb, LINE_ALPHA, width);
            line(pose, lines, x2, y, z2, x1, y, z2, rgb, LINE_ALPHA, width);
            line(pose, lines, x1, y, z2, x1, y, z1, rgb, LINE_ALPHA, width);
        }
        line(pose, lines, x1, y1, z1, x1, y2, z1, rgb, LINE_ALPHA, width);
        line(pose, lines, x2, y1, z1, x2, y2, z1, rgb, LINE_ALPHA, width);
        line(pose, lines, x2, y1, z2, x2, y2, z2, rgb, LINE_ALPHA, width);
        line(pose, lines, x1, y1, z2, x1, y2, z2, rgb, LINE_ALPHA, width);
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
