// A rig segment is a player head whose display translation carries a far offset, its marker. The marker names a
// cell of a grid of RIG_GRID by RIG_GRID cells, RIG_STEP blocks apart along x and z, and the cell names a row of
// RIG_PART. The segment lies RIG_BASE blocks below its place, and RIG_RISE more when the cell's two numbers have an
// odd sum. Position is relative to the camera in world axes, so a vertex far below it is marked.
// Every offset stays below 1024 blocks: a 32-bit float resolves 0.00006 block there. A larger offset makes the
// vertices of a moving part jump by more than the part moves in one frame.
#include <nordtal:rig_table.glsl>

// A vertex more than RIG_BELOW blocks below the camera is marked. A segment further than RIG_REACH blocks away along
// one axis is hidden: half a step away it would be read as its neighbour cell.

// The segment's kind and how far its box runs past its top and bottom joint, in skin pixels.
void rigDecode(int code, out int kind, out float top, out float bottom) {
    ivec3 part = RIG_PART[clamp(code, 0, RIG_COUNT - 1)];
    kind = part.x;
    top = float(part.y) * 0.25;
    bottom = float(part.z) * 0.25;
}
