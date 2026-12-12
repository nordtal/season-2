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
layout(location = 11) flat in ivec3 wallMeta;     // nordtal, from item.vsh: look ID (low 4 bits) | mode (bits 4..5), LUT tile origin

#ifndef OIT_ALPHA_ONLY
layout(location = 0) out vec4 fragColor;
#endif

// BEGIN nordtal wall field

const float WALL_EYE = 1.62;                // blocks from the feet up to the camera, for a player standing
const float WALL_ABOVE = 13.0;              // blocks: Nether and End band upper end above the ground
const float WALL_OVERWORLD_ABOVE = 23.5;    // blocks: Overworld raised wall (6.5) plus tall snow room (17.0)
const float WALL_BELOW = 3.0;               // and its lower end below the ground
const float WALL_ROOM = 8.0;                // blocks at the band's upper end where only embers or motes are
const float WALL_OVERWORLD_ROOM = 17.0;     // blocks above the Overworld wall where only falling snow is
const float WALL_TOP = 5.0;                 // blocks over which the wall fades in below its upper end
const float WALL_BOTTOM = 1.75;             // blocks over which it fades out above the band's lower end
const float WALL_SNOW_IN = 6.0;             // blocks over which Nether embers and End motes fade in
const float WALL_OVERWORLD_SNOW_IN = 15.0;  // blocks over which Overworld snowfall fades in softly
const float WALL_SNOW_OUT = 0.25;           // blocks above the band's lower end where a flake starts to go
const float WALL_FADE_START = 0.7;          // of the distance where the wall has faded out, where it starts to fade
const float WALL_FADE_END = 128.0;          // blocks from the camera where the wall has faded out
const float WALL_PALE_START = 6.0;          // blocks from the camera where the wall starts to pale
const float WALL_PALE_END = 40.0;           // and from where it is as pale as it gets
const float WALL_PALE = 0.4;                // how much of its strength the wall keeps there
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
    float broadW = 1.0 - smoothstep(35.0, 60.0, away);
    if (broadW <= 0.005) {
        return 0.5;
    }
    float fineW = 1.0 - smoothstep(18.0, 35.0, away);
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

// The wall's depth below its upper end in blocks, 0 to WALL_TOP, out of the fragment's place in the
// band: fromTop blocks below its upper end and fromBottom above its lower end.
float wallDepth(float fromTop, float fromBottom, float room) {
    return min(clamp(fromTop - room, 0.0, WALL_TOP), clamp(fromBottom * (WALL_TOP / WALL_BOTTOM), 0.0, WALL_TOP));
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
    float nearW = 1.0 - smoothstep(28.0, 48.0, away);
    if (nearW > 0.005) {
        snow = wallFlakes(texel, gameTime, 16.0, 18.0, 0.56, 1, 1.4, 31) * nearW;
    }
    // A layer adds at most its weight, so it is skipped once the snow already reaches that.
    float midW = 1.0 - smoothstep(18.0, 32.0, away);
    if (midW > 0.005 && snow < midW) {
        snow = max(snow, wallFlakes(texel, gameTime, 16.0, 8.0, 0.65, 0, 1.0, 32) * midW);
    }
    float farW = 1.0 - smoothstep(12.0, 22.0, away);
    if (farW > 0.005 && snow < 0.5 * farW) {
        snow = max(snow, 0.5 * wallFlakes(texel, gameTime, 16.0, 7.0, 0.70, 0, 0.65, 33) * farW);
    }
    return snow;
}

// The five shades of the Overworld body, darkest first. The three middle shades share one alpha (0.58)
// so OIT_TRANSMITTANCE computes exact body alpha without blobs or grain.
const vec4 WALL_SHADE[5] = vec4[5](
    vec4(vec3(22.0, 38.0, 108.0) / 255.0, 0.70),   // #16266C  a block's outline, close up
    vec4(vec3(34.0, 62.0, 146.0) / 255.0, 0.58),   // #223E92  also the faintest ray
    vec4(vec3(52.0, 90.0, 180.0) / 255.0, 0.58),   // #345AB4  the logo's middle blue, the most common
    vec4(vec3(74.0, 118.0, 214.0) / 255.0, 0.58),  // #4A76D6  also the strongest ray
    vec4(vec3(124.0, 160.0, 244.0) / 255.0, 0.64)  // #7CA0F4  a block's upper row, a bright column
);
const vec3 WALL_LIGHT = vec3(196.0, 212.0, 255.0) / 255.0;  // #C4D4FF  light that climbs a column
const vec3 WALL_SPARK = vec3(222.0, 232.0, 255.0) / 255.0;  // #DEE8FF  light on a bright column
const vec3 WALL_FLAKE = vec3(240.0, 245.0, 255.0) / 255.0;  // #F0F5FF  a flake, every texel of it

const float WALL_MOTTLE = 1.45;
const float WALL_GRAIN = 0.16;
const float WALL_FOLD_LIFT = 0.36;
const float WALL_RAY_LOW = 0.58;
const float WALL_RAY_HIGH = 0.80;
const float WALL_TOP_HIGH = 0.05;
const float WALL_TOP_LOW = 2.4;
const float WALL_TAIL = 1.0;
const float WALL_BODY_HIGH = 1.6;
const float WALL_BODY_LOW = 2.5;
const float WALL_BODY_LENGTH = 0.8;
const float WALL_GAPS = 0.12;
const float WALL_BRIGHT = 0.06;
const float WALL_PULSES = 0.11;
const float WALL_PULSE_BODY = 0.8;
const float WALL_OUTLINE_CLEAR = 3.0;
const float WALL_OUTLINE_FAINT = 7.0;
const float WALL_OUTLINE_FAR = 0.22;
const float WALL_FLAKE_ALPHA = 0.96;

float wallHorizontalReach(float away, float fadeEnd) {
    return mix(1.0, WALL_PALE, wallEase(WALL_PALE_START, WALL_PALE_END, away))
         * (1.0 - wallEase(WALL_FADE_START * fadeEnd, fadeEnd, away));
}

// Apply the Overworld band envelope to precomputed shared noise/body/pulse/snow values.
vec4 wallOverworldEnvelope(
    float depth, float snowShow, float reach, float solid,
    float fold, float own, float own2, float gap, float bright, float columns, float close,
    vec4 body, float rawPulse, float rawSnow
) {
    if (depth <= 0.001) {
        if (snowShow <= 0.005) {
            return vec4(0.0);
        }
        float snow = rawSnow * snowShow;
        return vec4(WALL_FLAKE, min(WALL_FLAKE_ALPHA * snow * (1.0 + 0.2 * close), 0.97) * reach);
    }

    vec4 ray = vec4(0.0);
    float rise = 1.0;
    if (solid < 0.995 || depth < WALL_TOP - 0.001) {
        float level = clamp(0.10 + 0.90 * fold + (own - 0.5) * 0.42 * columns, 0.0, 1.0);
        level = mix(level, floor(level * 4.999) / 4.0, columns);
        float top = mix(WALL_TOP_LOW, WALL_TOP_HIGH, clamp(fold * 0.92 + (own2 - 0.5) * 0.34 * columns + 0.35 * bright, 0.0, 1.0));
        rise = wallEase(top, top + WALL_TAIL * (1.0 + own * columns), depth) * wallEase(0.0, 1.2, depth);
        if (solid < 0.995) {
            float shimmer = smoothstep(0.55, 0.95, fold);
            float rayAlpha = mix(WALL_RAY_LOW, WALL_RAY_HIGH, level) * (0.78 + 0.22 * smoothstep(1.0, 3.0, depth)) * (0.85 + 0.25 * shimmer);
            rayAlpha = mix(rayAlpha, 0.86, 0.8 * bright);
            rayAlpha *= 1.0 - gap * (0.62 - 0.32 * close);
            #ifdef OIT_TRANSMITTANCE
            ray = vec4(0.0, 0.0, 0.0, rayAlpha);
            #else
            vec3 rayRgb = mix(mix(WALL_SHADE[1].rgb, WALL_SHADE[3].rgb, level), WALL_SHADE[4].rgb, 0.45 * shimmer);
            rayRgb = mix(rayRgb, WALL_SHADE[4].rgb, 0.8 * bright);
            ray = vec4(rayRgb, rayAlpha);
            #endif
        }
    }

    float pulse = rawPulse * mix(1.0, WALL_PULSE_BODY, solid);
    float alpha = (mix(ray.a, body.a, solid) + 0.2 * pulse) * rise;
    #ifdef OIT_TRANSMITTANCE
    if (snowShow > 0.005) {
        alpha = mix(alpha, WALL_FLAKE_ALPHA, rawSnow * snowShow);
    }
    return vec4(0.0, 0.0, 0.0, min(alpha * (1.0 + 0.2 * close), 0.97) * reach);
    #else
    vec3 colour = mix(ray.rgb, body.rgb, solid);
    colour = mix(colour, mix(WALL_LIGHT, WALL_SPARK, bright), pulse);
    if (snowShow > 0.005) {
        float snow = rawSnow * snowShow;
        colour = mix(colour, WALL_FLAKE, min(1.0, 2.0 * snow));
        alpha = mix(alpha, WALL_FLAKE_ALPHA, snow);
    }
    return vec4(colour, min(alpha * (1.0 + 0.2 * close), 0.97) * reach);
    #endif
}

// Overworld field, evaluating noise and snow once even when a cave or floating band overlaps the field band.
vec4 wallField(
    vec4 coord, vec3 view, float gameTime,
    bool has1, float fromTop1, float fromBottom1, float fadeEnd1, float mask1,
    bool has2, float fromTop2, float fromBottom2, float fadeEnd2, float mask2
) {
    float away = length(coord.zw);
    float reach1 = has1 ? wallHorizontalReach(away, fadeEnd1) * mask1 : 0.0;
    float reach2 = has2 ? wallHorizontalReach(away, fadeEnd2) * mask2 : 0.0;
    bool act1 = reach1 > 0.005;
    bool act2 = reach2 > 0.005;
    if (!act1 && !act2) {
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

    float depth1 = act1 ? wallDepth(fromTop1 + middle, fromBottom1 - middle, WALL_OVERWORLD_ROOM) : 0.0;
    float snowShow1 = act1 ? wallSnowShows(fromTop1 + middle, fromBottom1 - middle, WALL_OVERWORLD_SNOW_IN) : 0.0;
    float depth2 = act2 ? wallDepth(fromTop2 + middle, fromBottom2 - middle, WALL_OVERWORLD_ROOM) : 0.0;
    float snowShow2 = act2 ? wallSnowShows(fromTop2 + middle, fromBottom2 - middle, WALL_OVERWORLD_SNOW_IN) : 0.0;

    float maxDepth = max(depth1, depth2);
    float maxSnowShow = max(snowShow1, snowShow2);

    float rawSnow = 0.0;
    if (maxSnowShow > 0.005) {
        rawSnow = wallSnow(texel, gameTime, away) * (0.45 + 0.55 * detail);
    }

    // Above the wall body only falling snow can appear.
    if (maxDepth <= 0.001) {
        if (maxSnowShow <= 0.005 || rawSnow <= 0.005) {
            return vec4(0.0);
        }
        float a1 = act1 ? min(WALL_FLAKE_ALPHA * rawSnow * snowShow1 * (1.0 + 0.2 * close), 0.97) * reach1 : 0.0;
        float a2 = act2 ? min(WALL_FLAKE_ALPHA * rawSnow * snowShow2 * (1.0 + 0.2 * close), 0.97) * reach2 : 0.0;
        return vec4(WALL_FLAKE, max(a1, a2));
    }

    float minDepth = min(act1 && depth1 > 0.001 ? depth1 : WALL_TOP, act2 && depth2 > 0.001 ? depth2 : WALL_TOP);
    float own = 0.5;
    float own2 = 0.5;
    float own3 = 0.5;
    float gap = 0.0;
    float bright = 0.0;
    if (columns > 0.005) {
        vec3 c0 = wallLut(ivec2(qi.x * 19 + 13, (qi.x >> 7) * 37 + 19));
        float kind = c0.r;
        own2 = clamp((c0.g - 0.15) / 0.70, 0.0, 1.0);
        gap = (kind < WALL_GAPS ? 1.0 : 0.0) * columns;
        bright = (kind > 1.0 - WALL_BRIGHT ? 1.0 : 0.0) * columns;
        // Deep in the body every turn ends above the depth, so solid is 1, no ray rises and own and own3 go unread
        // unless a pulse climbs within 40 blocks.
        if (minDepth < WALL_TOP - 0.001 || away < 40.0) {
            vec3 c1 = wallLut(ivec2(qi.x * 29 + 67, (qi.x >> 7) * 43 + 83));
            own = c1.r;
            own3 = clamp((c1.b - 0.15) / 0.70, 0.0, 1.0);
        }
    }

    float turn = mix(WALL_BODY_HIGH, WALL_BODY_LOW, mix(0.5, own3, columns));
    float solid1 = act1 && depth1 > 0.001 ? wallEase(turn, turn + WALL_BODY_LENGTH, depth1) : 0.0;
    float solid2 = act2 && depth2 > 0.001 ? wallEase(turn, turn + WALL_BODY_LENGTH, depth2) : 0.0;
    float minSolid = min(act1 && depth1 > 0.001 ? solid1 : 1.0, act2 && depth2 > 0.001 ? solid2 : 1.0);
    float maxSolid = max(solid1, solid2);

    // Curtain waves: under OIT_TRANSMITTANCE, deep solid body alpha does not depend on fold.
    float fold = 0.5;
    #ifdef OIT_TRANSMITTANCE
    bool needFold = minSolid < 0.995 || minDepth < WALL_TOP - 0.001;
    #else
    bool needFold = minSolid < 0.995 || minDepth < 4.5 || away < 36.0;
    #endif
    if (needFold) {
        float x = mix(coord.x, (q.x + 0.5) / 16.0, columns);
        float fold1 = wallLutSmooth(vec2(x * 2.5 - gameTime * 4864.0, gameTime * 2432.0 + 11.0)).g;
        float fold2W = 1.0 - smoothstep(32.0, 56.0, away);
        float fold2 = fold2W > 0.005
            ? mix(0.5, wallLutSmooth(vec2(x * 6.4 + gameTime * 9600.0, gameTime * 3328.0 + 53.0)).b, fold2W)
            : 0.5;
        float fold3 = columns > 0.005
            ? mix(0.5, wallLutSmooth(vec2(x * 16.0 - gameTime * 28800.0, gameTime * 4864.0 + 97.0)).g, columns)
            : 0.5;
        fold = smoothstep(0.24, 0.76, 0.52 * fold1 + 0.33 * fold2 + 0.15 * fold3);
    }

    vec4 body = vec4(0.0);
    if (maxSolid > 0.005) {
        #ifdef OIT_TRANSMITTANCE
        float bodyA = WALL_SHADE[2].a;
        if (detail > 0.005) {
            ivec2 inBlock = qi & 15;
            float outline = mix(WALL_OUTLINE_FAR, 1.0, 1.0 - smoothstep(WALL_OUTLINE_CLEAR, WALL_OUTLINE_FAINT, length(view))) * detail;
            if (inBlock.y == 0 || inBlock.x == 0) {
                bodyA = mix(bodyA, WALL_SHADE[0].a, outline);
            } else if (inBlock.y == 15) {
                bodyA = mix(bodyA, WALL_SHADE[4].a, 0.7 * outline);
            }
        }
        bodyA = mix(bodyA, WALL_SHADE[4].a, 0.35 * bright);
        body = vec4(0.0, 0.0, 0.0, bodyA);
        #else
        float blobs = wallBlobs(
            away,
            vec2(q.x + 0.5, q.y + 0.5) * 1.3333 - vec2(0.0, gameTime * 4864.0),
            vec2(q.x + 0.5, q.y + 0.5) * 0.8 + vec2(gameTime * 1024.0, -gameTime * 1920.0));
        float tone = 0.5 + (blobs - 0.5) * WALL_MOTTLE + (fold - 0.5) * WALL_FOLD_LIFT;
        if (detail > 0.005) {
            float grain = wallLut(qi).r;
            tone += (grain - 0.5) * WALL_GRAIN * detail;
        }
        body = wallToneShade(WALL_SHADE, tone);
        if (detail > 0.005) {
            ivec2 inBlock = qi & 15;
            float outline = mix(WALL_OUTLINE_FAR, 1.0, 1.0 - smoothstep(WALL_OUTLINE_CLEAR, WALL_OUTLINE_FAINT, length(view))) * detail;
            if (inBlock.y == 0 || inBlock.x == 0) {
                body = mix(body, WALL_SHADE[0], outline);
            } else if (inBlock.y == 15) {
                body = mix(body, WALL_SHADE[4], 0.7 * outline);
            }
        }
        body = mix(body, WALL_SHADE[4], 0.35 * bright);
        #endif
    }

    float rawPulse = 0.02;
    if (columns > 0.005 && away < 40.0) {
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
        rawPulse = mix(0.02, rp * rp * (0.4 + 0.6 * rp), columns);
    }

    vec4 c1 = act1
        ? wallOverworldEnvelope(depth1, snowShow1, reach1, solid1, fold, own, own2, gap, bright, columns, close, body, rawPulse, rawSnow)
        : vec4(0.0);
    if (!act2) {
        return c1;
    }
    vec4 c2 = wallOverworldEnvelope(depth2, snowShow2, reach2, solid2, fold, own, own2, gap, bright, columns, close, body, rawPulse, rawSnow);
    float alpha = max(c1.a, c2.a);
    #ifdef OIT_TRANSMITTANCE
    return vec4(0.0, 0.0, 0.0, alpha);
    #else
    vec3 rgb = (c1.rgb * c1.a + c2.rgb * c2.a) / max(c1.a + c2.a, 0.0001);
    return vec4(rgb, alpha);
    #endif
}

// The walls of the Nether and the End.
const float WALL_NETHER_FOG = 0.25;
const float WALL_END_FLOOR = 0.0;
const float WALL_END_SINK = 48.0;

// Muted reds to orange-reds; three middle shades share alpha 0.57 for OIT_TRANSMITTANCE.
const vec4 WALL_NETHER_SHADE[5] = vec4[5](
    vec4(vec3(48.0, 20.0, 20.0) / 255.0, 0.68),    // #301414
    vec4(vec3(84.0, 38.0, 34.0) / 255.0, 0.57),    // #542622
    vec4(vec3(112.0, 52.0, 42.0) / 255.0, 0.57),   // #70342A
    vec4(vec3(138.0, 70.0, 50.0) / 255.0, 0.57),   // #8A4632
    vec4(vec3(164.0, 96.0, 64.0) / 255.0, 0.60)    // #A46040
);
const vec3 WALL_NETHER_GLOW = vec3(196.0, 122.0, 78.0) / 255.0;
const vec3 WALL_NETHER_EMBER = vec3(226.0, 164.0, 116.0) / 255.0;

// Muted purples to bluish purples; three middle shades share alpha 0.57 for OIT_TRANSMITTANCE.
const vec4 WALL_END_SHADE[5] = vec4[5](
    vec4(vec3(28.0, 22.0, 52.0) / 255.0, 0.68),    // #1C1634
    vec4(vec3(50.0, 40.0, 92.0) / 255.0, 0.57),    // #32285C
    vec4(vec3(70.0, 58.0, 126.0) / 255.0, 0.57),   // #463A7E
    vec4(vec3(92.0, 80.0, 156.0) / 255.0, 0.57),   // #5C509C
    vec4(vec3(124.0, 114.0, 190.0) / 255.0, 0.60)  // #7C72BE
);
const vec3 WALL_END_STAR = vec3(206.0, 198.0, 240.0) / 255.0;
const vec3 WALL_END_MOTE = vec3(168.0, 156.0, 220.0) / 255.0;

struct WallTexel {
    vec2 at;
    vec2 q;
    ivec2 qi;
    ivec2 inBlock;
    float detail;
    float close;
    float middle;
};

WallTexel wallTexel(vec4 coord, vec3 view) {
    WallTexel t;
    t.at = coord.xy * 16.0;
    t.q = floor(t.at);
    t.qi = ivec2(t.q);
    t.inBlock = t.qi & 15;
    vec2 size = wallTexelSize(view);
    t.detail = smoothstep(0.6, 1.6, min(size.x, size.y));
    t.close = 1.0 - smoothstep(WALL_NEAR_START, WALL_NEAR_END, length(coord.zw));
    t.middle = (t.at.y - t.q.y - 0.5) / 16.0 * smoothstep(0.6, 1.6, size.y);
    return t;
}

float wallBlocksAlpha(vec4 shade[5], WallTexel t, vec3 view) {
    float bodyA = shade[2].a;
    if (t.detail > 0.005) {
        float outline = mix(WALL_OUTLINE_FAR, 1.0, 1.0 - smoothstep(WALL_OUTLINE_CLEAR, WALL_OUTLINE_FAINT, length(view))) * t.detail;
        if (t.inBlock.y == 0 || t.inBlock.x == 0) {
            bodyA = mix(bodyA, shade[0].a, outline);
        } else if (t.inBlock.y == 15) {
            bodyA = mix(bodyA, shade[4].a, 0.7 * outline);
        }
    }
    return bodyA;
}

vec4 wallBlocks(vec4 shade[5], WallTexel t, float tone, vec3 view) {
    if (t.detail > 0.005) {
        float grain = wallLut(t.qi).r;
        tone += (grain - 0.5) * WALL_GRAIN * t.detail;
    }
    vec4 body = wallToneShade(shade, tone);
    if (t.detail > 0.005) {
        float outline = mix(WALL_OUTLINE_FAR, 1.0, 1.0 - smoothstep(WALL_OUTLINE_CLEAR, WALL_OUTLINE_FAINT, length(view))) * t.detail;
        if (t.inBlock.y == 0 || t.inBlock.x == 0) {
            body = mix(body, shade[0], outline);
        } else if (t.inBlock.y == 15) {
            body = mix(body, shade[4], 0.7 * outline);
        }
    }
    return body;
}

float wallReach(vec3 view, float fadeEnd, float pale) {
    float away = length(view);
    return mix(1.0, pale, wallEase(WALL_PALE_START, WALL_PALE_END, away))
         * (1.0 - wallEase(WALL_FADE_START * fadeEnd, fadeEnd, away));
}

// The Nether's wall: rising heat blobs, glowing block seams, and rising embers.
vec4 wallNetherField(vec4 coord, vec3 view, float fromTop, float fromBottom, float fadeEnd, float gameTime) {
    float reach = wallReach(view, fadeEnd, WALL_PALE);
    if (reach <= 0.005) {
        return vec4(0.0);
    }
    float away = length(view);
    WallTexel t = wallTexel(coord, view);
    vec2 middle = t.q + 0.5;
    float depth = wallDepth(fromTop + t.middle, fromBottom - t.middle, WALL_ROOM);
    float emberShow = wallSnowShows(fromTop + t.middle, fromBottom - t.middle, WALL_SNOW_IN);

    float ember = 0.0;
    float emberW = 1.0 - smoothstep(42.0, 72.0, away);
    if (emberShow > 0.005 && emberW > 0.005) {
        vec2 up = vec2(t.at.x, -t.at.y);
        float nearE = wallFlakes(up, gameTime, 16.0, 26.0, 0.30, 1, 0.9, 41) * emberW;
        float farW = 1.0 - smoothstep(24.0, 44.0, away);
        float farE = farW > 0.005 && nearE < farW ? wallFlakes(up, gameTime, 16.0, 12.0, 0.40, 0, 0.6, 42) * farW : 0.0;
        float embers = max(nearE, farE);
        if (embers > 0.005) {
            float lit = smoothstep(0.42, 0.66, wallLutSmooth(vec2(middle.x * 0.4 + 17.0, middle.y * 0.2857 + gameTime * 1024.0 + 61.0)).g);
            ember = embers * lit * emberShow * (0.45 + 0.55 * t.detail);
        }
    }
    if (depth <= 0.001) {
        return ember > 0.005 ? vec4(WALL_NETHER_EMBER, min(0.90 * ember * (1.0 + 0.2 * t.close), 0.97) * reach) : vec4(0.0);
    }

    bool onEdge = t.detail > 0.005 && (t.inBlock.y == 0 || t.inBlock.x == 0);
    #ifdef OIT_TRANSMITTANCE
    float bodyA = wallBlocksAlpha(WALL_NETHER_SHADE, t, view);
    if (onEdge) {
        ivec2 bp = t.qi >> 4;
        float jr = wallLut(ivec2(bp.x * 17 + 31, bp.y * 23 + 47)).r;
        bool seamed = (t.inBlock.y == 0 && jr < 0.125) || (t.inBlock.x == 0 && fract(jr * 8.0) < 0.125);
        if (seamed) {
            float heat = wallLutSmooth(vec2(middle.x * 0.2 + 83.0, middle.y * 0.25 - gameTime * 1920.0 + 19.0)).b;
            bodyA += 0.10 * t.detail * smoothstep(0.35, 0.75, heat);
        }
    }
    float alpha = mix(bodyA * wallEase(0.0, 3.0, depth), 0.90, ember);
    return vec4(0.0, 0.0, 0.0, min(alpha * (1.0 + 0.2 * t.close), 0.97) * reach);
    #else
    float heat = wallLutSmooth(vec2(middle.x * 0.2 + 83.0, middle.y * 0.25 - gameTime * 1920.0 + 19.0)).b;
    float glow = smoothstep(0.35, 0.75, heat);
    float blobs = wallBlobs(
        away,
        middle * 1.3333 - vec2(0.0, gameTime * 2432.0),
        middle * 0.8 + vec2(gameTime * 512.0, -gameTime * 1024.0));
    vec4 body = wallBlocks(WALL_NETHER_SHADE, t, 0.5 + (blobs - 0.5) * WALL_MOTTLE + (heat - 0.5) * 0.5, view);
    if (onEdge) {
        ivec2 bp = t.qi >> 4;
        float jr = wallLut(ivec2(bp.x * 17 + 31, bp.y * 23 + 47)).r;
        bool seamed = (t.inBlock.y == 0 && jr < 0.125) || (t.inBlock.x == 0 && fract(jr * 8.0) < 0.125);
        if (seamed) {
            float seam = t.detail * glow;
            body.rgb = mix(body.rgb, WALL_NETHER_GLOW, 0.65 * seam);
            body.a += 0.10 * seam;
        }
    }
    vec3 colour = mix(body.rgb, WALL_NETHER_EMBER, min(1.0, 1.6 * ember));
    float alpha = mix(body.a * wallEase(0.0, 3.0, depth), 0.90, ember);
    return vec4(colour, min(alpha * (1.0 + 0.2 * t.close), 0.97) * reach);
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

vec4 wallEndEnvelope(
    float depth, float moteShow, float reach, float voidFade, float close,
    vec4 body, float rawMote, float rawStars
) {
    float mote = rawMote * moteShow;
    if (depth <= 0.001) {
        return mote > 0.005 ? vec4(WALL_END_MOTE, min(0.90 * 0.8 * mote * (1.0 + 0.2 * close), 0.97) * voidFade * reach) : vec4(0.0);
    }
    float bodyMask = wallEase(0.0, 3.0, depth);
    float stars = rawStars * bodyMask;
    float alpha = mix(body.a * bodyMask, 0.90, max(0.8 * mote, stars));
    #ifdef OIT_TRANSMITTANCE
    return vec4(0.0, 0.0, 0.0, min(alpha * (1.0 + 0.2 * close), 0.97) * voidFade * reach);
    #else
    vec3 colour = mix(mix(body.rgb, WALL_END_MOTE, 0.8 * mote), WALL_END_STAR, min(1.0, 1.4 * stars));
    return vec4(colour, min(alpha * (1.0 + 0.2 * close), 0.97) * voidFade * reach);
    #endif
}

// The End's wall, evaluating noise, stars and motes once even when two bands overlap.
vec4 wallEndField(
    vec4 coord, vec3 view, float gameTime,
    bool has1, float fromTop1, float fromBottom1, float fadeEnd1, float mask1,
    bool has2, float fromTop2, float fromBottom2, float fadeEnd2, float mask2
) {
    float reach1 = has1 ? wallReach(view, fadeEnd1, WALL_PALE) * mask1 : 0.0;
    float reach2 = has2 ? wallReach(view, fadeEnd2, WALL_PALE) * mask2 : 0.0;
    bool act1 = reach1 > 0.005;
    bool act2 = reach2 > 0.005;
    if (!act1 && !act2) {
        return vec4(0.0);
    }
    float voidFade = wallEase(0.0, WALL_END_SINK, coord.y - (WALL_END_FLOOR - WALL_END_SINK));
    if (voidFade <= 0.005) {
        return vec4(0.0);
    }
    float away = length(view);
    WallTexel t = wallTexel(coord, view);
    vec2 middle = t.q + 0.5;
    float far = 0.45 + 0.55 * t.detail;

    float depth1 = act1 ? wallDepth(fromTop1 + t.middle, fromBottom1 - t.middle, WALL_ROOM) : 0.0;
    float moteShow1 = act1 ? wallSnowShows(fromTop1 + t.middle, fromBottom1 - t.middle, WALL_SNOW_IN) : 0.0;
    float depth2 = act2 ? wallDepth(fromTop2 + t.middle, fromBottom2 - t.middle, WALL_ROOM) : 0.0;
    float moteShow2 = act2 ? wallSnowShows(fromTop2 + t.middle, fromBottom2 - t.middle, WALL_SNOW_IN) : 0.0;

    float maxDepth = max(depth1, depth2);
    float maxMoteShow = max(moteShow1, moteShow2);

    float moteW = 1.0 - smoothstep(30.0, 55.0, away);
    float rawMote = maxMoteShow > 0.005 && moteW > 0.005
        ? wallFlakes(vec2(t.at.x, -t.at.y), gameTime, 16.0, 30.0, 0.25, 0, 0.35, 51) * far * moteW
        : 0.0;
    if (maxDepth <= 0.001) {
        if (rawMote <= 0.005) {
            return vec4(0.0);
        }
        float a1 = act1 ? min(0.90 * 0.8 * rawMote * moteShow1 * (1.0 + 0.2 * t.close), 0.97) * voidFade * reach1 : 0.0;
        float a2 = act2 ? min(0.90 * 0.8 * rawMote * moteShow2 * (1.0 + 0.2 * t.close), 0.97) * voidFade * reach2 : 0.0;
        return vec4(WALL_END_MOTE, max(a1, a2));
    }

    #ifdef OIT_TRANSMITTANCE
    vec4 body = vec4(0.0, 0.0, 0.0, wallBlocksAlpha(WALL_END_SHADE, t, view));
    #else
    float tide = wallLutSmooth(vec2(middle.x * 0.0625 - gameTime * 512.0 + 41.0, middle.y * 0.0833 + 79.0)).b;
    float blobs = wallBlobs(
        away,
        middle * 1.3333 + vec2(gameTime * 1664.0, 0.0),
        middle * 0.8 + vec2(-gameTime * 512.0, gameTime * 512.0));
    vec4 body = wallBlocks(WALL_END_SHADE, t, 0.5 + (blobs - 0.5) * WALL_MOTTLE + (tide - 0.5) * 0.5, view);
    #endif

    float starW = 1.0 - smoothstep(35.0, 65.0, away);
    float rawStars = starW > 0.005 ? wallStars(t.q, gameTime, 0.0, 0.10, 61) * far * starW : 0.0;

    vec4 c1 = act1 ? wallEndEnvelope(depth1, moteShow1, reach1, voidFade, t.close, body, rawMote, rawStars) : vec4(0.0);
    if (!act2) {
        return c1;
    }
    vec4 c2 = wallEndEnvelope(depth2, moteShow2, reach2, voidFade, t.close, body, rawMote, rawStars);
    float alpha = max(c1.a, c2.a);
    #ifdef OIT_TRANSMITTANCE
    return vec4(0.0, 0.0, 0.0, alpha);
    #else
    vec3 rgb = (c1.rgb * c1.a + c2.rgb * c2.a) / max(c1.a + c2.a, 0.0001);
    return vec4(rgb, alpha);
    #endif
}

const float WALL_SKY_FADE = 48.0;
const float WALL_FLOAT_START = 22.0;
const float WALL_FLOAT_FULL = 28.0;
const float WALL_FLOAT_WIDE = 12.0;
const float WALL_FLOAT_EDGE = 24.0;
const float WALL_FLOAT_FAR = 48.0;

#ifdef OIT_DEPTH_BOUNDS
// Fast band + reach bounds check for OIT_DEPTH_BOUNDS: skips all LUT fetches, noise, and snow.
bool wallInBounds(int look, bool skyActive, bool floatAllowed, vec4 coord, vec3 view, vec2 ground, vec3 span) {
    if (look == WALL_END && coord.y <= WALL_END_FLOOR - WALL_END_SINK) {
        return false;
    }
    float camera = coord.y - view.y;
    float feet = camera - WALL_EYE;
    bool knownGround = ground.x > -100000.0;
    float under = knownGround ? ground.x : feet;
    float above = look == WALL_SNOW ? WALL_OVERWORLD_ABOVE : WALL_ABOVE;

    float groundTop = under + above + ground.y;
    float upperEnd = span.y / max(span.x, 0.0001);
    float lowerEnd = span.z / max(1.0 - span.x, 0.0001);
    float baseTop = (look != WALL_NETHER && floatAllowed && feet > under + WALL_FLOAT_START)
        ? max(groundTop, feet + above)
        : groundTop;
    float sky = skyActive ? wallEase(baseTop + 8.0, baseTop + 48.0, upperEnd) : 0.0;
    float top = mix(groundTop, max(groundTop, upperEnd), sky);
    float knownBottom = under - WALL_BELOW;
    float groundBottom = knownGround ? knownBottom : mix(knownBottom, min(knownBottom, lowerEnd), sky);

    float horizAway = length(coord.zw);
    float reachAway = look == WALL_SNOW ? horizAway : length(view);
    if (coord.y <= top && coord.y >= groundBottom && horizAway <= WALL_FADE_END && reachAway < WALL_FADE_END) {
        return true;
    }

    if (look != WALL_NETHER) {
        if (feet < under - 2.0) {
            float caveMask = wallEase(2.0, 5.0, under - feet) * (1.0 - wallEase(8.0, 18.0, abs(view.x)));
            if (caveMask > 0.005 && coord.y <= feet + above && coord.y >= feet - WALL_BELOW && horizAway <= 25.0 && reachAway < 25.0) {
                return true;
            }
        } else if (floatAllowed && feet > under + WALL_FLOAT_START) {
            float floatMask = wallEase(WALL_FLOAT_START, WALL_FLOAT_FULL, feet - under)
                            * (1.0 - wallEase(WALL_FLOAT_WIDE, WALL_FLOAT_EDGE, abs(view.x)))
                            * (1.0 - sky);
            if (floatMask > 0.005 && coord.y <= feet + above && coord.y >= feet - WALL_BELOW && horizAway <= WALL_FLOAT_FAR && reachAway < WALL_FLOAT_FAR) {
                return true;
            }
        }
    }
    return false;
}
#endif

// The wall's contour: a steady band on the ground under the panel, plus optional cave or floating band.
vec4 wallBand(int look, bool skyActive, bool floatAllowed, vec4 coord, vec3 view, vec2 ground, vec3 span, float gameTime) {
    float camera = coord.y - view.y;
    float feet = camera - WALL_EYE;
    bool knownGround = ground.x > -100000.0;
    float under = knownGround ? ground.x : feet;
    float above = look == WALL_SNOW ? WALL_OVERWORLD_ABOVE : WALL_ABOVE;

    float groundTop = under + above + ground.y;
    float fadeEnd = WALL_FADE_END;

    float upperEnd = span.y / max(span.x, 0.0001);
    float lowerEnd = span.z / max(1.0 - span.x, 0.0001);
    float baseTop = (look != WALL_NETHER && floatAllowed && feet > under + WALL_FLOAT_START)
        ? max(groundTop, feet + above)
        : groundTop;
    float sky = skyActive ? wallEase(baseTop + 8.0, baseTop + 48.0, upperEnd) : 0.0;
    float top = mix(groundTop, max(groundTop, upperEnd), sky);
    float knownBottom = under - WALL_BELOW;
    float groundBottom = knownGround ? knownBottom : mix(knownBottom, min(knownBottom, lowerEnd), sky);

    float horizAway = length(coord.zw);
    float fromTop = top - coord.y;
    float fromBottom = coord.y - groundBottom;
    bool hasField = fromTop >= 0.0 && fromBottom >= 0.0 && horizAway <= fadeEnd;
    float fieldMask = hasField ? mix(1.0, wallEase(0.0, WALL_SKY_FADE, fromTop), sky) : 0.0;

    if (look == WALL_NETHER) {
        if (!hasField || fieldMask <= 0.005) {
            return vec4(-1.0);
        }
        vec4 field = wallNetherField(coord, view, fromTop, fromBottom, fadeEnd, gameTime);
        field.a *= fieldMask;
        return field.a < 0.012 ? vec4(-1.0) : field;
    }

    bool hasLocal = false;
    float lFromTop = 0.0;
    float lFromBottom = 0.0;
    float lFadeEnd = WALL_FLOAT_FAR;
    float localMask = 0.0;
    if (feet < under - 2.0) {
        float caveMask = wallEase(2.0, 5.0, under - feet) * (1.0 - wallEase(8.0, 18.0, abs(view.x)));
        lFromTop = feet + above - coord.y;
        lFromBottom = coord.y - (feet - WALL_BELOW);
        if (caveMask > 0.005 && lFromTop >= 0.0 && lFromBottom >= 0.0 && horizAway <= 25.0) {
            hasLocal = true;
            lFadeEnd = 25.0;
            localMask = caveMask;
        }
    } else if (floatAllowed && feet > under + WALL_FLOAT_START) {
        float floatMask = wallEase(WALL_FLOAT_START, WALL_FLOAT_FULL, feet - under)
                        * (1.0 - wallEase(WALL_FLOAT_WIDE, WALL_FLOAT_EDGE, abs(view.x)))
                        * (1.0 - sky);
        lFromTop = feet + above - coord.y;
        lFromBottom = coord.y - (feet - WALL_BELOW);
        if (floatMask > 0.005 && lFromTop >= 0.0 && lFromBottom >= 0.0 && horizAway <= WALL_FLOAT_FAR) {
            hasLocal = true;
            lFadeEnd = WALL_FLOAT_FAR;
            localMask = floatMask;
        }
    }

    if (!hasField && !hasLocal) {
        return vec4(-1.0);
    }

    vec4 result = look == WALL_END
        ? wallEndField(coord, view, gameTime, hasField, fromTop, fromBottom, fadeEnd, fieldMask, hasLocal, lFromTop, lFromBottom, lFadeEnd, localMask)
        : wallField(coord, view, gameTime, hasField, fromTop, fromBottom, fadeEnd, fieldMask, hasLocal, lFromTop, lFromBottom, lFadeEnd, localMask);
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
    // nordtal: fogReach thins the fog on a wall that would be lost in it, see WALL_NETHER_FOG
    float spherical = wall ? length(wallView) * fogReach : sphericalVertexDistance;
    float cylindrical = wall ? max(length(wallView.xz), abs(wallView.y)) * fogReach : cylindricalVertexDistance;
    return apply_fog(color, spherical, cylindrical, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, fogColor);
}
#endif

void main() {
    // nordtal: identify wall fragments by flat vertex look ID and atlas tile bounds without fetching Sampler0
    int wallLookId = wallMeta.x & 15;
    int wallMode = wallMeta.x >> 4;
    bool wallSkyActive = wallMode == 2;
    bool wallFloatAllowed = wallMode >= 1;
    ivec2 pixel = ivec2(floor(texCoord0 * vec2(textureSize(Sampler0, 0))));
    bool wall = wallLookId != WALL_NONE
        && all(greaterThanEqual(pixel, wallMeta.yz))
        && all(lessThan(pixel, wallMeta.yz + WALL_LUT_SIZE));
    vec4 color;

    if (wall) {
        #ifdef OIT_DEPTH_BOUNDS
        if (!wallInBounds(wallLookId, wallSkyActive, wallFloatAllowed, wallCoord, wallView, wallGround, wallSpan)) {
            discard;
        }
        executeAlphaOnlyPhase(gl_FragCoord.z, 0.5 * ColorModulator.a);
        return;
        #endif
        color = wallBand(wallLookId, wallSkyActive, wallFloatAllowed, wallCoord, wallView, wallGround, wallSpan, GameTime);
        color.a *= ColorModulator.a;
        if (color.a < 0.012) {
            discard;
        }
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
    fragColor = calculateFinalColor(color, wall, wallLookId == WALL_NETHER ? WALL_NETHER_FOG : 1.0);
    #endif
}
