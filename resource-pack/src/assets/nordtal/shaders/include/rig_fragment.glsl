#include <nordtal:rig.glsl>

layout(location = 8) flat in int rigCode;
layout(location = 9) in float rigHidden;

// A rig texel below this alpha shows nothing, as in the pipelines that draw player heads.
const float RIG_CUTOUT = 0.1;
// The clear value of improved transparency's depth bounds. Its blending keeps the larger value, so a fragment that
// writes this leaves every bound as it is.
const vec4 RIG_NO_BOUNDS = vec4(-3.4028235e38, 0.0, 0.0, 0.0);

vec4 rigTexel(sampler2D skin, vec2 pixel) {
    ivec2 size = textureSize(skin, 0);
    return texelFetch(skin, clamp(ivec2(floor(pixel * vec2(size) / 64.0)), ivec2(0), size - 1), 0);
}

// The colour of a rig segment, with alpha 0 where the segment shows nothing. uv is the head's own texture coordinate:
// it names the face and the place on it, and the segment's kind names the skin box that face shows. The outer skin
// layer is drawn onto the inner one.
vec4 rigColor(sampler2D skin, vec2 uv) {
    // Any hidden corner hides the whole triangle: its other corners can lie anywhere.
    if (rigHidden > 0.0) {
        return vec4(0.0);
    }
    int kind;
    float top;
    float bottom;
    rigDecode(rigCode, kind, top, bottom);
    vec2 p = uv * 64.0;
    bool hat = p.x >= 32.0;
    if (kind >= 19) {
        if (hat != (kind == 20)) {
            return vec4(0.0);
        }
        return texture(skin, uv);
    }
    if (hat) {
        return vec4(0.0);
    }
    int face = p.y < 8.0 ? (p.x < 16.0 ? 4 : 5) : int(clamp(floor(p.x / 8.0), 0.0, 3.0));
    vec2 f = clamp(fract(p / 8.0), 0.0, 0.9999);
    if (kind == 18) {
        return rigTexel(skin, vec2(18.0, 2.0) + f * 4.0);
    }
    // An end that runs past a bend lies in the neighbour box. Its cap would stand a hair above the neighbour's face,
    // which the vertex shader draws further away, and show as dark single pixels along the bend.
    if ((face == 4 && top > 0.0) || (face == 5 && bottom > 0.0)) {
        return vec4(0.0);
    }

    vec2 inner = vec2(0.0, 16.0);
    vec2 outer = vec2(0.0, 32.0);
    vec3 box = vec3(4.0, 12.0, 4.0);
    vec2 rows = vec2(0.0, 6.0);
    vec2 columns = vec2(0.0, 4.0);
    bool left = false;
    if (kind <= 3 || kind == 14 || kind == 15) {
        left = kind % 2 == 1;
        if (left) {
            inner = vec2(16.0, 48.0);
            outer = vec2(0.0, 48.0);
        }
        rows = kind <= 1 ? vec2(0.0, 6.0) : kind <= 3 ? vec2(6.0, 10.0) : vec2(10.0, 12.0);
    } else if (kind == 4 || kind == 5 || kind == 16 || kind == 17) {
        inner = vec2(16.0, 16.0);
        outer = vec2(16.0, 32.0);
        box = vec3(8.0, 12.0, 4.0);
        columns = kind == 16 ? vec2(0.0, 4.0) : kind == 17 ? vec2(4.0, 8.0) : vec2(0.0, 8.0);
        rows = kind == 4 ? vec2(0.0, 8.0) : kind == 5 ? vec2(8.0, 12.0) : vec2(11.0, 12.0);
    } else {
        left = kind % 2 == 1;
        inner = left ? vec2(32.0, 48.0) : vec2(40.0, 16.0);
        outer = left ? vec2(48.0, 48.0) : vec2(40.0, 32.0);
        bool slim = kind == 8 || kind == 9 || kind == 12 || kind == 13;
        box.x = slim ? 3.0 : 4.0;
        columns = vec2(0.0, box.x);
        rows = kind <= 9 ? vec2(0.0, 6.0) : vec2(6.0, 12.0);
    }

    float width = columns.y - columns.x;
    float row = clamp(rows.x - top + f.y * (rows.y - rows.x + top + bottom), 0.0, box.y - 0.001);
    vec2 at;
    if (face == 0) {
        at = vec2(f.x * box.z, box.z + row);
    } else if (face == 1) {
        at = vec2(box.z + columns.x + f.x * width, box.z + row);
    } else if (face == 2) {
        at = vec2(box.z + box.x + f.x * box.z, box.z + row);
    } else if (face == 3) {
        at = vec2(2.0 * box.z + 2.0 * box.x - columns.y + f.x * width, box.z + row);
    } else if (face == 4) {
        // An end that is not the skin box's own end shows the front's nearest row.
        at = rows.x <= 0.0
            ? vec2(box.z + columns.x + f.x * width, f.y * box.z)
            : vec2(box.z + columns.x + f.x * width, box.z + rows.x);
    } else {
        at = rows.y >= box.y
            ? vec2(box.z + box.x + columns.x + f.x * width, f.y * box.z)
            : vec2(box.z + columns.x + f.x * width, box.z + rows.y - 1.0);
    }
    vec4 over = rigTexel(skin, outer + at);
    if (over.a >= 0.5) {
        return vec4(over.rgb, 1.0);
    }
    return vec4(rigTexel(skin, inner + at).rgb, 1.0);
}
