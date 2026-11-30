#version 330
#extension GL_ARB_separate_shader_objects : require

// Vanilla 26.3 core/item.fsh plus the Nordtal border wall.
// A fragment whose texel carries a marker colour is drawn as that wall's field; every other
// fragment takes the vanilla path, unchanged. Every Nordtal line is marked "nordtal".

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
layout(location = 7) in vec4 wallCoord; // nordtal, from item.vsh
layout(location = 8) in vec3 wallView;  // nordtal, from item.vsh
layout(location = 9) in vec2 wallGround; // nordtal, from item.vsh
layout(location = 10) in vec3 wallSpan; // nordtal, from item.vsh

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

uint wallHash(uint x) {
    x ^= x >> 16u;
    x *= 0x7feb352du;
    x ^= x >> 15u;
    x *= 0x846ca68bu;
    x ^= x >> 16u;
    return x;
}

uint wallHash2(int a, int b) {
    return wallHash(uint(a) * 0x9e3779b9u + wallHash(uint(b) + 0x51ed270bu));
}

float wallUnit(uint h) {
    return float(h >> 8u) / 16777216.0;
}

float wallRandom(int a, int b) {
    return wallUnit(wallHash2(a, b));
}

int wallWrap(float value, float period) {
    return int(value - period * floor(value / period));
}

// Smooth value noise (quintic interpolation) on a grid that repeats after `period` cells in x and
// in y, so a drift of whole periods per day of GameTime loops without a jump.
float wallNoise(vec2 at, vec2 period, int seed) {
    vec2 cell = floor(at);
    vec2 t = at - cell;
    t = t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
    int x0 = wallWrap(cell.x, period.x);
    int x1 = wallWrap(cell.x + 1.0, period.x);
    int y0 = wallWrap(cell.y, period.y) + seed * 4096;
    int y1 = wallWrap(cell.y + 1.0, period.y) + seed * 4096;
    return mix(mix(wallRandom(x0, y0), wallRandom(x1, y0), t.x), mix(wallRandom(x0, y1), wallRandom(x1, y1), t.x), t.y);
}

// Distance-faded two-octave body mottling shared by Overworld, Nether and End walls.
float wallBlobs(float away, vec2 fineAt, vec2 finePeriod, int fineSeed, vec2 broadAt, vec2 broadPeriod, int broadSeed) {
    float broadW = 1.0 - smoothstep(35.0, 60.0, away);
    if (broadW <= 0.005) {
        return 0.5;
    }
    float fineW = 1.0 - smoothstep(18.0, 35.0, away);
    float b1 = fineW > 0.005 ? mix(0.5, wallNoise(fineAt, finePeriod, fineSeed), fineW) : 0.5;
    float b2 = wallNoise(broadAt, broadPeriod, broadSeed);
    return mix(0.5, 0.55 * b1 + 0.45 * b2, broadW);
}

// 0 at a, 1 at b, with no slope and no bend at either end: the softest way in and out.
float wallEase(float a, float b, float x) {
    float t = clamp((x - a) / (b - a), 0.0, 1.0);
    return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
}

// The wall's depth below its upper end in blocks, 0 to WALL_TOP, out of the fragment's place in the
// band: fromTop blocks below its upper end and fromBottom above its lower end. The wall's upper end
// lies room blocks below the band's, so the room above it holds flakes only. At the band's lower end
// the same value runs from 0 at the end to WALL_TOP WALL_BOTTOM blocks above it, so every fade laid
// over the depth also closes the band below, only faster.
float wallDepth(float fromTop, float fromBottom, float room) {
    return min(clamp(fromTop - room, 0.0, WALL_TOP), clamp(fromBottom * (WALL_TOP / WALL_BOTTOM), 0.0, WALL_TOP));
}

// How much of a flake shows at this depth below the band's upper end: none at the band's upper end,
// all of it snowIn blocks below, still in the room above the wall, and all of it from there until
// the last WALL_SNOW_OUT blocks of the band.
float wallSnowShows(float fromTop, float fromBottom, float snowIn) {
    return wallEase(0.0, snowIn, fromTop) * wallEase(0.0, WALL_SNOW_OUT, fromBottom);
}

// How many screen pixels one texel (a sixteenth of a block) covers, x: along the wall, y: upwards.
// view is the fragment's place seen from the camera: x along the wall, y up, z at a right angle to
// it. Looking down the wall's length, or down its face from above, a texel shrinks below a pixel;
// texel-sized detail is faded out there instead of flickering. It assumes the default field of
// view; no derivatives, because the client check runs on software rendering.
vec2 wallTexelSize(vec3 view) {
    float focal = 0.7 * max(ScreenSize.y, 720.0);
    return focal / (16.0 * max(dot(view, view), 0.0001)) * vec2(length(view.yz), length(view.xz));
}

// The snowflake sprites, pixel art, all small: nothing is larger than these, at no distance. Each
// is 1 or 3 texels square and the same when turned upside down, so only its upper row and the
// middle row are stored: 8 bits a row, the top row lowest.
//   0 a dot (1 texel)    1 a flake (4 texels)    2 the same with its middle closed (5 texels)
//      #                    .#.                     .#.
//                           #.#                     ###
//                           .#.                     .#.
const uint WALL_SPRITE[3] = uint[3](0x01u, 0x0502u, 0x0702u);
const int WALL_SPRITE_SIZE[3] = int[3](1, 3, 3);

float wallSprite(int kind, ivec2 p) {
    int size = WALL_SPRITE_SIZE[kind];
    if (p.x < 0 || p.y < 0 || p.x >= size || p.y >= size) {
        return 0.0;
    }
    return float((WALL_SPRITE[kind] >> uint(min(p.y, size - 1 - p.y) * 8 + p.x)) & 1u);
}

// Roughly a standard normal value out of one hash: the sum of its four bytes.
float wallNormal(uint h) {
    return (float(h & 255u) + float((h >> 8u) & 255u) + float((h >> 16u) & 255u) + float(h >> 24u) - 510.0) / 147.8;
}

// The flakes of one lane of a layer, see wallFlakes(). across and height are the fragment's place
// in texels; the flake may reach up to two texels into the next lane. 1 on a texel of a flake.
float wallLane(float across, float height, float laneAt, float gameTime, float lane, float cell, float share, int kind, float pace, int seed) {
    int column = wallWrap(laneAt, 4096.0) + seed * 8192;
    uint c = wallHash2(column, 1);
    uint c2 = wallHash(c ^ 0x5bd1e995u);
    uint c3 = wallHash(c2 ^ 0x1b873593u);
    float loops = max(1.0, floor((3000.0 + 1536.0 * clamp(wallNormal(c), -1.5, 1.5)) * pace / cell + 0.5));
    float lanes = floor(3840.0 * wallNormal(c2) * pace / lane + 0.5);
    float fallen = gameTime * loops * cell + float(c3 & 65535u) / 65536.0 * cell;
    float drifted = gameTime * lanes * lane + float(c3 >> 16u) / 65536.0 * lane;
    float y = height + fallen;
    float cellAt = floor(y / cell);
    uint h = wallHash2(column, wallWrap(cellAt, loops) + 16);
    if (float(h & 255u) >= share * 256.0) {
        return 0.0;
    }
    int pick = kind;
    if (kind == 1 && ((h >> 8u) & 7u) % 3u == 0u) {
        pick = 1 + (int(floor(gameTime * 1800.0 + float((h >> 11u) & 7u) / 8.0)) & 1);
    }
    int size = WALL_SPRITE_SIZE[pick];
    // its place in the lane, drifting around it as vanilla's flakes drift around their column
    float left = float((h >> 14u) & 255u) / 256.0 * lane + drifted;
    left -= lane * floor(left / lane);
    float low = 1.0 + floor(float((h >> 22u) & 255u) / 256.0 * (cell - float(size) - 1.0));
    return wallSprite(pick, ivec2(floor(vec2(across - laneAt * lane - left, y - cellAt * cell - low))));
}

// One layer of falling flakes, in texels (sixteenths of a block), moving as vanilla's snowfall
// does. Vanilla draws its snow one block column at a time, and every column has a constant fall
// and a constant drift sideways of its own: 0.156 + 0.08 g blocks a second down and 0.2 g blocks
// a second sideways, g a standard normal value, from a random start. A flake that drifts out of
// one side of its column comes back in on the other. Here the wall is cut into lanes of `lane`
// texels that are those columns, with the same numbers times `pace`: a layer with a higher pace
// is a column nearer to the eye. A lane is cut into cells of `cell` texels, and `share` of them
// hold one flake, at a place of its own. `kind` 0 is a layer of single texels. `kind` 1 is a layer
// of flakes of 4 texels, of which one in three closes and opens its middle (4 texels, then 5) 1.5
// times a second. Fall and drift are whole cells and whole lanes per day of GameTime, so nothing
// jumps at the wrap. The flakes move smoothly, as vanilla's do, and keep their texels' size.
// Returns 1 on a texel of a flake. A flake is flat: one colour, no shadow.
float wallFlakes(vec2 texel, float gameTime, float lane, float cell, float share, int kind, float pace, int seed) {
    float across = texel.x + float((seed * 7) & 15);   // every layer's lanes begin elsewhere
    float laneAt = floor(across / lane);
    float flakes = wallLane(across, texel.y, laneAt, gameTime, lane, cell, share, kind, pace, seed);
    if (kind == 1 && across - laneAt * lane < 3.0) {   // a flake of the lane before may reach in, whole
        flakes = max(flakes, wallLane(across, texel.y, laneAt - 1.0, gameTime, lane, cell, share, kind, pace, seed));
    }
    return flakes;
}

// All the snow on the wall, small, falling as vanilla's snowfall does: a near layer of 4-texel
// flakes, then two of single texels, each slower and the last fainter. Each layer fades out smoothly
// with distance once its texels shrink below a screen pixel, skipping its hash work at flight range.
float wallSnow(vec2 texel, float gameTime, float away) {
    float snow = 0.0;
    float nearW = 1.0 - smoothstep(28.0, 48.0, away);
    if (nearW > 0.005) {
        snow = max(snow, wallFlakes(texel, gameTime, 16.0, 18.0, 0.56, 1, 1.4, 31) * nearW);
    }
    float midW = 1.0 - smoothstep(18.0, 32.0, away);
    if (midW > 0.005) {
        snow = max(snow, wallFlakes(texel, gameTime, 16.0, 8.0, 0.65, 0, 1.0, 32) * midW);
    }
    float farW = 1.0 - smoothstep(12.0, 22.0, away);
    if (farW > 0.005) {
        snow = max(snow, 0.5 * wallFlakes(texel, gameTime, 16.0, 7.0, 0.70, 0, 0.65, 33) * farW);
    }
    return snow;
}

// The wall's look: a body of pixel-art ice below, rays of light above, everything on the world's
// texel grid, 16 texels a block; a texel is flat in colour.

// The five shades of the body, darkest first, each with its alpha.
const vec4 WALL_SHADE[5] = vec4[5](
    vec4(vec3(22.0, 38.0, 108.0) / 255.0, 0.70),   // #16266C  a block's outline, close up
    vec4(vec3(34.0, 62.0, 146.0) / 255.0, 0.62),   // #223E92  also the faintest ray
    vec4(vec3(52.0, 90.0, 180.0) / 255.0, 0.57),   // #345AB4  the logo's middle blue, the most common
    vec4(vec3(74.0, 118.0, 214.0) / 255.0, 0.57),  // #4A76D6  also the strongest ray
    vec4(vec3(124.0, 160.0, 244.0) / 255.0, 0.64)  // #7CA0F4  a block's upper row, a bright column
);
const vec3 WALL_LIGHT = vec3(196.0, 212.0, 255.0) / 255.0;  // #C4D4FF  light that climbs a column
const vec3 WALL_SPARK = vec3(222.0, 232.0, 255.0) / 255.0;  // #DEE8FF  light on a bright column
const vec3 WALL_FLAKE = vec3(240.0, 245.0, 255.0) / 255.0;  // #F0F5FF  a flake, every texel of it

const float WALL_MOTTLE = 1.45;      // how far the blobs spread over the three middle shades
const float WALL_GRAIN = 0.16;       // how much a single texel may differ from its blob
const float WALL_FOLD_LIFT = 0.36;   // how much a strong fold of the curtain lifts the body's shade below it
const float WALL_RAY_LOW = 0.58;     // the alpha of the faintest ray
const float WALL_RAY_HIGH = 0.80;    // and of the strongest
const float WALL_TOP_HIGH = 0.05;    // blocks below the wall's upper end where the tallest ray begins
const float WALL_TOP_LOW = 2.4;      // and where the shortest one begins
const float WALL_TAIL = 1.0;         // blocks over which a ray comes in below its beginning, at least; up to twice that
const float WALL_BODY_HIGH = 1.6;    // blocks below the upper end where the first column turns from ray into body
const float WALL_BODY_LOW = 2.5;     // and where the last one starts to
const float WALL_BODY_LENGTH = 0.8;  // blocks a column takes for that turn
const float WALL_GAPS = 0.12;        // the share of columns that are a gap among the rays
const float WALL_BRIGHT = 0.06;      // the share of columns that are a bright column
const float WALL_PULSES = 0.11;      // the share of a column's cells that carry a light
const float WALL_PULSE_BODY = 0.8;   // how strong a light is in the body; among the rays it is 1
const float WALL_OUTLINE_CLEAR = 3.0; // blocks from the camera within which a block's outline is clear
const float WALL_OUTLINE_FAINT = 7.0; // and beyond which it is faint
const float WALL_OUTLINE_FAR = 0.22;  // how much of the outline is left there
const float WALL_FLAKE_ALPHA = 0.96;

// coord: x = blocks along the wall, y = world height, zw = horizontal offset from the camera.
// view: the same place seen from the camera (along the wall, up, at a right angle to it).
// fromTop, fromBottom: blocks below the band's upper end and above its lower end. fadeEnd: blocks
// from the camera where the wall has faded out at this height. gameTime: 0 to 1 in 1200 seconds.
vec4 wallField(vec4 coord, vec3 view, float fromTop, float fromBottom, float fadeEnd, float gameTime) {
    float away = length(coord.zw);
    float reach = mix(1.0, WALL_PALE, wallEase(WALL_PALE_START, WALL_PALE_END, away))
                * (1.0 - wallEase(WALL_FADE_START * fadeEnd, fadeEnd, away));
    if (reach <= 0.005) {
        return vec4(0.0);
    }

    vec2 texel = coord.xy * 16.0;
    vec2 q = floor(texel);
    vec2 size = wallTexelSize(view);
    float detail = smoothstep(0.6, 1.6, min(size.x, size.y));
    float columns = smoothstep(0.6, 1.6, size.x);
    float close = 1.0 - smoothstep(WALL_NEAR_START, WALL_NEAR_END, away);
    float middle = (texel.y - q.y - 0.5) / 16.0 * smoothstep(0.6, 1.6, size.y);
    float depth = wallDepth(fromTop + middle, fromBottom - middle, WALL_OVERWORLD_ROOM);
    float snowShow = wallSnowShows(fromTop + middle, fromBottom - middle, WALL_OVERWORLD_SNOW_IN);

    // Above the wall body only falling snow can appear, so skip curtain, rays, blobs and pulses.
    if (depth <= 0.001) {
        if (snowShow <= 0.005) {
            return vec4(0.0);
        }
        float snow = wallSnow(texel, gameTime, away) * snowShow * (0.45 + 0.55 * detail);
        return vec4(WALL_FLAKE, min(WALL_FLAKE_ALPHA * snow * (1.0 + 0.2 * close), 0.97) * reach);
    }

    #ifdef OIT_ALPHA_ONLY
    // Beyond 60 blocks with sub-pixel detail and columns, solid/rise equal 1, blobs/fold equal 0.5 and snow is 0.
    if (depth >= 4.5 && detail <= 0.005 && columns <= 0.005 && away >= 60.0) {
        float alpha = WALL_SHADE[2].a + 0.2 * 0.02 * WALL_PULSE_BODY;
        return vec4(0.0, 0.0, 0.0, min(alpha * (1.0 + 0.2 * close), 0.97) * reach);
    }
    #endif

    int column = wallWrap(q.x, 65536.0);
    float own = 0.5;
    float own2 = 0.5;
    float own3 = 0.5;
    float gap = 0.0;
    float bright = 0.0;
    if (columns > 0.005) {
        uint h = wallHash2(column, 91);
        own = wallUnit(h);
        own2 = float(h & 255u) / 255.0;
        uint h2 = wallHash(h ^ 0x2c1b3c6du);
        float kind = wallUnit(h2);
        own3 = float(h2 & 255u) / 255.0;
        gap = (kind < WALL_GAPS ? 1.0 : 0.0) * columns;
        bright = (kind > 1.0 - WALL_BRIGHT ? 1.0 : 0.0) * columns;
    }

    float turn = mix(WALL_BODY_HIGH, WALL_BODY_LOW, mix(0.5, own3, columns));
    float solid = wallEase(turn, turn + WALL_BODY_LENGTH, depth);

    // Curtain waves: drop higher-frequency octaves smoothly once sub-pixel, and skip deep far body.
    float fold = 0.5;
    if (solid < 0.995 || depth < 4.5 || away < 36.0) {
        float x = mix(coord.x, (q.x + 0.5) / 16.0, columns);
        float fold1 = wallNoise(vec2(x / 3.2 - gameTime * 600.0, gameTime * 300.0), vec2(600.0, 300.0), 1);
        float fold2W = 1.0 - smoothstep(32.0, 56.0, away);
        float fold2 = fold2W > 0.005
            ? mix(0.5, wallNoise(vec2(x / 1.25 + gameTime * 1200.0, gameTime * 420.0 + 17.5), vec2(1200.0, 420.0), 2), fold2W)
            : 0.5;
        float fold3 = columns > 0.005
            ? mix(0.5, wallNoise(vec2(x / 0.5 - gameTime * 3600.0, gameTime * 600.0 + 41.0), vec2(3600.0, 600.0), 5), columns)
            : 0.5;
        fold = smoothstep(0.24, 0.76, 0.52 * fold1 + 0.33 * fold2 + 0.15 * fold3);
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
            ray = vec4(
                mix(mix(WALL_SHADE[1].rgb, WALL_SHADE[3].rgb, level), WALL_SHADE[4].rgb, 0.45 * shimmer),
                mix(WALL_RAY_LOW, WALL_RAY_HIGH, level) * (0.78 + 0.22 * smoothstep(1.0, 3.0, depth)) * (0.85 + 0.25 * shimmer));
            ray = mix(ray, vec4(WALL_SHADE[4].rgb, 0.86), 0.8 * bright);
            ray.a *= 1.0 - gap * (0.62 - 0.32 * close);
        }
    }

    vec4 body = vec4(0.0);
    if (solid > 0.005) {
        float blobs = wallBlobs(
            away,
            vec2(q.x + 0.5, q.y + 0.5 - gameTime * 3600.0) / 6.0, vec2(4096.0, 300.0), 3,
            vec2(q.x + 0.5 + gameTime * 1200.0, q.y + 0.5 - gameTime * 2400.0) / 10.0, vec2(60.0, 120.0), 4);
        float tone = 0.5 + (blobs - 0.5) * WALL_MOTTLE + (fold - 0.5) * WALL_FOLD_LIFT;
        int plain = 1 + int(clamp(floor(tone * 3.0), 0.0, 2.0));
        body = WALL_SHADE[plain];
        if (detail > 0.005) {
            uint grain = wallHash2(column, wallWrap(q.y, 65536.0));
            int shade = 1 + int(clamp(floor((tone + (wallUnit(grain) - 0.5) * WALL_GRAIN) * 3.0), 0.0, 2.0));
            body = mix(body, WALL_SHADE[shade], detail);
            vec2 inBlock = q - 16.0 * floor(q / 16.0);
            float outline = mix(WALL_OUTLINE_FAR, 1.0, 1.0 - smoothstep(WALL_OUTLINE_CLEAR, WALL_OUTLINE_FAINT, length(view))) * detail;
            if (inBlock.y < 0.5 || inBlock.x < 0.5) {
                body = mix(body, WALL_SHADE[0], outline);
            } else if (inBlock.y > 14.5) {
                body = mix(body, WALL_SHADE[4], 0.7 * outline);
            }
        }
        body = mix(body, WALL_SHADE[4], 0.35 * bright);
    }

    vec3 colour = mix(ray.rgb, body.rgb, solid);
    float alpha = mix(ray.a, body.a, solid);

    float pulse = 0.02;
    if (columns > 0.005 && away < 40.0) {
        float climb = 480.0 + 120.0 * floor(own2 * 2.999);
        float y = q.y - floor(gameTime * climb * 24.0) + floor(own * 24.0);
        float cellAt = floor(y / 24.0);
        uint p = wallHash2(column + 131072, wallWrap(cellAt, climb));
        float rawPulse = 0.0;
        if (float(p & 255u) < WALL_PULSES * 256.0) {
            float below = 12.0 + float((p >> 8u) % 12u) - (y - cellAt * 24.0);
            float tail = 5.0 + float((p >> 12u) & 7u);
            rawPulse = below >= 0.0 && below < tail ? 1.0 - below / tail : 0.0;
        }
        pulse = mix(0.02, rawPulse * rawPulse * (0.4 + 0.6 * rawPulse), columns);
    }
    pulse *= mix(1.0, WALL_PULSE_BODY, solid);
    colour = mix(colour, mix(WALL_LIGHT, WALL_SPARK, bright), pulse);
    alpha = (alpha + 0.2 * pulse) * rise;

    if (snowShow > 0.005) {
        float snow = wallSnow(texel, gameTime, away) * snowShow * (0.45 + 0.55 * detail);
        colour = mix(colour, WALL_FLAKE, min(1.0, 2.0 * snow));
        alpha = mix(alpha, WALL_FLAKE_ALPHA, snow);
    }

    return vec4(colour, min(alpha * (1.0 + 0.2 * close), 0.97) * reach);
}

// The walls of the Nether and the End: each a body of blocks in its own palette, as the snow wall's
// body is, with rising embers or stationary stars and rising motes in place of falling snow. Both
// follow the same ground band, flight expansion and distance fade as the snow wall.

const float WALL_NETHER_FOG = 0.25;    // of its distance the Nether's fog counts on the wall, which glows by itself
const float WALL_END_FLOOR = 0.0;      // the End's lowest block height
const float WALL_END_SINK = 48.0;      // blocks below it over which the flight wall fades out into the void

// Muted reds to orange-reds, darkest first, each with its alpha, in the order of WALL_SHADE.
const vec4 WALL_NETHER_SHADE[5] = vec4[5](
    vec4(vec3(48.0, 20.0, 20.0) / 255.0, 0.68),    // #301414
    vec4(vec3(84.0, 38.0, 34.0) / 255.0, 0.60),    // #542622
    vec4(vec3(112.0, 52.0, 42.0) / 255.0, 0.56),   // #70342A
    vec4(vec3(138.0, 70.0, 50.0) / 255.0, 0.56),   // #8A4632
    vec4(vec3(164.0, 96.0, 64.0) / 255.0, 0.60)    // #A46040
);
const vec3 WALL_NETHER_GLOW = vec3(196.0, 122.0, 78.0) / 255.0;    // #C47A4E  a seam while heat passes
const vec3 WALL_NETHER_EMBER = vec3(226.0, 164.0, 116.0) / 255.0;  // #E2A474  an ember, every texel of it

// Muted purples to bluish purples, in the same order.
const vec4 WALL_END_SHADE[5] = vec4[5](
    vec4(vec3(28.0, 22.0, 52.0) / 255.0, 0.68),    // #1C1634
    vec4(vec3(50.0, 40.0, 92.0) / 255.0, 0.60),    // #32285C
    vec4(vec3(70.0, 58.0, 126.0) / 255.0, 0.56),   // #463A7E
    vec4(vec3(92.0, 80.0, 156.0) / 255.0, 0.56),   // #5C509C
    vec4(vec3(124.0, 114.0, 190.0) / 255.0, 0.60)  // #7C72BE
);
const vec3 WALL_END_STAR = vec3(206.0, 198.0, 240.0) / 255.0;  // #CEC6F0  a star at its brightest
const vec3 WALL_END_MOTE = vec3(168.0, 156.0, 220.0) / 255.0;  // #A89CDC  a mote that rises

// A fragment's texel on the world's grid, 16 a block, and how much of its detail a pixel still holds.
struct WallTexel {
    vec2 at;        // the fragment's place in texels
    vec2 q;         // its texel, fixed in the world
    vec2 inBlock;   // 0 to 15 in its block
    int column;
    uint grain;     // the texel's own number
    float detail;   // 1 where a texel covers a pixel or more, 0 where texels melt into their average
    float columns;  // the same for a texel column alone
    float close;    // 1 next to the camera, 0 beyond WALL_NEAR_END
    float middle;   // blocks from the fragment up to its texel's middle, so a fade is flat per texel
};

WallTexel wallTexel(vec4 coord, vec3 view) {
    WallTexel t;
    t.at = coord.xy * 16.0;
    t.q = floor(t.at);
    t.inBlock = t.q - 16.0 * floor(t.q / 16.0);
    t.column = wallWrap(t.q.x, 65536.0);
    t.grain = wallHash2(t.column, wallWrap(t.q.y, 65536.0));
    vec2 size = wallTexelSize(view);
    t.detail = smoothstep(0.6, 1.6, min(size.x, size.y));
    t.columns = smoothstep(0.6, 1.6, size.x);
    t.close = 1.0 - smoothstep(WALL_NEAR_START, WALL_NEAR_END, length(coord.zw));
    t.middle = (t.at.y - t.q.y - 0.5) / 16.0 * smoothstep(0.6, 1.6, size.y);
    return t;
}

// A body of blocks: tone picks one of the palette's three middle shades, a texel's grain may move
// it one shade, and every block has the outline the snow wall's blocks have, clear close up.
vec4 wallBlocks(vec4 shade[5], WallTexel t, float tone, vec3 view) {
    int plain = 1 + int(clamp(floor(tone * 3.0), 0.0, 2.0));
    int grained = 1 + int(clamp(floor((tone + (wallUnit(t.grain) - 0.5) * WALL_GRAIN) * 3.0), 0.0, 2.0));
    vec4 body = mix(shade[plain], shade[grained], t.detail);
    float outline = mix(WALL_OUTLINE_FAR, 1.0, 1.0 - smoothstep(WALL_OUTLINE_CLEAR, WALL_OUTLINE_FAINT, length(view))) * t.detail;
    if (t.inBlock.y < 0.5 || t.inBlock.x < 0.5) {
        body = mix(body, shade[0], outline);
    } else if (t.inBlock.y > 14.5) {
        body = mix(body, shade[4], 0.7 * outline);
    }
    return body;
}

// Strong near the camera only, as the snow wall is, by the distance in every direction: panels
// pale softly away from the player and fade out toward fadeEnd.
float wallReach(vec3 view, float fadeEnd, float pale) {
    float away = length(view);
    return mix(1.0, pale, wallEase(WALL_PALE_START, WALL_PALE_END, away))
         * (1.0 - wallEase(WALL_FADE_START * fadeEnd, fadeEnd, away));
}

// The Nether's wall. Blobs of the three middle shades rise slowly, as heat does. An eighth of the
// blocks' joints are seams: the lower or the left row of a block's outline, which glows while a
// broad wave of heat, rising 0.4 blocks a second, passes it. Embers rise in place of falling snow:
// the snow's own flakes turned upside down, lit in drifting patches, so an ember glows up, climbs
// a block or two and dies. fromTop, fromBottom, fadeEnd, gameTime: as for wallField().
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
        float farE = farW > 0.005 ? wallFlakes(up, gameTime, 16.0, 12.0, 0.40, 0, 0.6, 42) * farW : 0.0;
        float embers = max(nearE, farE);
        if (embers > 0.005) {
            float lit = smoothstep(0.42, 0.66, wallNoise(vec2(middle.x / 20.0, middle.y / 28.0 + gameTime * 120.0), vec2(4096.0, 120.0), 18));
            ember = embers * lit * emberShow * (0.45 + 0.55 * t.detail);
        }
    }
    if (depth <= 0.001) {
        return ember > 0.005 ? vec4(WALL_NETHER_EMBER, min(0.90 * ember * (1.0 + 0.2 * t.close), 0.97) * reach) : vec4(0.0);
    }

    float heat = wallNoise(vec2(middle.x / 40.0, middle.y / 32.0 - gameTime * 240.0), vec2(4096.0, 240.0), 11);
    float glow = smoothstep(0.35, 0.75, heat);

    float blobs = wallBlobs(
        away,
        vec2(middle.x, middle.y - gameTime * 1800.0) / 6.0, vec2(4096.0, 300.0), 12,
        vec2(middle.x + gameTime * 600.0, middle.y - gameTime * 1200.0) / 10.0, vec2(60.0, 120.0), 13);
    vec4 body = wallBlocks(WALL_NETHER_SHADE, t, 0.5 + (blobs - 0.5) * WALL_MOTTLE + (heat - 0.5) * 0.5, view);
    if (t.detail > 0.005) {
        uint joint = wallHash2(wallWrap(floor(t.q.x / 16.0), 4096.0) + 65536, wallWrap(floor(t.q.y / 16.0), 4096.0));
        bool seamed = (t.inBlock.y < 0.5 && (joint & 7u) == 0u) || (t.inBlock.x < 0.5 && (joint & 56u) == 0u);
        float seam = seamed ? t.detail * glow : 0.0;
        body.rgb = mix(body.rgb, WALL_NETHER_GLOW, 0.65 * seam);
        body.a += 0.10 * seam;
    }

    vec3 colour = mix(body.rgb, WALL_NETHER_EMBER, min(1.0, 1.6 * ember));
    float alpha = mix(body.a * wallEase(0.0, 3.0, depth), 0.90, ember);
    return vec4(colour, min(alpha * (1.0 + 0.2 * t.close), 0.97) * reach);
}

// The stars of one layer: the wall is cut into cells of 8 texels, `share` of them hold one star at a
// place of its own, and each star comes up and goes out in 6 to 12 seconds, whole cycles a day of
// GameTime. One in three opens from a single texel into a plus of 5 at its brightest. `drift` moves
// the layer along the wall, in cells a day; the layer repeats after as many cells. Returns how
// bright the texel's star is, 0 to 1.
float wallStars(vec2 q, float gameTime, float drift, float share, int seed) {
    float period = drift > 0.0 ? drift : 4096.0;
    vec2 moved = vec2(q.x + floor(gameTime * drift * 8.0), q.y);
    vec2 cell = floor(moved / 8.0);
    uint s = wallHash2(wallWrap(cell.x, period) + seed * 8192, wallWrap(cell.y, 4096.0));
    if (float(s & 255u) >= share * 256.0) {
        return 0.0;
    }
    float cycles = 100.0 + float((s >> 14u) % 100u);
    float wave = 0.5 + 0.5 * sin(6.2831853 * (gameTime * cycles + float(s >> 21u) / 2048.0));
    float bright = wave * wave * wave;
    ivec2 p = ivec2(moved - cell * 8.0) - ivec2(1 + int((s >> 8u) % 5u), 1 + int((s >> 11u) % 5u));
    bool open = (s >> 24u) % 3u == 0u && bright > 0.7;
    return bright * (open ? wallSprite(2, p) : wallSprite(0, p - 1));
}

// The End's wall. Blobs of the three middle shades drift along the wall, as currents in the void,
// under a slow broad wave. Stars come up and go out where they stand, and a few motes rise at a
// third of the snow's pace. Nothing falls.
vec4 wallEndField(vec4 coord, vec3 view, float fromTop, float fromBottom, float fadeEnd, float gameTime) {
    float reach = wallReach(view, fadeEnd, WALL_PALE);
    if (reach <= 0.005) {
        return vec4(0.0);
    }
    float away = length(view);
    WallTexel t = wallTexel(coord, view);
    vec2 middle = t.q + 0.5;
    float depth = wallDepth(fromTop + t.middle, fromBottom - t.middle, WALL_ROOM);
    float moteShow = wallSnowShows(fromTop + t.middle, fromBottom - t.middle, WALL_SNOW_IN);
    float far = 0.45 + 0.55 * t.detail;

    float moteW = 1.0 - smoothstep(30.0, 55.0, away);
    float mote = moteShow > 0.005 && moteW > 0.005
        ? wallFlakes(vec2(t.at.x, -t.at.y), gameTime, 16.0, 30.0, 0.25, 0, 0.35, 51) * moteShow * far * moteW
        : 0.0;
    float voidFade = wallEase(0.0, WALL_END_SINK, coord.y - (WALL_END_FLOOR - WALL_END_SINK));
    if (depth <= 0.001) {
        return mote > 0.005 ? vec4(WALL_END_MOTE, min(0.90 * 0.8 * mote * (1.0 + 0.2 * t.close), 0.97) * voidFade * reach) : vec4(0.0);
    }

    float bodyMask = wallEase(0.0, 3.0, depth);
    float tide = wallNoise(vec2(middle.x / 128.0 - gameTime * 60.0, middle.y / 96.0), vec2(60.0, 4096.0), 21);

    float blobs = wallBlobs(
        away,
        vec2(middle.x + gameTime * 1200.0, middle.y) / 6.0, vec2(200.0, 4096.0), 22,
        vec2(middle.x - gameTime * 600.0, middle.y + gameTime * 600.0) / 10.0, vec2(60.0, 60.0), 23);
    vec4 body = wallBlocks(WALL_END_SHADE, t, 0.5 + (blobs - 0.5) * WALL_MOTTLE + (tide - 0.5) * 0.5, view);

    float starW = 1.0 - smoothstep(35.0, 65.0, away);
    float stars = starW > 0.005 ? wallStars(t.q, gameTime, 0.0, 0.10, 61) * far * bodyMask * starW : 0.0;
    vec3 colour = mix(mix(body.rgb, WALL_END_MOTE, 0.8 * mote), WALL_END_STAR, min(1.0, 1.4 * stars));
    float alpha = mix(body.a * bodyMask, 0.90, max(0.8 * mote, stars));
    return vec4(colour, min(alpha * (1.0 + 0.2 * t.close), 0.97) * voidFade * reach);
}

const float WALL_SKY_FADE = 48.0;    // blocks below the build limit over which the standing wall fades in
const float WALL_FLOAT_START = 18.0; // blocks above ground where the floating band begins to fade in
const float WALL_FLOAT_FULL = 22.0;  // and where it reaches full strength
const float WALL_FLOAT_WIDE = 12.0;  // blocks to each side of the player where the floating band is full strength
const float WALL_FLOAT_EDGE = 24.0;  // and where it fades out sideways
const float WALL_FLOAT_FAR = 48.0;   // blocks from the camera where the floating band fades out

vec4 wallSample(int look, vec4 coord, vec3 view, float fromTop, float fromBottom, float fadeEnd, float gameTime) {
    if (look == WALL_NETHER) {
        return wallNetherField(coord, view, fromTop, fromBottom, fadeEnd, gameTime);
    }
    if (look == WALL_END) {
        return wallEndField(coord, view, fromTop, fromBottom, fadeEnd, gameTime);
    }
    return wallField(coord, view, fromTop, fromBottom, fadeEnd, gameTime);
}

// The wall's contour: a steady band on the ground under the panel, anchored down to under - WALL_BELOW.
// ground: x = the ground, y = blocks the band's upper end rises over what stands on that ground.
// The server sizes each grounded panel tightly to its band and stretches its upper end to the build
// limit while flying. span encodes the panel's interpolated upper and lower world heights.
vec4 wallBand(int look, vec4 coord, vec3 view, vec2 ground, vec3 span, float gameTime) {
    float camera = coord.y - view.y;
    float feet = camera - WALL_EYE;
    bool knownGround = ground.x > -100000.0;
    float under = knownGround ? ground.x : feet;
    float above = look == WALL_SNOW ? WALL_OVERWORLD_ABOVE : WALL_ABOVE;

    float groundTop = under + above + ground.y;
    float fadeEnd = WALL_FADE_END;

    float upperEnd = span.y / max(span.x, 0.0001);
    float lowerEnd = span.z / max(1.0 - span.x, 0.0001);
    // An expanded local floating panel over a drop must not trigger the skyward flight wall while grounded.
    float baseTop = (look != WALL_NETHER && feet > under + WALL_FLOAT_START)
        ? max(groundTop, feet + above)
        : groundTop;
    float sky = wallEase(baseTop + 8.0, baseTop + 48.0, upperEnd);
    float top = mix(groundTop, max(groundTop, upperEnd), sky);
    float knownBottom = under - WALL_BELOW;
    float groundBottom = knownGround ? knownBottom : mix(knownBottom, min(knownBottom, lowerEnd), sky);

    vec4 field = vec4(0.0);
    float fromTop = top - coord.y;
    float fromBottom = coord.y - groundBottom;
    if (fromTop >= 0.0 && fromBottom >= 0.0 && length(coord.zw) <= fadeEnd) {
        field = wallSample(look, coord, view, fromTop, fromBottom, fadeEnd, gameTime);
        field.a *= mix(1.0, wallEase(0.0, WALL_SKY_FADE, fromTop), sky);
    }

    // Nether panels anchor directly to visible terrain and never float at player foot height over drops.
    vec4 local = vec4(0.0);
    if (look != WALL_NETHER) {
        if (feet < under - 2.0) {
            float caveMask = wallEase(2.0, 5.0, under - feet) * (1.0 - wallEase(8.0, 18.0, abs(view.x)));
            float uFromTop = feet + above - coord.y;
            float uFromBottom = coord.y - (feet - WALL_BELOW);
            if (caveMask > 0.005 && uFromTop >= 0.0 && uFromBottom >= 0.0 && length(coord.zw) <= 25.0) {
                local = wallSample(look, coord, view, uFromTop, uFromBottom, 25.0, gameTime);
                local.a *= caveMask;
            }
        } else if (feet > under + WALL_FLOAT_START) {
            float floatMask = wallEase(WALL_FLOAT_START, WALL_FLOAT_FULL, feet - under)
                            * (1.0 - wallEase(WALL_FLOAT_WIDE, WALL_FLOAT_EDGE, abs(view.x)))
                            * (1.0 - sky);
            float fFromTop = feet + above - coord.y;
            float fFromBottom = coord.y - (feet - WALL_BELOW);
            if (floatMask > 0.005 && fFromTop >= 0.0 && fFromBottom >= 0.0 && length(coord.zw) <= WALL_FLOAT_FAR) {
                local = wallSample(look, coord, view, fFromTop, fFromBottom, WALL_FLOAT_FAR, gameTime);
                local.a *= floatMask;
            }
        }
    }

    float alpha = max(field.a, local.a);
    if (alpha < 0.012) {
        return vec4(-1.0);
    }
    vec3 rgb = (field.rgb * field.a + local.rgb * local.a) / max(field.a + local.a, 0.0001);
    return vec4(rgb, alpha);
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
    vec4 color = texture(Sampler0, texCoord0);

    // nordtal: the exact texel under the fragment, whatever filter and mip level the sampler uses
    vec2 atlasPixel = texCoord0 * vec2(textureSize(Sampler0, 0));
    ivec2 pixel = ivec2(floor(atlasPixel));
    vec4 texel = texelFetch(Sampler0, pixel, 0);
    int look = wallLook(texel);
    bool wall = look != WALL_NONE;

    if (wall) {
        color = wallBand(look, wallCoord, wallView, wallGround, wallSpan, GameTime);
        color.a *= ColorModulator.a;
        if (color.a < 0.012) {
            discard;
        }
    } else {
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
    fragColor = calculateFinalColor(color, wall, look == WALL_NETHER ? WALL_NETHER_FOG : 1.0);
    #endif
}
