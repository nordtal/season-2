#include <nordtal:rig.glsl>

layout(location = 8) flat out int rigCode;
layout(location = 9) out float rigHidden;

// A parent part wins over its child where both lie in one plane: the child is drawn a hair further away.
const float RIG_LEVEL[21] = float[21](2.0, 2.0, 3.0, 3.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0, 4.0, 4.0,
    1.5, 1.5, 1.0, 0.0, 0.0);

// The vertex without its marker offset. Sets rigCode, -1 for a vertex that is no rig segment.
vec3 rigPosition(vec3 position, out float depthScale) {
    rigCode = -1;
    rigHidden = 0.0;
    depthScale = 1.0;
    if (position.y > -RIG_BELOW) {
        return position;
    }
    float middle = float(RIG_GRID - 1) * 0.5;
    float b = clamp(floor(position.x / RIG_STEP + middle + 0.5), 0.0, float(RIG_GRID - 1));
    float c = clamp(floor(position.z / RIG_STEP + middle + 0.5), 0.0, float(RIG_GRID - 1));
    rigCode = int(b) * RIG_GRID + int(c);
    vec3 place = position - vec3((b - middle) * RIG_STEP, -(RIG_BASE + mod(b + c, 2.0) * RIG_RISE), (c - middle) * RIG_STEP);
    // A vertex read as a neighbour cell fails here: that cell lies RIG_RISE higher or lower.
    vec3 away = abs(place);
    if (max(away.x, max(away.y, away.z)) > RIG_REACH || rigCode >= RIG_COUNT) {
        rigHidden = 1.0;
    }
    int kind;
    float top;
    float bottom;
    rigDecode(rigCode, kind, top, bottom);
    // One level is 0.0005 block plus a share of the distance, so the order holds close to the camera and far from it.
    depthScale = 1.0 + RIG_LEVEL[min(kind, 20)] * (0.0002 + 0.0005 / max(length(place), 0.05));
    return place;
}
