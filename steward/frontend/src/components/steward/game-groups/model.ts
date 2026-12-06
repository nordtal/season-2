import type { AreaShape } from "@/components/steward/game-groups/border-editor"
import type { ConfigEntry } from "@/lib/api"

export type SectionValues = Record<string, string>

export function text(section: SectionValues, key: string): string {
  const value = section[key]
  return typeof value === "string" ? value : ""
}

/** A chance below one percent keeps two significant digits, so a rare prize does not read as nothing. */
export function chance(weight: number, total: number): string {
  if (total <= 0 || weight <= 0) return "0%"
  const percent = (weight / total) * 100
  return `${percent >= 1 ? percent.toFixed(1) : percent.toPrecision(2)}%`
}

const BOX = {
  min: ["min-x", "min-y", "min-z"],
  max: ["max-x", "max-y", "max-z"],
} as const

const BOX_KEYS = ["world", ...BOX.min, ...BOX.max]

/** An area's dialog: corner 1 and corner 2 as X and Z, then the height as Y from and Y to. */
export const AREA = {
  corners: [
    ["min-x", "min-z"],
    ["max-x", "max-z"],
  ],
  height: ["min-y", "max-y"],
  keys: ["min-x", "min-z", "max-x", "max-z", "min-y", "max-y"],
} as const

/** An area between two corner blocks, a single block, where a player stands and faces, or a column of a world. */
export type PlaceShape = "area" | "block" | "spot" | "centre"

/** The shape a setting's schema names, as the field draws it. */
const SHAPES: Record<NonNullable<ConfigEntry["position"]>, PlaceShape> = {
  AREA: "area",
  BLOCK: "block",
  SPOT: "spot",
  CENTRE: "centre",
}

/**
 * The shape of a place in a world: the one the schema names, or one read from the fields of a game whose schema
 * names none, such as a loot point. Undefined when the setting is not a place.
 */
export function shapeOf(position: ConfigEntry["position"], keys: readonly string[]): PlaceShape | undefined {
  return position ? SHAPES[position] : placeShape(keys)
}

const BLOCK_KEYS = ["world", "x", "y", "z"] as const

/** The field that names a place, such as a loot point's "north"; a place that has it is titled by it. */
export const LABEL = "label"

/** The shape of a setting whose fields are `keys`, or none when it is not a place in a world. */
function placeShape(keys: readonly string[]): PlaceShape | undefined {
  const holdsAll = (wanted: readonly string[]) => wanted.every((key) => keys.includes(key))
  const holdsOnly = (allowed: readonly string[]) => keys.every((key) => allowed.includes(key))
  if (holdsAll(BOX_KEYS) && holdsOnly(BOX_KEYS)) return "area"
  // A facing or a label may come with a block; anything else, such as a board's kind, makes it more than a place.
  if (holdsAll(BLOCK_KEYS) && holdsOnly([...BLOCK_KEYS, "yaw", "pitch", LABEL])) return "block"
  // A labelled point in the one world of its game, such as a loot point. A bare X, Y and Z is a vector, not a place.
  if (holdsAll(["x", "y", "z", LABEL]) && holdsOnly(["x", "y", "z", LABEL])) return "block"
  return undefined
}

/** One 3D polygon area record as stored in Spawn protected-areas and Duels negotiation-area/arena. */
export type Area3dEntry = {
  name: string
  world: string
  "min-y": number
  "max-y": number
  corners: { x: number; z: number }[]
}

/** Reads the 3D polygon entries of `world` into the shapes the in-game area editor starts with. */
export function shapesFrom3d(entries: readonly Area3dEntry[], world: string): AreaShape[] {
  return entries
    .filter((entry) => entry.world === world)
    .map((entry) => ({
      name: entry.name,
      corners: entry.corners,
      bottom: entry["min-y"],
      top: entry["max-y"],
    }))
}

/** Replaces the 3D polygon entries of `world` with `shapes`, keeping entries of other worlds unchanged. */
export function withShapes3d(
  entries: readonly Area3dEntry[],
  world: string,
  shapes: readonly AreaShape[],
): Area3dEntry[] {
  const kept = entries.filter((entry) => entry.world !== world)
  const replaced: Area3dEntry[] = shapes.map((shape) => ({
    name: shape.name,
    world,
    "min-y": shape.bottom,
    "max-y": shape.top,
    corners: shape.corners,
  }))
  return [...kept, ...replaced]
}

const CANONICAL_WORLD_KEYS = ["world-nordtal", "world-nether", "world-end"] as const

/** Collects the selectable worlds in canonical order (overworld, nether, end) plus any extra configured or area worlds. */
export function availableWorlds3d(
  entries: readonly Area3dEntry[],
  configuredWorlds: Record<string, unknown>,
  fallbackWorld?: string,
): string[] {
  const seen = new Set<string>()
  const add = (value: unknown) => {
    if (typeof value === "string" && value !== "") seen.add(value)
  }
  for (const key of CANONICAL_WORLD_KEYS) add(configuredWorlds[key])
  for (const [key, value] of Object.entries(configuredWorlds)) {
    if (key.startsWith("world-")) add(value)
  }
  const extras = configuredWorlds["extra-worlds"]
  if (Array.isArray(extras)) for (const extra of extras) add(extra)
  add(fallbackWorld)
  for (const entry of entries) add(entry.world)
  if (seen.size === 0) seen.add("nordtal")
  return [...seen]
}
