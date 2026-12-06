import type { ConfigEnvOverride } from "@/lib/api"
import { fieldId } from "@/lib/setting-groups"
import type { Json } from "@/lib/setting-rules"
import { t } from "@/lib/texts"

/** A place in a world: where it is and, for a spot, which way it faces. */
export type LocationValue = { world: string; x: number; y: number; z: number; yaw?: number; pitch?: number }

export type LocationKey = keyof LocationValue

/** What a location holds: a whole block or a free spot, and whether it carries yaw and pitch. */
export type LocationShape = { block: boolean; yaw: boolean; pitch: boolean }

/** A free spot that faces a way, such as a spawn point. */
export const SPOT_FACING: LocationShape = { block: false, yaw: true, pitch: true }

/** A free spot that faces a compass direction only, such as a board. */
export const SPOT_YAW: LocationShape = { block: false, yaw: true, pitch: false }

/** A whole block, such as a wheel block. */
export const BLOCK: LocationShape = { block: true, yaw: false, pitch: false }

export type LocationForm = Record<LocationKey, string>

export const AXES = ["x", "y", "z"] as const

/** Schema coordinate limits matching `eu.nordtal.season.settings.Position`. */
const FARTHEST = 30_000_000
const LOWEST_Y = -2048
const HIGHEST_Y = 2031
const TURN = 180
const TILT = 90

export function keysOf(shape: LocationShape): LocationKey[] {
  return ["world", ...AXES, ...(shape.yaw ? (["yaw"] as const) : []), ...(shape.pitch ? (["pitch"] as const) : [])]
}

export function labelOf(key: LocationKey): string {
  const labels: Record<LocationKey, string> = {
    world: t("steward.location.world"),
    x: t("steward.location.x"),
    y: t("steward.location.y"),
    z: t("steward.location.z"),
    yaw: t("steward.location.yaw"),
    pitch: t("steward.location.pitch"),
  }
  return labels[key]
}

export function formOf(value: LocationValue): LocationForm {
  return {
    world: value.world,
    x: String(value.x),
    y: String(value.y),
    z: String(value.z),
    yaw: String(value.yaw ?? 0),
    pitch: String(value.pitch ?? 0),
  }
}

/** Why the typed text of `key` is no value for a location of `shape`, or null when it is one. */
export function locationProblem(key: LocationKey, text: string, shape: LocationShape): string | null {
  if (key === "world") return text.trim() === "" ? t("steward.location.world-required") : null
  const trimmed = text.trim()
  const number = Number(trimmed)
  if (trimmed === "" || !Number.isFinite(number)) return t("steward.location.number")
  if (shape.block && key !== "yaw" && key !== "pitch" && !Number.isInteger(number)) return t("steward.location.whole")
  if ((key === "x" || key === "z") && (number < -FARTHEST || number > FARTHEST))
    return t("steward.location.range", { least: -FARTHEST, most: FARTHEST })
  if (key === "y" && (number < LOWEST_Y || number > HIGHEST_Y))
    return t("steward.location.range", { least: LOWEST_Y, most: HIGHEST_Y })
  if (key === "yaw" && (number < -TURN || number > TURN))
    return t("steward.location.range", { least: -TURN, most: TURN })
  if (key === "pitch" && (number < -TILT || number > TILT))
    return t("steward.location.range", { least: -TILT, most: TILT })
  return null
}

export function valueAt(form: LocationForm, key: LocationKey): string | number {
  return key === "world" ? form.world.trim() : Number(form[key].trim())
}

export function sameLocationField(a: string | number | undefined, b: string | number | undefined): boolean {
  return a === b
}

/** Reads a stored record as a location, or undefined when it lacks a world or a coordinate. */
export function locationOf(json: Json | undefined): LocationValue | undefined {
  if (typeof json !== "object" || json === null || Array.isArray(json)) return undefined
  const { world, x, y, z, yaw, pitch } = json
  if (typeof world !== "string" || typeof x !== "number" || typeof y !== "number" || typeof z !== "number")
    return undefined
  return {
    world,
    x,
    y,
    z,
    ...(typeof yaw === "number" ? { yaw } : {}),
    ...(typeof pitch === "number" ? { pitch } : {}),
  }
}

/** The part of a setting group a location row reads and writes. */
type LocationGroup = {
  id: string
  read: (path: string) => Json | undefined
  savedValue: (path: string) => Json | undefined
  writeMany: (updates: Record<string, Json>) => void
  environmentOverridden: (path: string) => boolean
  envOverride: (path: string) => ConfigEnvOverride | undefined
  errorAt: (path: string) => string | undefined
}

/** Binds the location record at `base` of a setting group to a summary row: its value, saved value, pins and errors. */
export function settingLocation(
  group: LocationGroup,
  base: string,
  shape: LocationShape,
  options?: { saved?: LocationValue; hasSavedOverride?: boolean },
) {
  const keys = keysOf(shape)
  const pinned: LocationKey[] = []
  const pinnedVariables: Partial<Record<LocationKey, string>> = {}
  const fieldErrors: Partial<Record<LocationKey, string>> = {}
  for (const key of keys) {
    const path = `${base}.${key}`
    if (group.environmentOverridden(path)) {
      pinned.push(key)
      const variable = group.envOverride(path)?.variable?.trim()
      if (variable) pinnedVariables[key] = variable
    }
    const err = group.errorAt(path)
    if (err !== undefined) fieldErrors[key] = err
  }
  const firstFieldError = keys.map((key) => fieldErrors[key]).find((found) => found !== undefined)
  return {
    id: fieldId(group.id, base),
    fieldIds: [fieldId(group.id, base), ...keys.map((key) => fieldId(group.id, `${base}.${key}`))],
    value: locationOf(group.read(base)),
    saved: options?.hasSavedOverride ? options.saved : locationOf(group.savedValue(base)),
    pinned,
    pinnedVariables,
    fieldErrors,
    error: firstFieldError ?? group.errorAt(base),
    onApply: (changes: Partial<LocationValue>) => {
      const updates: Record<string, Json> = {}
      for (const [key, value] of Object.entries(changes)) {
        if (value !== undefined) updates[`${base}.${key}`] = value
      }
      if (Object.keys(updates).length > 0) group.writeMany(updates)
    },
  }
}
