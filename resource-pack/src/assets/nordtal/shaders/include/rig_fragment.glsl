#include <nordtal:rig.glsl>

layout(location = 8) flat in int rigCode;
layout(location = 9) in vec3 rigViewPos;
layout(location = 10) in vec3 rigViewNormal;

// A rig texel below this alpha shows nothing, as in the pipelines that draw player heads.
const float RIG_CUTOUT = 0.1;
// The clear value of improved transparency's depth bounds. Its blending keeps the larger value, so a fragment that
// writes this leaves every bound as it is.
const vec4 RIG_NO_BOUNDS = vec4(-3.4028235e38, 0.0, 0.0, 0.0);

vec4 rigTexel(sampler2D skin, vec2 pixel) {
    ivec2 size = textureSize(skin, 0);
    return texelFetch(skin, clamp(ivec2(floor(pixel * vec2(size) / 64.0)), ivec2(0), size - 1), 0);
}

// The colour of a rig segment, with alpha 0 where the segment shows nothing or lies past a joint's mitre plane.
vec4 rigColor(sampler2D skin, vec2 uv) {
    int kind;
    float top;
    float bottom;
    vec2 topSlope;
    vec2 botSlope;
    rigDecode(rigCode, kind, top, bottom, topSlope, botSlope);
    vec2 p = uv * 64.0;
    bool hat = p.x >= 32.0;
    vec2 q = vec2(hat ? p.x - 32.0 : p.x, p.y);
    int face = q.y < 8.0 ? (q.x < 16.0 ? 4 : 5) : int(clamp(floor(q.x / 8.0), 0.0, 3.0));
    vec2 f = clamp(fract(q / 8.0), 0.0, 0.9999);
    // Undo the X mirror of nordtal:rig/segment so left/right faces and horizontal UVs match an unmirrored figure.
    if (face == 0) {
        face = 2;
    } else if (face == 2) {
        face = 0;
    }
    f.x = 1.0 - f.x;

    if (kind >= 17) {
        if (hat != (kind == 18)) {
            return vec4(0.0);
        }
        vec2 headOrigin = vec2(hat ? 32.0 : 0.0, 0.0);
        vec2 headAt = face == 4 ? vec2(8.0 + f.x * 8.0, f.y * 8.0)
            : face == 5 ? vec2(16.0 + f.x * 8.0, f.y * 8.0)
            : vec2(float(face) * 8.0 + f.x * 8.0, 8.0 + f.y * 8.0);
        return rigTexel(skin, headOrigin + headAt);
    }
    if (hat) {
        return vec4(0.0);
    }
    if (kind == 16) {
        return rigTexel(skin, vec2(18.0, 2.0) + f * 4.0);
    }
    // A mitred end lies inside the neighbour box; a tucked end with zero slope keeps its cap closed.
    bool topMitre = top > 0.0 && (abs(topSlope.x) > 0.0001 || abs(topSlope.y) > 0.0001);
    bool botMitre = bottom > 0.0 && (abs(botSlope.x) > 0.0001 || abs(botSlope.y) > 0.0001);
    if ((face == 4 && topMitre) || (face == 5 && botMitre)) {
        return vec4(0.0);
    }

    vec2 inner = vec2(0.0, 16.0);
    vec2 outer = vec2(0.0, 32.0);
    vec3 box = vec3(4.0, 12.0, 4.0);
    vec2 rows = vec2(0.0, 6.0);
    if (kind <= 3 || kind == 14 || kind == 15) {
        if (kind % 2 == 1) {
            inner = vec2(16.0, 48.0);
            outer = vec2(0.0, 48.0);
        }
        rows = kind <= 1 ? vec2(0.0, 6.0) : kind <= 3 ? vec2(6.0, 10.0) : vec2(10.0, 12.0);
    } else if (kind == 4 || kind == 5) {
        inner = vec2(16.0, 16.0);
        outer = vec2(16.0, 32.0);
        box = vec3(8.0, 12.0, 4.0);
        rows = kind == 4 ? vec2(0.0, 8.0) : vec2(8.0, 12.0);
    } else {
        bool left = kind % 2 == 1;
        inner = left ? vec2(32.0, 48.0) : vec2(40.0, 16.0);
        outer = left ? vec2(48.0, 48.0) : vec2(40.0, 32.0);
        bool slim = kind == 8 || kind == 9 || kind == 12 || kind == 13;
        box.x = slim ? 3.0 : 4.0;
        rows = kind <= 9 ? vec2(0.0, 6.0) : vec2(6.0, 12.0);
    }

    // Reconstruct part-local (x, z) in skin pixels and clip fragments past the joint's bisector plane.
    vec2 xz;
    if (face == 0) {
        xz = vec2(-box.x * 0.5, (f.x - 0.5) * box.z);
    } else if (face == 1) {
        xz = vec2((f.x - 0.5) * box.x, box.z * 0.5);
    } else if (face == 2) {
        xz = vec2(box.x * 0.5, (0.5 - f.x) * box.z);
    } else if (face == 3) {
        xz = vec2((0.5 - f.x) * box.x, -box.z * 0.5);
    } else if (face == 4) {
        xz = vec2((f.x - 0.5) * box.x, (f.y - 0.5) * box.z);
    } else {
        xz = vec2((f.x - 0.5) * box.x, (0.5 - f.y) * box.z);
    }
    float rawRow = face == 4 ? rows.x - top
        : face == 5 ? rows.y + bottom
        : rows.x - top + f.y * (rows.y - rows.x + top + bottom);
    if (topMitre && rawRow < rows.x + dot(topSlope, xz) - 0.02) {
        return vec4(0.0);
    }
    if (botMitre && rawRow > rows.y + dot(botSlope, xz) + 0.02) {
        return vec4(0.0);
    }

    float row = clamp(rawRow, 0.0, box.y - 0.001);
    vec2 at;
    if (face == 0) {
        at = vec2(f.x * box.z, box.z + row);
    } else if (face == 1) {
        at = vec2(box.z + f.x * box.x, box.z + row);
    } else if (face == 2) {
        at = vec2(box.z + box.x + f.x * box.z, box.z + row);
    } else if (face == 3) {
        at = vec2(2.0 * box.z + box.x + f.x * box.x, box.z + row);
    } else if (face == 4) {
        at = rows.x <= 0.0
            ? vec2(box.z + f.x * box.x, f.y * box.z)
            : vec2(box.z + f.x * box.x, box.z + rows.x);
    } else {
        at = rows.y >= box.y
            ? vec2(box.z + box.x + f.x * box.x, f.y * box.z)
            : vec2(box.z + f.x * box.x, box.z + rows.y - 1.0);
    }
    vec4 over = rigTexel(skin, outer + at);
    if (over.a >= 0.5) {
        return vec4(over.rgb, 1.0);
    }
    return vec4(rigTexel(skin, inner + at).rgb, 1.0);
}
