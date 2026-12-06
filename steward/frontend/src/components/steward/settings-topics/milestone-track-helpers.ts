import { objectiveHeadingId, type MilestoneRow } from "@/components/steward/settings-topics/milestone-objectives"
import type { SmpMilestone } from "@/lib/api"
import { fieldId, isJsonObject } from "@/lib/setting-groups"
import type { Json } from "@/lib/setting-rules"
import { t } from "@/lib/texts"

export type RovingItem = {
  id: string
  milestoneId: string
  objectiveIndex: number | null
}

/** Resolves a control ID (numeric row index or server-generated key) back to the milestone's stable client ID. */
export function milestoneTargetFromControlId(
  groupId: "smp/milestones",
  controlId: string,
  milestoneClientIds: readonly string[],
  rows: readonly MilestoneRow[],
  keyToClientId: Readonly<Record<string, string>>,
): string | null {
  const prefix = `${fieldId(groupId, "milestones")}.`
  const stripped = controlId.startsWith(prefix) ? controlId.slice(prefix.length) : ""
  const token = stripped.split(".")[0] ?? ""
  if (/^\d+$/.test(token)) {
    const idx = Number(token)
    if (idx >= 0 && idx < rows.length) {
      return milestoneClientIds[idx] ?? (rows[idx].key !== "" ? `m:${rows[idx].key}` : `m-${idx}`)
    }
  }
  if (token !== "") {
    const mapped = keyToClientId[token]
    if (mapped && milestoneClientIds.includes(mapped)) return mapped
    const byKeyIdx = rows.findIndex((row) => row.key === token)
    if (byKeyIdx >= 0) return milestoneClientIds[byKeyIdx] ?? `m:${token}`
  }
  return null
}

/** Attaches stable client IDs and saved keys to outgoing milestone changes so the server allocates keys cleanly. */
export function enrichMilestonesChanges(
  changes: Record<string, Json>,
  milestoneClientIds: readonly string[],
  objectiveClientIds: Readonly<Record<string, readonly string[]>>,
): Record<string, Json> {
  const raw = changes.milestones
  if (!Array.isArray(raw)) return changes
  changes.milestones = raw.map((item, mIdx) => {
    if (!isJsonObject(item)) return item
    const mClientId = milestoneClientIds[mIdx] ?? `m-row-${mIdx}`
    const copy: Record<string, Json> = { ...item, __clientId: mClientId }
    if (typeof item.key === "string" && item.key.trim() !== "") copy["__savedKey"] = item.key
    if (Array.isArray(item.objectives)) {
      const objIds = objectiveClientIds[mClientId] ?? []
      copy.objectives = item.objectives.map((obj, oIdx) => {
        if (!isJsonObject(obj)) return obj
        const oClientId = objIds[oIdx] ?? `${mClientId}:o-${oIdx}`
        const oCopy: Record<string, Json> = { ...obj, __clientId: oClientId }
        if (typeof obj.key === "string" && obj.key.trim() !== "") oCopy["__savedKey"] = obj.key
        return oCopy
      })
    }
    return copy
  })
  return changes
}

/** Pure client-side validation for brand-new EN names, unlocked ordering, empty milestones and participation gates. */
export function validateMilestonesTrack(
  list: readonly MilestoneRow[],
  liveByKey: ReadonlyMap<string, SmpMilestone>,
): { path: string; message: string }[] {
  const out: { path: string; message: string }[] = []
  let seenNonUnlocked = false
  for (let mIdx = 0; mIdx < list.length; mIdx++) {
    const row = list[mIdx]
    if (row.key === "" && (row.name ?? "").trim() === "") {
      out.push({
        path: `milestones.${mIdx}.name`,
        message: t("steward.settings.breach", {
          setting: t("steward.game.milestones-name-en"),
          rule: "required",
          value: "",
        }),
      })
    }
    const unlocked = liveByKey.get(row.key)?.state === "UNLOCKED"
    if (unlocked && seenNonUnlocked) {
      out.push({ path: `milestones.${mIdx}.name`, message: t("steward.game.milestones-unlocked-order") })
    } else if (!unlocked) {
      seenNonUnlocked = true
    }
    if (mIdx > 0 && row.objectives.length === 0 && list[mIdx - 1].objectives.length === 0) {
      out.push({ path: `milestones.${mIdx}.objectives`, message: t("steward.game.milestones-consecutive-empty") })
    }
    const advIndices: number[] = []
    for (let oIdx = 0; oIdx < row.objectives.length; oIdx++) {
      const obj = row.objectives[oIdx]
      if (obj.key === "" && (obj.name ?? "").trim() === "") {
        out.push({
          path: `milestones.${mIdx}.objectives.${oIdx}.name`,
          message: t("steward.settings.breach", {
            setting: t("steward.game.milestones-name-en"),
            rule: "required",
            value: "",
          }),
        })
      }
      if (obj.type === "ADVANCEMENT") advIndices.push(oIdx)
    }
    if (row.objectives.length > 0 && advIndices.length === 0) {
      out.push({
        path: `milestones.${mIdx}.objectives`,
        message: t("steward.game.milestones-participation-gate-missing"),
      })
    } else if (advIndices.length > 1) {
      for (let i = 1; i < advIndices.length; i++) {
        out.push({
          path: `milestones.${mIdx}.objectives.${advIndices[i]}.type`,
          message: t("steward.game.milestones-participation-gate-multiple"),
        })
      }
    }
  }
  return out
}

/** Builds the flat roving focus order across editable and unmatched milestones and their sibling objective buttons. */
export function buildRovingItems(
  rows: readonly MilestoneRow[],
  milestoneClientIds: readonly string[],
  objectiveClientIds: Readonly<Record<string, readonly string[]>>,
  unmatchedLive: readonly SmpMilestone[],
): RovingItem[] {
  const items: RovingItem[] = []
  rows.forEach((row, mIdx) => {
    const mId = milestoneClientIds[mIdx] ?? `m-${mIdx}`
    const msRoving = `ms:${mId}`
    items.push({ id: msRoving, milestoneId: msRoving, objectiveIndex: null })
    const objIds = objectiveClientIds[mId] ?? []
    row.objectives.forEach((_, oIdx) => {
      const oId = objIds[oIdx] ?? `o-${oIdx}`
      items.push({ id: `obj:${mId}:${oId}`, milestoneId: msRoving, objectiveIndex: oIdx })
    })
  })
  unmatchedLive.forEach((m) => {
    const umId = `um:${m.key}`
    items.push({ id: umId, milestoneId: umId, objectiveIndex: null })
    m.objectives.forEach((o, oIdx) => {
      items.push({ id: `umobj:${m.key}:${o.key}`, milestoneId: umId, objectiveIndex: oIdx })
    })
  })
  return items
}

/** Computes the next roving item ID for arrow, Home and End navigation across desktop and phone tracks. */
export function nextRovingTarget(
  rovingItems: readonly RovingItem[],
  activeRovingId: string | null,
  key: string,
  isPhone: boolean,
): string | null {
  if (rovingItems.length === 0 || activeRovingId === null) return null
  const currentIndex = rovingItems.findIndex((item) => item.id === activeRovingId)
  if (currentIndex < 0) return null
  const current = rovingItems[currentIndex]
  const milestoneItems = rovingItems.filter((item) => item.objectiveIndex === null)

  if (key === "Home") return rovingItems[0].id
  if (key === "End") return (isPhone ? rovingItems : milestoneItems).at(-1)?.id ?? null

  if (isPhone) {
    if (key === "ArrowDown") return rovingItems[Math.min(rovingItems.length - 1, currentIndex + 1)]?.id ?? null
    if (key === "ArrowUp") return rovingItems[Math.max(0, currentIndex - 1)]?.id ?? null
    return null
  }

  if (key === "ArrowRight" || key === "ArrowLeft") {
    const mIdx = milestoneItems.findIndex((item) => item.id === current.milestoneId)
    const delta = key === "ArrowRight" ? 1 : -1
    return milestoneItems[Math.max(0, Math.min(milestoneItems.length - 1, mIdx + delta))]?.id ?? null
  }
  if (key === "ArrowDown" || key === "ArrowUp") {
    const sameGroup = rovingItems.filter((item) => item.milestoneId === current.milestoneId)
    const pos = sameGroup.findIndex((item) => item.id === current.id)
    const delta = key === "ArrowDown" ? 1 : -1
    return sameGroup[pos + delta]?.id ?? null
  }
  return null
}

/** Builds the heading ID of an objective card inside the inspector for focus handoff. */
export { objectiveHeadingId }
