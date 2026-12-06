import { isJsonObject } from "@/lib/setting-groups"
import type { SettingGroupState } from "@/lib/use-setting-group"

export type KitRow = SettingGroupState<"smp/duels">["values"]["duel-kits"][number]
export type LoadoutRow = KitRow["loadout"][number]

export type KeyState = {
  next: number
  kits: string[]
  loadouts: Record<string, string[]>
}

export function swapItems<T>(list: readonly T[], from: number, to: number): T[] {
  const next = [...list]
  const [moved] = next.splice(from, 1)
  if (moved !== undefined) next.splice(to, 0, moved)
  return next
}

export function isKeyState(value: unknown): value is KeyState {
  if (!isJsonObject(value)) return false
  if (typeof value.next !== "number" || !Number.isFinite(value.next)) return false
  if (!Array.isArray(value.kits) || !value.kits.every((item) => typeof item === "string")) return false
  if (!isJsonObject(value.loadouts)) return false
  return Object.values(value.loadouts).every(
    (items) => Array.isArray(items) && items.every((item) => typeof item === "string"),
  )
}

function keySuffix(key: string): number {
  const match = /^(?:kit|row)-(\d+)$/.exec(key)
  return match ? Number(match[1]) : -1
}

export function initialKeyState(rows: readonly KitRow[]): KeyState {
  const kits = rows.map((_, index) => `kit-${index}`)
  const loadouts: Record<string, string[]> = {}
  let maxLoadout = 0
  rows.forEach((row, kitIdx) => {
    maxLoadout = Math.max(maxLoadout, row.loadout.length)
    loadouts[kits[kitIdx]] = row.loadout.map((_, pieceIdx) => `row-${pieceIdx}`)
  })
  return { next: Math.max(rows.length, maxLoadout, 10), kits, loadouts }
}

/** Reconciles persisted duel-kit keys against `rows` while keeping every kit and row key unique. */
export function reconcileKeyState(stored: KeyState | undefined, rows: readonly KitRow[]): KeyState {
  if (stored === undefined) return initialKeyState(rows)
  let maxLoadout = 0
  for (const row of rows) maxLoadout = Math.max(maxLoadout, row.loadout.length)
  let maxUsed = Math.max(stored.next, rows.length, maxLoadout, 10)
  for (const key of stored.kits) maxUsed = Math.max(maxUsed, keySuffix(key) + 1)
  for (const rowKeys of Object.values(stored.loadouts)) {
    for (const key of rowKeys) maxUsed = Math.max(maxUsed, keySuffix(key) + 1)
  }
  let next = maxUsed
  const kits = stored.kits.slice(0, rows.length)
  while (kits.length < rows.length) {
    next += 1
    kits.push(`kit-${next}`)
  }
  const loadouts: Record<string, string[]> = {}
  rows.forEach((row, kitIdx) => {
    const kitKey = kits[kitIdx]
    const existing = (stored.loadouts[kitKey] ?? []).slice(0, row.loadout.length)
    while (existing.length < row.loadout.length) {
      next += 1
      existing.push(`row-${next}`)
    }
    loadouts[kitKey] = existing
  })
  return { next, kits, loadouts }
}
