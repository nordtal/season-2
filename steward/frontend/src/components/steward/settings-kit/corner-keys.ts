import type { PlanPoint } from "@/components/steward/settings-kit/plan-view"

/** Saved corner snapshot with its client-only identity key and original 0-based index. */
export type SavedCorner = {
  key: string
  x: number
  z: number
  index: number
}

/** Client-only corner identity and baseline persisted in `sessionStorage` alongside the setting draft. */
export type CornerBaselineState = {
  revision: string | null
  saved: SavedCorner[]
  keys: string[]
  imported: boolean
  nextSeq: number
}

/** Derived per-row dirty/moved/new metadata for rendering the corner table and map corner rings. */
export type CornerRowMeta = {
  key: string
  isNew: boolean
  isMoved: boolean
  savedIndex: number | null
  xDirty: boolean
  zDirty: boolean
  savedX: number | null
  savedZ: number | null
}

const STORAGE_PREFIX = "steward.corners.v1:"

function storageKey(scope: string): string {
  return `${STORAGE_PREFIX}${scope}`
}

function makeFreshState(
  savedRows: readonly PlanPoint[],
  currentRows: readonly PlanPoint[],
  revision: string | null,
): CornerBaselineState {
  const saved: SavedCorner[] = savedRows.map((pt, index) => ({
    key: `s-${index}`,
    x: pt.x,
    z: pt.z,
    index,
  }))
  const keys = currentRows.map((_, index) => (index < saved.length ? saved[index].key : `n-${index}`))
  return {
    revision,
    saved,
    keys,
    imported: false,
    nextSeq: Math.max(saved.length, currentRows.length) + 1,
  }
}

function isSavedCorner(value: unknown): value is SavedCorner {
  return (
    typeof value === "object" &&
    value !== null &&
    "key" in value &&
    typeof value.key === "string" &&
    "x" in value &&
    typeof value.x === "number" &&
    "z" in value &&
    typeof value.z === "number" &&
    "index" in value &&
    typeof value.index === "number"
  )
}

function isPlanPoint(value: unknown): value is PlanPoint {
  return (
    typeof value === "object" &&
    value !== null &&
    "x" in value &&
    typeof value.x === "number" &&
    "z" in value &&
    typeof value.z === "number"
  )
}

/** Extracts saved corners from a saved area list entry at `index` without unsafe casts. */
export function savedCornersAt(rawList: unknown, index: number): PlanPoint[] | undefined {
  if (!Array.isArray(rawList)) return undefined
  const entry: unknown = rawList[index]
  if (typeof entry !== "object" || entry === null || !("corners" in entry) || !Array.isArray(entry.corners)) {
    return undefined
  }
  return entry.corners.every(isPlanPoint) ? entry.corners : undefined
}

/** Extracts saved corners from `smp/custom-border`'s saved `worlds` list for `worldName` and polygon `index`. */
export function savedBorderCornersAt(rawWorlds: unknown, worldName: string, index: number): PlanPoint[] | undefined {
  if (!Array.isArray(rawWorlds)) return undefined
  for (const item of rawWorlds) {
    if (
      typeof item === "object" &&
      item !== null &&
      "world" in item &&
      item.world === worldName &&
      "polygons" in item
    ) {
      return savedCornersAt(item.polygons, index)
    }
  }
  return undefined
}

/** Reads persisted corner identity state from `sessionStorage`, or builds a fresh baseline when absent. */
export function loadCornerBaseline(
  scope: string,
  savedRows: readonly PlanPoint[],
  currentRows: readonly PlanPoint[],
  revision: string | null,
): CornerBaselineState {
  try {
    const raw = window.sessionStorage.getItem(storageKey(scope))
    if (raw) {
      const parsed: unknown = JSON.parse(raw)
      if (
        typeof parsed === "object" &&
        parsed !== null &&
        "saved" in parsed &&
        Array.isArray(parsed.saved) &&
        parsed.saved.every(isSavedCorner) &&
        "keys" in parsed &&
        Array.isArray(parsed.keys) &&
        parsed.keys.every((k): k is string => typeof k === "string") &&
        "nextSeq" in parsed &&
        typeof parsed.nextSeq === "number" &&
        "imported" in parsed &&
        typeof parsed.imported === "boolean"
      ) {
        return reconcileCornerBaseline(
          {
            revision: "revision" in parsed && typeof parsed.revision === "string" ? parsed.revision : null,
            saved: parsed.saved,
            keys: parsed.keys,
            imported: parsed.imported,
            nextSeq: parsed.nextSeq,
          },
          savedRows,
          currentRows,
          revision,
        )
      }
    }
  } catch {
    // Storage unavailable or malformed: start clean from current saved rows.
  }
  return makeFreshState(savedRows, currentRows, revision)
}

/** Persists corner identity state into `sessionStorage`. */
export function saveCornerBaseline(scope: string, state: CornerBaselineState) {
  try {
    window.sessionStorage.setItem(storageKey(scope), JSON.stringify(state))
  } catch {
    // Ignore quota or storage restriction errors.
  }
}

/** Clears persisted corner identity state for `scope`. */
export function clearCornerBaseline(scope: string) {
  try {
    window.sessionStorage.removeItem(storageKey(scope))
  } catch {
    // Ignore storage errors.
  }
}

function samePoints(a: readonly PlanPoint[], b: readonly PlanPoint[]): boolean {
  return a.length === b.length && a.every((pt, idx) => pt.x === b[idx]?.x && pt.z === b[idx]?.z)
}

/**
 * Reconciles corner keys when the backing document saves (revision advances) or when rows change externally.
 * Advancing baseline on save preserves edits typed while the save was in flight.
 */
export function reconcileCornerBaseline(
  prev: CornerBaselineState,
  savedRows: readonly PlanPoint[],
  currentRows: readonly PlanPoint[],
  revision: string | null,
): CornerBaselineState {
  // If revision advanced, saved baseline advances to the newly saved rows.
  if (revision !== null && prev.revision !== null && revision !== prev.revision) {
    if (samePoints(savedRows, currentRows)) {
      return makeFreshState(savedRows, currentRows, revision)
    }
    // Preserve edits typed while save was pending by re-keying savedRows while matching unchanged indices.
    const nextSaved: SavedCorner[] = savedRows.map((pt, index) => ({
      key: prev.keys[index] ?? `s-${prev.nextSeq + index}`,
      x: pt.x,
      z: pt.z,
      index,
    }))
    let seq = prev.nextSeq + savedRows.length + 1
    const nextKeys = currentRows.map((_, index) => prev.keys[index] ?? `n-${seq++}`)
    return {
      revision,
      saved: nextSaved,
      keys: nextKeys,
      imported: false,
      nextSeq: seq,
    }
  }

  // If savedRows itself changed (e.g. initial load settled from undefined), refresh saved baseline.
  const prevSavedPoints = prev.saved.map((c) => ({ x: c.x, z: c.z }))
  if (!samePoints(prevSavedPoints, savedRows)) {
    return makeFreshState(savedRows, currentRows, revision)
  }

  // If currentRows matches savedRows exactly and order/keys match, clear imported flag.
  if (prev.imported && samePoints(savedRows, currentRows)) {
    return makeFreshState(savedRows, currentRows, revision)
  }

  // Keep keys length aligned with currentRows if mutated outside corner actions (e.g. external discard).
  if (prev.keys.length !== currentRows.length) {
    if (samePoints(savedRows, currentRows)) {
      return makeFreshState(savedRows, currentRows, revision)
    }
    let seq = prev.nextSeq
    const nextKeys = currentRows.map((_, index) => prev.keys[index] ?? `n-${seq++}`)
    return { ...prev, revision: revision ?? prev.revision, keys: nextKeys, nextSeq: seq }
  }

  return prev.revision === revision ? prev : { ...prev, revision }
}

/** Moves key from `from` to `to` alongside a corner reorder. */
export function moveCornerKey(state: CornerBaselineState, from: number, to: number): CornerBaselineState {
  const keys = [...state.keys]
  const [moved] = keys.splice(from, 1)
  if (moved !== undefined) keys.splice(to, 0, moved)
  return { ...state, keys }
}

/** Allocates a fresh key inserted at `insertIndex` (for Add, Insert on map, or Duplicate). */
export function insertCornerKey(state: CornerBaselineState, insertIndex: number): CornerBaselineState {
  const key = `n-${state.nextSeq}`
  return {
    ...state,
    keys: state.keys.toSpliced(insertIndex, 0, key),
    nextSeq: state.nextSeq + 1,
  }
}

/** Removes the key at `removeIndex`. */
export function removeCornerKey(state: CornerBaselineState, removeIndex: number): CornerBaselineState {
  return {
    ...state,
    keys: state.keys.toSpliced(removeIndex, 1),
  }
}

/** Marks the area as replaced by an in-game import: fresh keys and whole-area `Revert area`. */
export function importCornerKeys(state: CornerBaselineState, nextLength: number): CornerBaselineState {
  let seq = state.nextSeq
  const keys = Array.from({ length: nextLength }, () => `imp-${seq++}`)
  return {
    ...state,
    keys,
    imported: true,
    nextSeq: seq,
  }
}

/**
 * Computes the insertion index for restoring `savedCorner` immediately after its nearest surviving saved predecessor,
 * or at index 0 when no earlier saved corner remains.
 */
export function restoreCornerInsertIndex(state: CornerBaselineState, savedCorner: SavedCorner): number {
  const keyToCurrentIndex = new Map(state.keys.map((key, idx) => [key, idx]))
  for (let i = savedCorner.index - 1; i >= 0; i--) {
    const predecessor = state.saved[i]
    if (predecessor === undefined) continue
    const existing = keyToCurrentIndex.get(predecessor.key)
    if (existing !== undefined) return existing + 1
  }
  return 0
}

/** Reinserts `savedCorner` into both `state.keys` and `rows` using its original saved key. */
export function restoreCorner(
  state: CornerBaselineState,
  rows: readonly PlanPoint[],
  savedCorner: SavedCorner,
): { nextState: CornerBaselineState; nextRows: PlanPoint[]; insertedAt: number } {
  const insertedAt = restoreCornerInsertIndex(state, savedCorner)
  const nextKeys = state.keys.toSpliced(insertedAt, 0, savedCorner.key)
  const nextRows = rows.toSpliced(insertedAt, 0, { x: savedCorner.x, z: savedCorner.z })
  return {
    nextState: { ...state, keys: nextKeys },
    nextRows,
    insertedAt,
  }
}

/** Derives per-row dirty/new/moved indicators and removed saved corners for the corner table and map. */
export function deriveCornerMeta(
  state: CornerBaselineState,
  rows: readonly PlanPoint[],
): {
  rowsMeta: CornerRowMeta[]
  removedCorners: SavedCorner[]
  dirtyIndices: Set<number>
  hasChanges: boolean
} {
  const savedByKey = new Map(state.saved.map((entry) => [entry.key, entry]))
  const activeKeySet = new Set(state.keys)
  const dirtyIndices = new Set<number>()

  const rowsMeta: CornerRowMeta[] = rows.map((row, index) => {
    const key = state.keys[index] ?? `row-${index}`
    const saved = savedByKey.get(key)
    if (saved === undefined) {
      dirtyIndices.add(index)
      return {
        key,
        isNew: true,
        isMoved: false,
        savedIndex: null,
        xDirty: false,
        zDirty: false,
        savedX: null,
        savedZ: null,
      }
    }
    const xDirty = row.x !== saved.x
    const zDirty = row.z !== saved.z
    const isMoved = saved.index !== index
    if (xDirty || zDirty || isMoved) dirtyIndices.add(index)
    return {
      key,
      isNew: false,
      isMoved,
      savedIndex: saved.index,
      xDirty,
      zDirty,
      savedX: saved.x,
      savedZ: saved.z,
    }
  })

  const removedCorners = state.imported ? [] : state.saved.filter((entry) => !activeKeySet.has(entry.key))
  const hasChanges = dirtyIndices.size > 0 || removedCorners.length > 0 || state.imported

  return { rowsMeta, removedCorners, dirtyIndices, hasChanges }
}
