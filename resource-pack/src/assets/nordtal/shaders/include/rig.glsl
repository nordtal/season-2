// A rig segment is a mirrored player head whose display brightness carries a row of RIG_PART and RIG_SLOPE.
// The mirrored item model flips triangle winding while keeping outward normals, so ordinary entities never confirm.
#include <nordtal:rig_table.glsl>

// The segment's kind, how far its box runs past its top and bottom joints, and its mitre plane slopes in skin pixels.
void rigDecode(int code, out int kind, out float top, out float bottom, out vec2 topSlope, out vec2 botSlope) {
    int idx = clamp(code, 0, RIG_COUNT - 1);
    ivec3 part = RIG_PART[idx];
    vec4 slope = RIG_SLOPE[idx];
    kind = part.x;
    top = float(part.y) * 0.25;
    bottom = float(part.z) * 0.25;
    topSlope = slope.xy;
    botSlope = slope.zw;
}
