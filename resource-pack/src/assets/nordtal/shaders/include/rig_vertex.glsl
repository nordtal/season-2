#include <nordtal:rig.glsl>

layout(location = 8) flat out int rigCode;
layout(location = 9) out vec3 rigViewPos;
layout(location = 10) out vec3 rigViewNormal;

// Decodes the lightmap candidate and passes view position and normal for winding confirmation in the fragment shader.
void rigInit(vec3 position, vec3 normal, ivec2 uv2, mat4 modelView) {
    rigCode = -1;
    rigViewPos = (modelView * vec4(position, 1.0)).xyz;
    rigViewNormal = mat3(modelView) * normal;
    if ((uv2.x & 15) != 0 || (uv2.y & 15) != 0) {
        return;
    }
    int block = (uv2.x >> 4) - RIG_BLOCK_BASE;
    int sky = (uv2.y >> 4) - RIG_SKY_BASE;
    if (block < 0 || sky < 0 || sky >= RIG_SKY_SPAN) {
        return;
    }
    int code = block * RIG_SKY_SPAN + sky;
    if (code >= RIG_COUNT) {
        return;
    }
    rigCode = code;
}
