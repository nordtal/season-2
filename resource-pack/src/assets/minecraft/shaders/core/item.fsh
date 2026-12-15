#version 330
#extension GL_ARB_separate_shader_objects : require

// Vanilla 26.3 core/item.fsh plus the Nordtal border wall.
// A fragment whose sprite carries a marker colour is drawn as that wall's field using its 128x128
// lookup tile in Sampler0; every other fragment takes the vanilla path, unchanged. Every Nordtal line
// is marked "nordtal".

#include <minecraft:globals.glsl> // nordtal: always, for GameTime and ScreenSize (vanilla includes it for GLINT only)
#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:oit.glsl>
#include <nordtal:wall_marker.glsl> // nordtal

uniform sampler2D Sampler0;

#ifdef GLINT
uniform sampler2D GlintSampler;
#endif

#ifndef OIT_ALPHA_ONLY
layout(location = 0) in float sphericalVertexDistance;
layout(location = 1) in float cylindricalVertexDistance;
#endif
layout(location = 2) in vec4 vertexColor;
#ifndef OIT_ALPHA_ONLY
layout(location = 3) in vec4 lightMapColor;
layout(location = 4) in vec4 overlayColor;
#endif
layout(location = 5) in vec2 texCoord0;
#ifdef GLINT
layout(location = 6) in vec2 texCoordGlint;
#endif
layout(location = 7) in vec4 wallCoord;      // nordtal, from item.vsh
layout(location = 8) in vec3 wallView;       // nordtal, from item.vsh
layout(location = 9) in vec2 wallGround;     // nordtal, from item.vsh
layout(location = 10) in vec3 wallSpan;      // nordtal, from item.vsh
layout(location = 11) flat in ivec3 wallMeta;     // nordtal, from item.vsh: look ID, flags, seam deltas, bottom and LUT origin
layout(location = 12) in float wallLocalX;        // nordtal, from item.vsh: signed world tangent offset for dynamic stubs

#ifndef OIT_ALPHA_ONLY
layout(location = 0) out vec4 fragColor;
#endif

// BEGIN nordtal wall field

const float WALL_EYE = 1.62;                // blocks from the feet up to the camera, for a player standing
const float WALL_ABOVE = 14.0;              // blocks: Nether and End band upper end above the ground
const float WALL_OVERWORLD_ABOVE = 18.0;    // blocks: Overworld aurora curtain (12.0) plus soft snowfall room (6.0)
const float WALL_BELOW = 8.0;               // blocks below ground in Overworld and Nether
const float WALL_END_BELOW = 16.0;          // blocks below ground or void anchor in the End
const float WALL_ROOM = 4.0;                // blocks at the band's upper end where only embers or motes are
const float WALL_OVERWORLD_ROOM = 6.0;      // blocks above the Overworld curtain where only falling snow is
const float WALL_TOP = 6.0;                 // blocks over which the Overworld aurora fades in below its upper end
const float WALL_SNOW_IN = 3.5;             // blocks over which Nether embers and End motes fade in
const float WALL_OVERWORLD_SNOW_IN = 5.5;   // blocks over which Overworld snowfall fades in softly
const float WALL_SNOW_OUT = 1.0;            // blocks above the band's lower end where a flake starts to go
const float WALL_FADE_START = 0.56;         // fraction of fadeEnd where the horizontal dissolve begins
const float WALL_FADE_END = 122.0;          // base horizontal reach before organic wisp modulation (+/- 14 blocks)
const float WALL_PALE_START = 20.0;         // blocks from the camera where the wall starts to soften
const float WALL_PALE_END = 76.0;           // and where it settles before the outer dissolve
const float WALL_PALE = 0.86;               // how much of its strength the wall keeps through middle and far distance
const float WALL_NEAR_START = 1.5;          // closer than this the wall shows its full strength
const float WALL_NEAR_END = 6.0;            // farther than this it shows its normal one

// 128x128 tile lookup in Sampler0: R = white noise, G = smooth value noise #1, B = smooth value noise #2.
// Alpha holds the panel-end marker (1/255 or 2/255) and is never read as noise.
vec3 wallLut(ivec2 p) {
    return texelFetch(Sampler0, wallMeta.yz + (p & ivec2(WALL_LUT_SIZE - 1)), 0).rgb;
}

// Bilinear lookup into the 128x128 LUT tile so drifting noise scrolls smoothly instead of stepping per LUT texel.
vec3 wallLutSmooth(vec2 p) {
    vec2 f = floor(p);
    vec2 w = p - f;
    ivec2 i0 = ivec2(f);
    ivec2 i1 = i0 + 1;
    ivec2 m = ivec2(WALL_LUT_SIZE - 1);
    ivec2 o = wallMeta.yz;
    vec3 c00 = texelFetch(Sampler0, o + (i0 & m), 0).rgb;
    vec3 c10 = texelFetch(Sampler0, o + (ivec2(i1.x, i0.y) & m), 0).rgb;
    vec3 c01 = texelFetch(Sampler0, o + (ivec2(i0.x, i1.y) & m), 0).rgb;
    vec3 c11 = texelFetch(Sampler0, o + (i1 & m), 0).rgb;
    return mix(mix(c00, c10, w.x), mix(c01, c11, w.x), w.y);
}

// Distance-faded two-octave body mottling via two LUT fetches (G and B hold 8-texel-per-cell smooth noise).
float wallBlobs(float away, vec2 fineAt, vec2 broadAt) {
    float broadW = 1.0 - smoothstep(42.0, 74.0, away);
    if (broadW <= 0.005) {
        return 0.5;
    }
    float fineW = 1.0 - smoothstep(20.0, 42.0, away);
    float b1 = fineW > 0.005 ? mix(0.5, wallLutSmooth(fineAt + vec2(13.0, 29.0)).g, fineW) : 0.5;
    float b2 = wallLutSmooth(broadAt + vec2(71.0, 43.0)).b;
    return mix(0.5, 0.55 * b1 + 0.45 * b2, broadW);
}

// Smoothly interpolates tone across the three middle body shades so drifting noise never snaps between steps.
vec4 wallToneShade(vec4 shade[5], float tone) {
    float t = clamp(tone, 0.0, 1.0) * 2.0;
    return t < 1.0 ? mix(shade[1], shade[2], t) : mix(shade[2], shade[3], t - 1.0);
}

// 0 at a, 1 at b, with no slope and no bend at either end: the softest way in and out.
float wallEase(float a, float b, float x) {
    float t = clamp((x - a) / (b - a), 0.0, 1.0);
    return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
}

// Modulates the outer fade distance organically (+/- 14 blocks) so the far boundary dissolves without a straight line.
float wallWispFadeEnd(vec2 xy) {
    float w1 = wallLutSmooth(vec2(xy.x * 0.14 + 19.0, xy.y * 0.11 + 37.0)).g - 0.5;
    float w2 = wallLutSmooth(vec2(xy.x * 0.37 + 73.0, xy.y * 0.27 + 11.0)).b - 0.5;
    return WALL_FADE_END + w1 * 18.0 + w2 * 10.0;
}

// How much of a flake shows at this depth below the band's upper end.
float wallSnowShows(float fromTop, float fromBottom, float snowIn) {
    return wallEase(0.0, snowIn, fromTop) * wallEase(0.0, WALL_SNOW_OUT, fromBottom);
}

// How many screen pixels one texel (a sixteenth of a block) covers, x: along the wall, y: upwards.
vec2 wallTexelSize(vec3 view) {
    float focal = 0.7 * max(ScreenSize.y, 720.0);
    return focal / (16.0 * max(dot(view, view), 0.0001)) * vec2(length(view.yz), length(view.xz));
}

// The snowflake sprites, pixel art, all small: 1 or 3 texels square, vertically symmetric.
//   0 a dot (1 texel)    1 a flake (4 texels)    2 the same with its middle closed (5 texels)
const uint WALL_SPRITE[3] = uint[3](0x01u, 0x0502u, 0x0702u);
const int WALL_SPRITE_SIZE[3] = int[3](1, 3, 3);

float wallSprite(int kind, ivec2 p) {
    int size = WALL_SPRITE_SIZE[kind];
    if (p.x < 0 || p.y < 0 || p.x >= size || p.y >= size) {
        return 0.0;
    }
    return float((WALL_SPRITE[kind] >> uint(min(p.y, size - 1 - p.y) * 8 + p.x)) & 1u);
}

// The flakes of one lane of a layer using 1 LUT fetch per lane (speed/drift/phase) and 1 LUT fetch per
// cell (placement/shape), preserving independent per-lane snowfall speeds and organic variation.
float wallLane(float across, float height, float laneAt, float gameTime, float lane, float cell, float share, int kind, float pace, int seed) {
    int li = int(laneAt);
    vec3 laneRnd = wallLut(ivec2(li * 17 + seed * 29, (li >> 7) * 31 + seed * 13));
    float gFall = clamp((laneRnd.g - 0.5) * 5.0, -1.5, 1.5);
    float gDrift = (laneRnd.b - 0.5) * 5.0;
    float loops = max(1.0, floor((3000.0 + 1536.0 * gFall) * pace / cell + 0.5));
    float lanes = floor(3840.0 * gDrift * pace / lane + 0.5);
    float fallen = gameTime * loops * cell + laneRnd.r * cell;
    float drifted = gameTime * lanes * lane + fract(laneRnd.r * 16.0) * lane;
    float y = height + fallen;
    float cellAt = floor(y / cell);
    int ci = int(cellAt - loops * floor(cellAt / loops));
    vec3 cellRnd = wallLut(ivec2(li * 23 + ci * 13 + seed * 37, ci * 19 + (li >> 5) * 11 + seed * 43));
    if (cellRnd.r >= share) {
        return 0.0;
    }
    float u = cellRnd.r / share;
    int pick = kind;
    if (kind == 1 && fract(u * 7.0) < 0.333) {
        pick = 1 + (int(floor(gameTime * 1800.0 + fract(u * 23.0))) & 1);
    }
    int size = WALL_SPRITE_SIZE[pick];
    float left = fract(cellRnd.g * 3.7 + u) * lane + drifted;
    left -= lane * floor(left / lane);
    float low = 1.0 + floor(fract(cellRnd.b * 3.7 + u * 2.3) * (cell - float(size) - 1.0));
    return wallSprite(pick, ivec2(floor(vec2(across - laneAt * lane - left, y - cellAt * cell - low))));
}

// One layer of falling flakes, in texels (sixteenths of a block), moving as vanilla's snowfall does.
float wallFlakes(vec2 texel, float gameTime, float lane, float cell, float share, int kind, float pace, int seed) {
    float across = texel.x + float((seed * 7) & 15);
    float laneAt = floor(across / lane);
    float flakes = wallLane(across, texel.y, laneAt, gameTime, lane, cell, share, kind, pace, seed);
    // A lane gives 0 or 1, so a second lane cannot raise a 1.
    if (kind == 1 && flakes < 1.0 && across - laneAt * lane < 3.0) {
        flakes = max(flakes, wallLane(across, texel.y, laneAt - 1.0, gameTime, lane, cell, share, kind, pace, seed));
    }
    return flakes;
}

// All the snow on the wall: a near layer of 4-texel flakes, then two of single texels.
float wallSnow(vec2 texel, float gameTime, float away) {
    float snow = 0.0;
    float nearW = 1.0 - smoothstep(20.0, 56.0, away);
    if (nearW > 0.005) {
        snow = wallFlakes(texel, gameTime, 16.0, 20.0, 0.40, 1, 1.3, 31) * nearW;
    }
    // A layer adds at most its weight, so it is skipped once the snow already reaches that.
    float midW = 1.0 - smoothstep(16.0, 42.0, away);
    if (midW > 0.005 && snow < midW) {
        snow = max(snow, wallFlakes(texel, gameTime, 16.0, 9.0, 0.46, 0, 0.95, 32) * midW);
    }
    float farW = 1.0 - smoothstep(10.0, 28.0, away);
    if (farW > 0.005 && snow < 0.5 * farW) {
        snow = max(snow, 0.5 * wallFlakes(texel, gameTime, 16.0, 8.0, 0.48, 0, 0.65, 33) * farW);
    }
    return snow;
}

// Five shades of the Overworld curtain, darkest first. Middle shades share alpha 0.66 for OIT_TRANSMITTANCE.
const vec4 WALL_SHADE[5] = vec4[5](
    vec4(vec3(30.0, 62.0, 168.0) / 255.0, 0.72),   // #1E3EA8
    vec4(vec3(42.0, 86.0, 200.0) / 255.0, 0.66),   // #2A56C8
    vec4(vec3(64.0, 118.0, 228.0) / 255.0, 0.66),  // #4076E4
    vec4(vec3(102.0, 158.0, 248.0) / 255.0, 0.66), // #669EF8
    vec4(vec3(156.0, 196.0, 255.0) / 255.0, 0.72)  // #9CC4FF
);
const vec3 WALL_LIGHT = vec3(208.0, 226.0, 255.0) / 255.0;  // #D0E2FF
const vec3 WALL_SPARK = vec3(232.0, 242.0, 255.0) / 255.0;  // #E8F2FF
const vec3 WALL_FLAKE = vec3(242.0, 247.0, 255.0) / 255.0;  // #F2F7FF

const float WALL_MOTTLE = 1.25;
const float WALL_GRAIN = 0.10;
const float WALL_FOLD_LIFT = 0.36;
const float WALL_RAY_LOW = 0.64;
const float WALL_RAY_HIGH = 0.82;
const float WALL_TOP_HIGH = 0.35;
const float WALL_TOP_LOW = 1.10;
const float WALL_TAIL = 3.40;
const float WALL_BODY_HIGH = 2.20;
const float WALL_BODY_LOW = 3.10;
const float WALL_BODY_LENGTH = 1.20;
const float WALL_BRIGHT = 0.05;
const float WALL_PULSES = 0.10;
const float WALL_PULSE_BODY = 0.75;
const float WALL_FLAKE_ALPHA = 0.80;

float wallHorizontalReach(float away, float fadeEnd) {
    return mix(1.0, WALL_PALE, wallEase(WALL_PALE_START, WALL_PALE_END, away))
         * (1.0 - wallEase(WALL_FADE_START * fadeEnd, fadeEnd, away));
}

// Overworld aurora curtain and falling snowfall.
vec4 wallField(vec4 coord, vec3 view, float fromTop, float fromBottom, float mask, float gameTime) {
    float away = length(coord.zw);
    float fadeEnd = wallWispFadeEnd(coord.xy);
    float reach = wallHorizontalReach(away, fadeEnd) * mask;
    if (reach <= 0.005) {
        return vec4(0.0);
    }

    vec2 texel = coord.xy * 16.0;
    vec2 q = floor(texel);
    ivec2 qi = ivec2(q);
    vec2 size = wallTexelSize(view);
    float detail = smoothstep(0.6, 1.6, min(size.x, size.y));
    float columns = smoothstep(0.6, 1.6, size.x);
    float close = 1.0 - smoothstep(WALL_NEAR_START, WALL_NEAR_END, away);
    float middle = (texel.y - q.y - 0.5) / 16.0 * smoothstep(0.6, 1.6, size.y);

    float depth = clamp(fromTop + middle - WALL_OVERWORLD_ROOM, 0.0, WALL_TOP);
    float bottomFade = wallEase(0.0, 2.0, fromBottom - middle);
    float snowShow = wallSnowShows(fromTop + middle, fromBottom - middle, WALL_OVERWORLD_SNOW_IN);

    float rawSnow = 0.0;
    if (snowShow > 0.005) {
        rawSnow = wallSnow(texel, gameTime, away) * (0.45 + 0.55 * detail);
    }

    // Above the aurora curtain only falling snow can appear.
    if (depth <= 0.001) {
        if (snowShow <= 0.005 || rawSnow <= 0.005) {
            return vec4(0.0);
        }
        float snow = rawSnow * snowShow;
        return vec4(WALL_FLAKE, min(WALL_FLAKE_ALPHA * snow * (1.0 + 0.18 * close), 0.96) * bottomFade * reach);
    }

    float own = 0.5;
    float own2 = 0.5;
    float own3 = 0.5;
    float bright = 0.0;
    if (columns > 0.005) {
        vec3 c0 = wallLut(ivec2(qi.x * 19 + 13, (qi.x >> 7) * 37 + 19));
        own2 = clamp((c0.g - 0.15) / 0.70, 0.0, 1.0);
        bright = (c0.r > 1.0 - WALL_BRIGHT ? 1.0 : 0.0) * columns;
        if (depth < WALL_TOP - 0.001 || away < 44.0) {
            vec3 c1 = wallLut(ivec2(qi.x * 29 + 67, (qi.x >> 7) * 43 + 83));
            own = c1.r;
            own3 = clamp((c1.b - 0.15) / 0.70, 0.0, 1.0);
        }
    }

    float turn = mix(WALL_BODY_HIGH, WALL_BODY_LOW, mix(0.5, own3, columns));
    float solid = wallEase(turn, turn + WALL_BODY_LENGTH, depth);

    // Smooth continuous aurora curtain folds with gradual distance softening and no abrupt cutoff.
    float foldW = 1.0 - smoothstep(48.0, 84.0, away);
    float fold = 0.5;
    #ifdef OIT_TRANSMITTANCE
    bool needFold = solid < 0.995 || depth < WALL_TOP - 0.001;
    #else
    bool needFold = solid < 0.995 || depth < WALL_TOP - 0.001 || foldW > 0.005;
    #endif
    if (needFold) {
        float x = mix(coord.x, (q.x + 0.5) / 16.0, columns * 0.5);
        float fold1 = wallLutSmooth(vec2(x * 2.2 - gameTime * 4608.0, gameTime * 2304.0 + 11.0)).g;
        float fold2W = 1.0 - smoothstep(32.0, 60.0, away);
        float fold2 = fold2W > 0.005
            ? mix(0.5, wallLutSmooth(vec2(x * 5.6 + gameTime * 8960.0, gameTime * 3200.0 + 53.0)).b, fold2W)
            : 0.5;
        float fold3 = columns > 0.005
            ? mix(0.5, wallLutSmooth(vec2(x * 12.0 - gameTime * 24064.0, gameTime * 4608.0 + 97.0)).g, columns * 0.65)
            : 0.5;
        float rawFold = smoothstep(0.22, 0.78, 0.55 * fold1 + 0.33 * fold2 + 0.12 * fold3);
        float crestWeight = 1.0 - wallEase(WALL_TOP - 1.5, WALL_TOP, depth);
        fold = mix(0.5, rawFold, max(foldW, crestWeight));
    }

    vec4 body = vec4(0.0);
    if (solid > 0.005) {
        #ifdef OIT_TRANSMITTANCE
        float bodyA = mix(WALL_SHADE[2].a, WALL_SHADE[4].a, 0.30 * bright);
        body = vec4(0.0, 0.0, 0.0, bodyA);
        #else
        float blobs = wallBlobs(
            away,
            vec2(q.x + 0.5, q.y + 0.5) * 1.3333 - vec2(0.0, gameTime * 4608.0),
            vec2(q.x + 0.5, q.y + 0.5) * 0.8 + vec2(gameTime * 1024.0, -gameTime * 1920.0));
        float tone = 0.5 + (blobs - 0.5) * WALL_MOTTLE + (fold - 0.5) * WALL_FOLD_LIFT;
        if (detail > 0.005) {
            float grain = wallLut(qi).r;
            tone += (grain - 0.5) * WALL_GRAIN * detail;
        }
        body = wallToneShade(WALL_SHADE, tone);
        body = mix(body, WALL_SHADE[4], 0.30 * bright);
        #endif
    }

    float rawPulse = 0.015;
    if (columns > 0.005 && away < 44.0) {
        float climb = 480.0 + 120.0 * floor(own2 * 2.999);
        float y = q.y - floor(gameTime * climb * 24.0) + floor(own * 24.0);
        float cellAt = floor(y / 24.0);
        int pi = int(cellAt - climb * floor(cellAt / climb));
        vec3 p = wallLut(ivec2(qi.x * 13 + pi * 7 + 53, pi * 17 + (qi.x >> 7) * 19 + 29));
        float rp = 0.0;
        if (p.r < WALL_PULSES) {
            float below = 12.0 + floor(fract(p.g * 5.3) * 12.0) - (y - cellAt * 24.0);
            float tail = 5.0 + floor(fract(p.b * 5.3) * 8.0);
            rp = below >= 0.0 && below < tail ? 1.0 - below / tail : 0.0;
        }
        rawPulse = mix(0.015, rp * rp * (0.4 + 0.6 * rp), columns * (1.0 - smoothstep(28.0, 44.0, away)));
    }

    vec4 ray = vec4(0.0);
    float rise = 1.0;
    if (solid < 0.995 || depth < WALL_TOP - 0.001) {
        float level = clamp(0.18 + 0.82 * fold + (own - 0.5) * 0.24 * columns, 0.0, 1.0);
        float top = mix(WALL_TOP_LOW, WALL_TOP_HIGH, clamp(fold * 0.85 + (own2 - 0.5) * 0.16 * columns, 0.0, 1.0));
        rise = wallEase(top, top + WALL_TAIL, depth) * wallEase(0.0, 1.4, depth);
        if (solid < 0.995) {
            float shimmer = smoothstep(0.55, 0.95, fold);
            float rayAlpha = mix(WALL_RAY_LOW, WALL_RAY_HIGH, level) * (0.82 + 0.18 * smoothstep(1.0, 3.5, depth)) * (0.88 + 0.20 * shimmer);
            rayAlpha = mix(rayAlpha, 0.82, 0.7 * bright);
            #ifdef OIT_TRANSMITTANCE
            ray = vec4(0.0, 0.0, 0.0, rayAlpha);
            #else
            vec3 rayRgb = mix(mix(WALL_SHADE[1].rgb, WALL_SHADE[3].rgb, level), WALL_SHADE[4].rgb, 0.42 * shimmer);
            rayRgb = mix(rayRgb, WALL_SHADE[4].rgb, 0.7 * bright);
            ray = vec4(rayRgb, rayAlpha);
            #endif
        }
    }

    float pulse = rawPulse * mix(1.0, WALL_PULSE_BODY, solid);
    float alpha = (mix(ray.a, body.a, solid) + 0.18 * pulse) * rise;
    #ifdef OIT_TRANSMITTANCE
    if (snowShow > 0.005) {
        alpha = mix(alpha, WALL_FLAKE_ALPHA, rawSnow * snowShow);
    }
    return vec4(0.0, 0.0, 0.0, min(alpha * (1.0 + 0.18 * close), 0.96) * bottomFade * reach);
    #else
    vec3 colour = mix(ray.rgb, body.rgb, solid);
    colour = mix(colour, mix(WALL_LIGHT, WALL_SPARK, bright), pulse);
    if (snowShow > 0.005) {
        float snow = rawSnow * snowShow;
        colour = mix(colour, WALL_FLAKE, min(1.0, 1.8 * snow));
        alpha = mix(alpha, WALL_FLAKE_ALPHA, snow);
    }
    return vec4(colour, min(alpha * (1.0 + 0.18 * close), 0.96) * bottomFade * reach);
    #endif
}

// Fog thinning factors so distant walls stay legible through dimension fog while still blending into the horizon.
const float WALL_OVERWORLD_FOG = 0.22;
const float WALL_NETHER_FOG = 0.16;
const float WALL_END_FOG = 0.24;
const float WALL_END_FLOOR = 0.0;
const float WALL_END_SINK = 48.0;

// Warm ember-crimson Nether palette. Three middle shades share alpha 0.62 for OIT_TRANSMITTANCE.
const vec4 WALL_NETHER_SHADE[5] = vec4[5](
    vec4(vec3(92.0, 36.0, 30.0) / 255.0, 0.70),    // #5C241E
    vec4(vec3(132.0, 56.0, 44.0) / 255.0, 0.62),   // #84382C
    vec4(vec3(174.0, 78.0, 58.0) / 255.0, 0.62),   // #AE4E3A
    vec4(vec3(210.0, 107.0, 74.0) / 255.0, 0.62),  // #D26B4A
    vec4(vec3(238.0, 146.0, 98.0) / 255.0, 0.66)   // #EE9262
);
const vec3 WALL_NETHER_GLOW = vec3(244.0, 166.0, 108.0) / 255.0;
const vec3 WALL_NETHER_EMBER = vec3(255.0, 212.0, 156.0) / 255.0;

// Cosmic lavender End palette. Three middle shades share alpha 0.62 for OIT_TRANSMITTANCE.
const vec4 WALL_END_SHADE[5] = vec4[5](
    vec4(vec3(58.0, 46.0, 110.0) / 255.0, 0.70),   // #3A2E6E
    vec4(vec3(90.0, 74.0, 168.0) / 255.0, 0.62),   // #5A4AA8
    vec4(vec3(120.0, 102.0, 204.0) / 255.0, 0.62), // #7866CC
    vec4(vec3(154.0, 138.0, 232.0) / 255.0, 0.62), // #9A8AE8
    vec4(vec3(192.0, 180.0, 252.0) / 255.0, 0.66)  // #C0B4FC
);
const vec3 WALL_END_STAR = vec3(238.0, 232.0, 255.0) / 255.0;
const vec3 WALL_END_MOTE = vec3(204.0, 192.0, 250.0) / 255.0;

struct WallTexel {
    vec2 at;
    vec2 q;
    ivec2 qi;
    float detail;
    float close;
    float middle;
};

WallTexel wallTexel(vec4 coord, vec3 view) {
    WallTexel t;
    t.at = coord.xy * 16.0;
    t.q = floor(t.at);
    t.qi = ivec2(t.q);
    vec2 size = wallTexelSize(view);
    t.detail = smoothstep(0.6, 1.6, min(size.x, size.y));
    t.close = 1.0 - smoothstep(WALL_NEAR_START, WALL_NEAR_END, length(coord.zw));
    t.middle = (t.at.y - t.q.y - 0.5) / 16.0 * smoothstep(0.6, 1.6, size.y);
    return t;
}

float wallReach(vec3 view, float fadeEnd) {
    float away = length(view);
    return mix(1.0, WALL_PALE, wallEase(WALL_PALE_START, WALL_PALE_END, away))
         * (1.0 - wallEase(WALL_FADE_START * fadeEnd, fadeEnd, away));
}

// The Nether's wall: drifting crimson-amber heat veil with a wavy crest and rising embers.
vec4 wallNetherField(vec4 coord, vec3 view, float fromTop, float fromBottom, float mask, float gameTime) {
    float fadeEnd = wallWispFadeEnd(coord.xy);
    float reach = wallReach(view, fadeEnd) * mask;
    if (reach <= 0.005) {
        return vec4(0.0);
    }
    float away = length(view);
    WallTexel t = wallTexel(coord, view);
    vec2 middle = t.q + 0.5;
    float crest = (wallLutSmooth(vec2(coord.x * 0.18 + 17.0, gameTime * 640.0 + 43.0)).g - 0.5) * 0.9;
    float depth = clamp(fromTop + t.middle - WALL_ROOM + crest, 0.0, 6.5);
    float bottomFade = wallEase(0.0, 2.0, fromBottom - t.middle);
    float emberShow = wallSnowShows(fromTop + t.middle, fromBottom - t.middle, WALL_SNOW_IN);

    float ember = 0.0;
    float emberW = 1.0 - smoothstep(44.0, 76.0, away);
    if (emberShow > 0.005 && emberW > 0.005) {
        vec2 up = vec2(t.at.x, -t.at.y);
        float nearE = wallFlakes(up, gameTime, 16.0, 26.0, 0.30, 1, 0.9, 41) * emberW;
        float farW = 1.0 - smoothstep(24.0, 48.0, away);
        float farE = farW > 0.005 && nearE < farW ? wallFlakes(up, gameTime, 16.0, 12.0, 0.38, 0, 0.6, 42) * farW : 0.0;
        float embers = max(nearE, farE);
        if (embers > 0.005) {
            float lit = smoothstep(0.42, 0.66, wallLutSmooth(vec2(middle.x * 0.4 + 17.0, middle.y * 0.2857 + gameTime * 1024.0 + 61.0)).g);
            ember = embers * lit * emberShow * (0.45 + 0.55 * t.detail);
        }
    }
    if (depth <= 0.001) {
        return ember > 0.005 ? vec4(WALL_NETHER_EMBER, min(0.88 * ember * (1.0 + 0.18 * t.close), 0.96) * bottomFade * reach) : vec4(0.0);
    }

    float bodyMask = wallEase(0.0, 6.0, depth);
    #ifdef OIT_TRANSMITTANCE
    float alpha = mix(WALL_NETHER_SHADE[2].a * bodyMask, 0.88, ember);
    return vec4(0.0, 0.0, 0.0, min(alpha * (1.0 + 0.18 * t.close), 0.96) * bottomFade * reach);
    #else
    float heatRaw = wallLutSmooth(vec2(middle.x * 0.2 + 83.0, middle.y * 0.25 - gameTime * 1920.0 + 19.0)).b;
    float heat = mix(0.5, heatRaw, 1.0 - 0.65 * smoothstep(28.0, 74.0, away));
    float glow = smoothstep(0.52, 0.85, heat);
    float blobs = wallBlobs(
        away,
        middle * 1.3333 - vec2(0.0, gameTime * 2432.0),
        middle * 0.8 + vec2(gameTime * 512.0, -gameTime * 1024.0));
    float tone = 0.5 + (blobs - 0.5) * WALL_MOTTLE + (heat - 0.5) * 0.55;
    if (t.detail > 0.005) {
        tone += (wallLut(t.qi).r - 0.5) * WALL_GRAIN * t.detail;
    }
    vec4 body = wallToneShade(WALL_NETHER_SHADE, tone);
    body.rgb = mix(body.rgb, WALL_NETHER_GLOW, 0.35 * glow + (1.0 - bodyMask) * 0.55);
    vec3 colour = mix(body.rgb, WALL_NETHER_EMBER, min(1.0, 1.5 * ember));
    float alpha = mix(body.a * bodyMask, 0.88, ember);
    return vec4(colour, min(alpha * (1.0 + 0.18 * t.close), 0.96) * bottomFade * reach);
    #endif
}

// Twinkling End stars: 1 LUT fetch per 8x8 texel cell.
float wallStars(vec2 q, float gameTime, float drift, float share, int seed) {
    vec2 moved = vec2(q.x + floor(gameTime * drift * 8.0), q.y);
    ivec2 cell = ivec2(floor(moved / 8.0));
    vec3 s = wallLut(ivec2(cell.x * 19 + seed * 11, cell.y * 23 + (cell.x >> 6) * 7 + seed * 17));
    if (s.r >= share) {
        return 0.0;
    }
    float u = s.r / share;
    float cycles = 100.0 + floor(fract(u * 13.0) * 100.0);
    float wave = 0.5 + 0.5 * sin(6.2831853 * (gameTime * cycles + fract(u * 29.0)));
    float bright = wave * wave * wave;
    ivec2 p = ivec2(moved - vec2(cell) * 8.0) - ivec2(1 + int(floor(fract(s.g * 5.7 + u) * 5.0)), 1 + int(floor(fract(s.b * 5.7 + u * 1.7) * 5.0)));
    bool open = fract(u * 3.0) < 0.333 && bright > 0.7;
    return bright * (open ? wallSprite(2, p) : wallSprite(0, p - 1));
}

// The End's wall: luminous lavender nebula veil with stars, drifting motes and a deep soft void dissolve.
vec4 wallEndField(vec4 coord, vec3 view, float fromTop, float fromBottom, float mask, float gameTime) {
    float fadeEnd = wallWispFadeEnd(coord.xy);
    float reach = wallReach(view, fadeEnd) * mask;
    if (reach <= 0.005) {
        return vec4(0.0);
    }
    float voidFade = wallEase(0.0, 14.0, fromBottom) * wallEase(0.0, WALL_END_SINK, coord.y - (WALL_END_FLOOR - WALL_END_SINK));
    if (voidFade <= 0.005) {
        return vec4(0.0);
    }
    float away = length(view);
    WallTexel t = wallTexel(coord, view);
    vec2 middle = t.q + 0.5;
    float far = 0.45 + 0.55 * t.detail;

    float crestBroad = (wallLutSmooth(vec2(coord.x * 0.09 + 19.0, gameTime * 256.0 + 71.0)).g - 0.5) * 2.8;
    float crestFine = (wallLutSmooth(vec2(coord.x * 0.29 + 53.0, gameTime * 512.0 + 29.0)).b - 0.5) * 2.2;
    float crest = crestBroad + crestFine;
    float depth = clamp(fromTop + t.middle - WALL_ROOM + crest, 0.0, 5.5);
    float moteShow = wallSnowShows(fromTop + t.middle, fromBottom - t.middle, WALL_SNOW_IN);

    float moteW = 1.0 - smoothstep(34.0, 62.0, away);
    float rawMote = moteShow > 0.005 && moteW > 0.005
        ? wallFlakes(vec2(t.at.x, -t.at.y), gameTime, 16.0, 30.0, 0.25, 0, 0.35, 51) * far * moteW
        : 0.0;
    float mote = rawMote * moteShow;
    if (depth <= 0.001) {
        return mote > 0.005 ? vec4(WALL_END_MOTE, min(0.88 * 0.8 * mote * (1.0 + 0.18 * t.close), 0.96) * voidFade * reach) : vec4(0.0);
    }

    float bodyMask = wallEase(0.0, 5.0, depth);
    float starW = 1.0 - smoothstep(38.0, 70.0, away);
    float stars = (starW > 0.005 ? wallStars(t.q, gameTime, 0.0, 0.10, 61) * far * starW : 0.0) * bodyMask;

    #ifdef OIT_TRANSMITTANCE
    float alpha = mix(WALL_END_SHADE[2].a * bodyMask, 0.88, max(0.8 * mote, stars));
    return vec4(0.0, 0.0, 0.0, min(alpha * (1.0 + 0.18 * t.close), 0.96) * voidFade * reach);
    #else
    float tide1 = wallLutSmooth(vec2(middle.x * 0.047 - gameTime * 384.0 + 41.0, middle.y * 0.071 + middle.x * 0.019 + 79.0)).b;
    float tide2 = wallLutSmooth(vec2(middle.x * 0.113 + gameTime * 256.0 + 97.0, middle.y * 0.053 - middle.x * 0.023 + 13.0)).g;
    float tide = 0.6 * tide1 + 0.4 * tide2;
    float blobs = wallBlobs(
        away,
        middle * 1.19 + vec2(gameTime * 1408.0, middle.x * 0.11),
        middle * 0.67 + vec2(-gameTime * 512.0, gameTime * 384.0));
    float tone = 0.5 + (blobs - 0.5) * WALL_MOTTLE + (tide - 0.5) * 0.55;
    if (t.detail > 0.005) {
        tone += (wallLut(t.qi).r - 0.5) * WALL_GRAIN * t.detail;
    }
    vec4 body = wallToneShade(WALL_END_SHADE, tone);
    float alpha = mix(body.a * bodyMask, 0.88, max(0.8 * mote, stars));
    vec3 colour = mix(mix(body.rgb, WALL_END_MOTE, 0.8 * mote), WALL_END_STAR, min(1.0, 1.4 * stars));
    return vec4(colour, min(alpha * (1.0 + 0.18 * t.close), 0.96) * voidFade * reach);
    #endif
}

const float WALL_SKY_FADE = 48.0;
const float WALL_RISE_FROM = 1024.0;        // a strip's upper end at or below this is its real height, so it stands on the ground
const float WALL_RISE_SPAN = 65536.0;       // above it, the upper end tells how far the wall has risen into the sky, 0 to 1
const float WALL_OVERWORLD_SKY = 320.0;     // the Overworld build limit, where the risen wall ends
const float WALL_SKY = 256.0;               // the Nether and End build limit

// The wall's vertical extent at this column: x = lower end, y = upper end, z = 0 on the ground to 1 risen into the sky.
// The server moves a strip's upper end linearly through the rise range, and each column eases up from its own ground
// top, so neighbouring strips never disagree.
vec3 wallExtent(int look, bool underground, vec4 coord, vec3 view, vec2 ground, vec3 span, float lowerEnd) {
    float feet = coord.y - view.y - WALL_EYE;
    bool knownGround = ground.x > -500000.0;
    float above = look == WALL_SNOW ? WALL_OVERWORLD_ABOVE : WALL_ABOVE;
    float below = look == WALL_END ? WALL_END_BELOW : WALL_BELOW;

    float groundTop = (knownGround ? ground.y : feet) + above;
    float upperEnd = span.y / max(span.x, 0.0001);
    float progress = clamp((upperEnd - WALL_RISE_FROM) / WALL_RISE_SPAN, 0.0, 1.0);
    float skyTop = max(look == WALL_SNOW ? WALL_OVERWORLD_SKY : WALL_SKY, groundTop + WALL_SKY_FADE);
    // Cubic ease-in: the top leaves the ground slowly enough to be followed, then speeds up out of sight.
    float top = groundTop + (skyTop - groundTop) * progress * progress * progress;
    float sky = wallEase(groundTop + 8.0, groundTop + WALL_SKY_FADE, top);
    float knownBottom = !knownGround ? (feet - below) : (ground.x < -50000.0 ? lowerEnd : max(ground.x - below, lowerEnd));
    float bottom = knownGround ? knownBottom : mix(knownBottom, min(knownBottom, lowerEnd), sky);
    if (underground && look == WALL_SNOW) {
        bottom = max(min(bottom, feet - below), lowerEnd);
    }
    return vec3(bottom, top, sky);
}

#ifdef OIT_DEPTH_BOUNDS
// Fast single-band reach bounds check for OIT_DEPTH_BOUNDS: skips all LUT fetches, noise and particles.
bool wallInBounds(int look, bool underground, vec4 coord, vec3 view, vec2 ground, vec3 span, float lowerEnd) {
    if (look == WALL_END && coord.y <= WALL_END_FLOOR - WALL_END_SINK) {
        return false;
    }
    vec3 extent = wallExtent(look, underground, coord, view, ground, span, lowerEnd);
    float maxReach = WALL_FADE_END + 16.0;
    float horizAway = length(coord.zw);
    float reachAway = look == WALL_SNOW ? horizAway : length(view);
    return coord.y <= extent.y && coord.y >= extent.x && horizAway <= maxReach && reachAway < maxReach;
}
#endif

// The wall's contour: strictly world-anchored on the ground, rising only during real flight.
vec4 wallBand(int look, bool underground, vec4 coord, vec3 view, vec2 ground, vec3 span, float lowerEnd, float gameTime) {
    vec3 extent = wallExtent(look, underground, coord, view, ground, span, lowerEnd);
    float top = extent.y;
    float groundBottom = extent.x;
    float sky = extent.z;

    float horizAway = length(coord.zw);
    float fromTop = top - coord.y;
    float fromBottom = coord.y - groundBottom;
    if (fromTop < 0.0 || fromBottom < 0.0 || horizAway > WALL_FADE_END + 16.0) {
        return vec4(-1.0);
    }
    float fieldMask = mix(1.0, wallEase(0.0, WALL_SKY_FADE, fromTop), sky);
    if (fieldMask <= 0.005) {
        return vec4(-1.0);
    }

    vec4 result = look == WALL_NETHER
        ? wallNetherField(coord, view, fromTop, fromBottom, fieldMask, gameTime)
        : (look == WALL_END
            ? wallEndField(coord, view, fromTop, fromBottom, fieldMask, gameTime)
            : wallField(coord, view, fromTop, fromBottom, fieldMask, gameTime));
    return result.a < 0.012 ? vec4(-1.0) : result;
}

// END nordtal wall field

#ifndef OIT_ALPHA_ONLY
vec4 calculateFinalColor(vec4 color, bool wall, float fogReach) {
    if (!wall) { // nordtal: the wall glows by itself: no overlay, no lightmap, no glint
        color.rgb = mix(overlayColor.rgb, color.rgb, overlayColor.a);
        color *= lightMapColor;

        #ifdef GLINT
        vec4 glintColor = GlintAlpha * texture(GlintSampler, texCoordGlint);// Glint color modulator?
        // Matches BlendFuntion.GLINT
        color.rgb += glintColor.rgb * glintColor.rgb;
        #endif
    }

    #ifdef OIT_ACCUMULATE
    color = sampleColorForAccumulation(color);
    vec4 fogColor = vec4(FogColor.rgb * color.a, FogColor.a);
    #else
    vec4 fogColor = FogColor;
    #endif

    // nordtal: a panel's vertices lie far beyond the fog, so the wall measures its distances per fragment
    // nordtal: fogReach thins the fog on a wall that would be lost in it
    float spherical = wall ? length(wallView) * fogReach : sphericalVertexDistance;
    float cylindrical = wall ? max(length(wallView.xz), abs(wallView.y)) * fogReach : cylindricalVertexDistance;
    return apply_fog(color, spherical, cylindrical, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, fogColor);
}
#endif

void main() {
    // nordtal: identify wall fragments by flat vertex look ID and atlas tile bounds without fetching Sampler0
    int wallLookId = wallMeta.x & 15;
    bool wallUnderground = ((wallMeta.x >> 4) & 1) != 0;
    bool wallDynamic = ((wallMeta.x >> 5) & 1) != 0;
    ivec2 pixel = ivec2(floor(texCoord0 * vec2(textureSize(Sampler0, 0))));
    bool wall = wallLookId != WALL_NONE
        && all(greaterThanEqual(pixel, wallMeta.yz))
        && all(lessThan(pixel, wallMeta.yz + WALL_LUT_SIZE));
    vec4 color;

    if (wall) {
        vec2 effGround = wallGround;
        float effLower = wallSpan.z / max(1.0 - wallSpan.x, 0.0001);
        if (wallDynamic) {
            float clipHalf = 0.5 * clamp((-effLower - 256.0) / 128.0, 0.0, 4.0);
            if (abs(wallLocalX) > clipHalf) {
                discard;
            }
            if (effGround.x > -500000.0) {
                float u = clamp(wallLocalX / max(clipHalf, 0.0001), -1.0, 1.0);
                float leftDelta = float(((wallMeta.x >> 6) & 31) - 15) * 0.125;
                float rightDelta = float(((wallMeta.x >> 11) & 31) - 15) * 0.125;
                effGround.y += mix(leftDelta, rightDelta, 0.5 * u + 0.5);
            }
            effLower = -96.0 + float((wallMeta.x >> 16) & 255) * 4.0;
        }
        #ifdef OIT_DEPTH_BOUNDS
        if (!wallInBounds(wallLookId, wallUnderground, wallCoord, wallView, effGround, wallSpan, effLower)) {
            discard;
        }
        executeAlphaOnlyPhase(gl_FragCoord.z, 0.5 * ColorModulator.a);
        return;
        #endif
        color = wallBand(wallLookId, wallUnderground, wallCoord, wallView, effGround, wallSpan, effLower, GameTime);
        color.a *= ColorModulator.a;
        #if !defined(OIT_ACCUMULATE) && !defined(OIT_ALPHA_ONLY)
        if (color.a < 0.008) {
            discard;
        }
        #else
        if (color.a < 0.012) {
            discard;
        }
        #endif
    } else {
        color = texture(Sampler0, texCoord0);
        #ifdef ALPHA_CUTOUT
        if (color.a < ALPHA_CUTOUT) {
            discard;
        }
        #endif

        color *= vertexColor * ColorModulator;

        #ifdef GLINT
        color.a = max(color.a, GlintAlpha);
        #endif
    }

    #ifdef OIT_ALPHA_ONLY
    executeAlphaOnlyPhase(gl_FragCoord.z, color.a);
    #else
    float fogReach = wallLookId == WALL_NETHER
        ? WALL_NETHER_FOG
        : (wallLookId == WALL_END ? WALL_END_FOG : WALL_OVERWORLD_FOG);
    fragColor = calculateFinalColor(color, wall, fogReach);
    #endif
}
