import type { CommandRun } from "@/lib/api"
import type { TopicId } from "@/lib/settings-registry"

/** The lowest block on either axis of the overworld's map, as smp checks it. */
export const MAP_MIN = 0

/** The highest block on either axis of the overworld's map, as smp checks it. */
export const MAP_MAX = 10239

/** How far an overworld border region keeps from the edge of the map, so the vanilla border stays out of sight. */
export const EDGE_MARGIN = 160

const SEED_STORAGE_KEY = "steward.area-draft.v1"

/** A shape of the draft in the game, as smp answers a step of it. */
export type AreaShape = { name: string; corners: { x: number; z: number }[]; bottom: number; top: number }

/** Optional live player position reported by SMP while an in-game area draft is open. */
export type LivePlayerPosition = { x: number; y?: number; z: number; world?: string }

/** Geometry validation error on an area shape, mirroring Polygons.java on SMP. */
export type AreaShapeProblem =
  | { kind: "too-few-corners"; count: number }
  | { kind: "self-intersects" }
  | { kind: "outside-map"; x: number; z: number }
  | { kind: "inverted-height"; bottom: number; top: number }

/** Identifies which settings collection owns an in-game area draft. */
export type AreaEditorPurpose =
  | "smp/custom-border/areas"
  | "smp/spawn/protected-areas"
  | "smp/duels/negotiation-areas"
  | "smp/duels/arenas"

/** Draft ownership and seed fingerprint stored per browser tab in sessionStorage. */
export type AreaDraftSeedRecord = {
  draftId: string
  purpose: AreaEditorPurpose
  mode: "edit" | "create"
  world: string
  seedFingerprint?: string
  slots?: number[]
}

/** The open in-game draft, when one is active for the admin's linked player. */
export type LiveDraft = {
  draftId: string | null
  purpose: AreaEditorPurpose | null
  mode: "edit" | "create"
  world: string
  revision: number
  shapes: AreaShape[]
  player?: LivePlayerPosition | null
}

export type ProtocolAnswer = {
  status: string | null
  draftId: string | null
  purpose: AreaEditorPurpose | null
  mode: "edit" | "create"
  world: string | null
  revision: number
  shapes: AreaShape[]
  activeMode: string | null
  playerWorld: string | null
  player: LivePlayerPosition | null
}

function isCorner(value: unknown): value is { x: number; z: number } {
  return (
    typeof value === "object" &&
    value !== null &&
    "x" in value &&
    typeof value.x === "number" &&
    "z" in value &&
    typeof value.z === "number"
  )
}

function isAreaShape(value: unknown): value is AreaShape {
  return (
    typeof value === "object" &&
    value !== null &&
    "name" in value &&
    typeof value.name === "string" &&
    "bottom" in value &&
    typeof value.bottom === "number" &&
    "top" in value &&
    typeof value.top === "number" &&
    "corners" in value &&
    Array.isArray(value.corners) &&
    value.corners.every(isCorner)
  )
}

function isPurpose(value: unknown): value is AreaEditorPurpose {
  return (
    value === "smp/custom-border/areas" ||
    value === "smp/spawn/protected-areas" ||
    value === "smp/duels/negotiation-areas" ||
    value === "smp/duels/arenas"
  )
}

function parseLivePlayer(raw: Record<string, unknown>, fallbackWorld: string | null): LivePlayerPosition | null {
  const nested = raw.player
  if (
    typeof nested === "object" &&
    nested !== null &&
    "x" in nested &&
    typeof nested.x === "number" &&
    Number.isFinite(nested.x) &&
    "z" in nested &&
    typeof nested.z === "number" &&
    Number.isFinite(nested.z)
  ) {
    const y =
      "y" in nested && typeof nested.y === "number" && Number.isFinite(nested.y) ? Math.round(nested.y) : undefined
    const world =
      "world" in nested && typeof nested.world === "string" && nested.world.length > 0
        ? nested.world
        : (fallbackWorld ?? undefined)
    return {
      x: Math.round(nested.x),
      z: Math.round(nested.z),
      ...(y !== undefined ? { y } : {}),
      ...(world !== undefined ? { world } : {}),
    }
  }
  if (
    typeof raw.playerX === "number" &&
    Number.isFinite(raw.playerX) &&
    typeof raw.playerZ === "number" &&
    Number.isFinite(raw.playerZ)
  ) {
    return {
      x: Math.round(raw.playerX),
      z: Math.round(raw.playerZ),
      ...(typeof raw.playerY === "number" && Number.isFinite(raw.playerY) ? { y: Math.round(raw.playerY) } : {}),
      ...(fallbackWorld ? { world: fallbackWorld } : {}),
    }
  }
  return null
}

/** Parses structured area draft protocol fields from a completed SMP command run. */
export function parseAreaDraftAnswer(run: CommandRun): ProtocolAnswer | undefined {
  const raw = run.answer
  if (!raw || typeof raw !== "object") return undefined
  const status = typeof raw.status === "string" ? raw.status : null
  const draftId = typeof raw.draftId === "string" && raw.draftId.length > 0 ? raw.draftId : null
  const purpose = isPurpose(raw.purpose) ? raw.purpose : null
  const mode = raw.mode === "create" ? "create" : "edit"
  const world = typeof raw.world === "string" && raw.world.length > 0 ? raw.world : null
  const revision = typeof raw.revision === "number" && Number.isFinite(raw.revision) ? raw.revision : 1
  const shapes = Array.isArray(raw.shapes) && raw.shapes.every(isAreaShape) ? raw.shapes : []
  const activeMode = typeof raw.activeMode === "string" ? raw.activeMode : null
  const playerWorld = typeof raw.playerWorld === "string" ? raw.playerWorld : null
  const player = parseLivePlayer(raw, playerWorld ?? world)
  if (status === null && world === null) return undefined
  return { status, draftId, purpose, mode, world, revision, shapes, activeMode, playerWorld, player }
}

/** Returns the shapes a done draft step carries, or undefined when the answer has another shape. */
export function shapesOf(run: CommandRun): { world: string; shapes: AreaShape[] } | undefined {
  const { world, shapes } = run.answer ?? {}
  if (typeof world !== "string" || !Array.isArray(shapes) || !shapes.every(isAreaShape)) return undefined
  return { world, shapes }
}

/** The fewest blocks between a corner of `shape` and the edge of the overworld's map. */
export function edgeDistance(shape: AreaShape): number {
  return Math.min(...shape.corners.map(({ x, z }) => Math.min(x, MAP_MAX - x, z, MAP_MAX - z)))
}

function cross(origin: { x: number; z: number }, a: { x: number; z: number }, b: { x: number; z: number }): number {
  return (a.x - origin.x) * (b.z - origin.z) - (a.z - origin.z) * (b.x - origin.x)
}

function dot(origin: { x: number; z: number }, a: { x: number; z: number }, b: { x: number; z: number }): number {
  return (a.x - origin.x) * (b.x - origin.x) + (a.z - origin.z) * (b.z - origin.z)
}

function within(a: { x: number; z: number }, b: { x: number; z: number }, p: { x: number; z: number }): boolean {
  return (
    Math.min(a.x, b.x) <= p.x && p.x <= Math.max(a.x, b.x) && Math.min(a.z, b.z) <= p.z && p.z <= Math.max(a.z, b.z)
  )
}

function segmentsTouch(
  a: { x: number; z: number },
  b: { x: number; z: number },
  c: { x: number; z: number },
  d: { x: number; z: number },
): boolean {
  const d1 = Math.sign(cross(c, d, a))
  const d2 = Math.sign(cross(c, d, b))
  const d3 = Math.sign(cross(a, b, c))
  const d4 = Math.sign(cross(a, b, d))
  if (d1 * d2 < 0 && d3 * d4 < 0) return true
  return (
    (d1 === 0 && within(c, d, a)) ||
    (d2 === 0 && within(c, d, b)) ||
    (d3 === 0 && within(a, b, c)) ||
    (d4 === 0 && within(a, b, d))
  )
}

/**
 * Returns whether any two edges of the closed polygon cross or touch, mirroring Polygons.selfIntersects on SMP.
 * Consecutive duplicate corners and adjacent edges folding back onto each other count as self-intersecting.
 */
export function polygonSelfIntersects(corners: readonly { x: number; z: number }[]): boolean {
  const n = corners.length
  if (n < 3) return false
  for (let i = 0; i < n; i++) {
    const a = corners[i]
    const b = corners[(i + 1) % n]
    if (a.x === b.x && a.z === b.z) return true
    for (let j = i + 1; j < n; j++) {
      const c = corners[j]
      const d = corners[(j + 1) % n]
      const next = j === i + 1
      const previous = i === 0 && j === n - 1
      if (next || previous) {
        const shared = next ? b : a
        const own = next ? a : b
        const other = next ? d : c
        if (cross(shared, own, other) === 0 && dot(shared, own, other) > 0) return true
      } else if (segmentsTouch(a, b, c, d)) {
        return true
      }
    }
  }
  return false
}

/** Returns all blocking geometry validation issues on `shape`, matching Polygons.problem on SMP. */
export function validateAreaShape(
  shape: Pick<AreaShape, "corners" | "bottom" | "top">,
  options: { heights: boolean; overworld: boolean },
): AreaShapeProblem[] {
  const problems: AreaShapeProblem[] = []
  if (shape.corners.length < 3) {
    problems.push({ kind: "too-few-corners", count: shape.corners.length })
  }
  if (options.overworld) {
    const out = shape.corners.find((c) => c.x < MAP_MIN || c.x > MAP_MAX || c.z < MAP_MIN || c.z > MAP_MAX)
    if (out) problems.push({ kind: "outside-map", x: out.x, z: out.z })
  }
  if (shape.corners.length >= 3 && polygonSelfIntersects(shape.corners)) {
    problems.push({ kind: "self-intersects" })
  }
  if (options.heights && shape.bottom > shape.top) {
    problems.push({ kind: "inverted-height", bottom: shape.bottom, top: shape.top })
  }
  return problems
}

/** Deterministic canonical fingerprint of a collection's world-scoped shapes for seed-change detection. */
export function areaSeedFingerprint(shapes: readonly AreaShape[]): string {
  const canonical = JSON.stringify(
    shapes.map((shape) => ({
      name: shape.name,
      bottom: shape.bottom,
      top: shape.top,
      corners: shape.corners.map((corner) => ({ x: corner.x, z: corner.z })),
    })),
  )
  let h1 = 0x811c9dc5
  let h2 = 0x01000193
  for (let i = 0; i < canonical.length; i++) {
    const c = canonical.charCodeAt(i)
    h1 ^= c
    h1 = Math.imul(h1, 0x01000193)
    h2 ^= c + i
    h2 = Math.imul(h2, 0x85ebca6b)
  }
  return `${(h1 >>> 0).toString(16).padStart(8, "0")}${(h2 >>> 0).toString(16).padStart(8, "0")}:${canonical.length}`
}

/**
 * Merges shapes returned from an in-game draft back into a list without reordering other worlds.
 * In edit mode, replaces seeded slots in place and inserts new shapes after the last seeded slot.
 * In create mode, inserts returned shapes after the last existing area in `world`.
 */
export function mergeInGameShapes<T>(
  existing: readonly T[],
  slots: readonly number[] | undefined,
  world: string,
  mode: "edit" | "create",
  incoming: readonly AreaShape[],
  worldOf: (item: T) => string,
  fromShape: (shape: AreaShape, prior: T | undefined) => T,
): { next: T[]; firstAffectedIndex: number } {
  if (mode === "create") {
    let lastInWorld = -1
    for (let i = 0; i < existing.length; i++) {
      if (worldOf(existing[i]) === world) lastInWorld = i
    }
    const insertAt = lastInWorld >= 0 ? lastInWorld + 1 : existing.length
    const added = incoming.map((shape) => fromShape(shape, undefined))
    const next = [...existing.slice(0, insertAt), ...added, ...existing.slice(insertAt)]
    return { next, firstAffectedIndex: insertAt }
  }

  const slotList = slots ?? []
  const next = [...existing]
  let firstChanged = -1
  for (let i = 0; i < slotList.length && i < incoming.length; i++) {
    const slot = slotList[i]
    const prior = existing[slot]
    const updated = fromShape(incoming[i], prior)
    if (firstChanged < 0 && JSON.stringify(updated) !== JSON.stringify(prior)) {
      firstChanged = slot
    }
    next[slot] = updated
  }
  const extras = incoming.slice(slotList.length).map((shape) => fromShape(shape, undefined))
  const insertAt = slotList.length > 0 ? slotList[slotList.length - 1] + 1 : existing.length
  if (extras.length > 0) {
    next.splice(insertAt, 0, ...extras)
    if (firstChanged < 0) firstChanged = insertAt
  }
  return { next, firstAffectedIndex: firstChanged >= 0 ? firstChanged : (slotList[0] ?? 0) }
}

export function newProtocolId(): string {
  if (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function") return crypto.randomUUID()
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`
}

export function readSeedRecord(): AreaDraftSeedRecord | null {
  try {
    const raw = window.sessionStorage.getItem(SEED_STORAGE_KEY)
    if (!raw) return null
    const parsed: unknown = JSON.parse(raw)
    if (typeof parsed !== "object" || parsed === null) return null
    const draftId = "draftId" in parsed && typeof parsed.draftId === "string" ? parsed.draftId : null
    const purpose = "purpose" in parsed && isPurpose(parsed.purpose) ? parsed.purpose : null
    const mode = "mode" in parsed && (parsed.mode === "edit" || parsed.mode === "create") ? parsed.mode : null
    const world = "world" in parsed && typeof parsed.world === "string" ? parsed.world : null
    if (!draftId || !purpose || !mode || !world) return null
    const seedFingerprint =
      "seedFingerprint" in parsed && typeof parsed.seedFingerprint === "string" ? parsed.seedFingerprint : undefined
    const slots =
      "slots" in parsed && Array.isArray(parsed.slots)
        ? parsed.slots.filter((n): n is number => typeof n === "number")
        : undefined
    return { draftId, purpose, mode, world, seedFingerprint, slots }
  } catch {
    // Ignore unreadable storage entries.
  }
  return null
}

export function writeSeedRecord(record: AreaDraftSeedRecord | null): void {
  try {
    if (record === null) window.sessionStorage.removeItem(SEED_STORAGE_KEY)
    else window.sessionStorage.setItem(SEED_STORAGE_KEY, JSON.stringify(record))
  } catch {
    // Ignore storage quota or private-mode errors.
  }
}

const PURPOSE_TOPIC: Record<AreaEditorPurpose, TopicId> = {
  "smp/custom-border/areas": "border",
  "smp/spawn/protected-areas": "spawn",
  "smp/duels/negotiation-areas": "duels",
  "smp/duels/arenas": "duels",
}

const PURPOSE_MESSAGE_KEY: Record<
  AreaEditorPurpose,
  "border" | "spawn-protected" | "duels-negotiation" | "duels-arena"
> = {
  "smp/custom-border/areas": "border",
  "smp/spawn/protected-areas": "spawn-protected",
  "smp/duels/negotiation-areas": "duels-negotiation",
  "smp/duels/arenas": "duels-arena",
}

export function topicForPurpose(purpose: AreaEditorPurpose): TopicId {
  return PURPOSE_TOPIC[purpose]
}

export function purposeMessageKey(
  purpose: AreaEditorPurpose,
): "border" | "spawn-protected" | "duels-negotiation" | "duels-arena" {
  return PURPOSE_MESSAGE_KEY[purpose]
}

export function captureModeKey(mode: string | null): string {
  switch (mode) {
    case "AREA_EDITOR":
      return "area-editor"
    case "SPAWN_EXCEPTIONS":
      return "spawn-exceptions"
    case "ITEM_TAKE_IN":
      return "item-take-in"
    case "POSITION_TAKE":
      return "position-take"
    default:
      return "other"
  }
}
