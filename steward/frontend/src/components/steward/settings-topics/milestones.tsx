import { PlusIcon } from "@/components/ui/icons"
import { useCallback, useEffect, useId, useMemo, useRef, useState, type KeyboardEvent } from "react"

import { ActionDialog, type Ask } from "@/components/steward/game-actions"
import { focusField, SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import {
  MilestoneInspector,
  UnmatchedMilestoneInspector,
} from "@/components/steward/settings-topics/milestone-inspector"
import {
  budgetSums,
  type MilestoneRow,
  type ObjectiveRow,
} from "@/components/steward/settings-topics/milestone-objectives"
import {
  buildRovingItems,
  enrichMilestonesChanges,
  milestoneTargetFromControlId,
  nextRovingTarget,
  validateMilestonesTrack,
} from "@/components/steward/settings-topics/milestone-track-helpers"
import {
  MilestonesTrackList,
  ResetTrackButton,
  type TrackSelection,
} from "@/components/steward/settings-topics/milestone-track-list"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogDescription,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
} from "@/components/ui/responsive-dialog"
import type { AppliedMilestone, MilestoneResolvedName, SmpMilestone, SmpObjective } from "@/lib/api"
import { useGameData, useMilestonesEditor } from "@/lib/queries"
import { fieldId, isJsonObject } from "@/lib/setting-groups"
import { generatedKeysOf, type Json } from "@/lib/setting-rules"
import { useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"
import { useTier } from "@/lib/viewport"

const SKIP_CLIENT_KEY_RULES = new Set(["milestones.key", "milestones.objectives.key"])

/** Unified Milestones track and editor: one workspace, one SaveBar, roving track navigation and live progress. */
export function MilestonesSettings({ title, focus }: TopicViewProps) {
  const tier = useTier()
  const isPhone = tier === "phone"
  const editor = useMilestonesEditor()
  const border = useSettingGroup("smp/custom-border")
  const worlds = useSettingGroup("smp/worlds")
  const game = useGameData()
  const inspectorId = useId()
  const headingId = useId()
  const addButtonRef = useRef<HTMLButtonElement>(null)
  const triggerMap = useRef(new Map<string, HTMLButtonElement>())

  // Stable client IDs for rows so new unsaved rows map cleanly across reorders, unread text and server key generation.
  const nextClientSeq = useRef(1)
  const [milestoneClientIds, setMilestoneClientIds] = useState<string[]>([])
  const [objectiveClientIds, setObjectiveClientIds] = useState<Record<string, string[]>>({})
  const [keyToClientId, setKeyToClientId] = useState<Record<string, string>>({})
  const [selection, setSelection] = useState<TrackSelection | null>(null)
  const [drawerOpen, setDrawerOpen] = useState(false)
  const [drawerSaveBarHost, setDrawerSaveBarHost] = useState<HTMLDivElement | null>(null)
  const [rovingId, setRovingId] = useState<string | null>(null)
  const [ask, setAsk] = useState<Ask | null>(null)
  const [pendingObjectiveFocus, setPendingObjectiveFocus] = useState<string | null>(null)
  const [pendingControlFocus, setPendingControlFocus] = useState<string | null>(null)
  const [prevFocus, setPrevFocus] = useState<string | undefined>(undefined)

  const liveData = editor.data?.live
  const liveAvailable = !editor.isError && (liveData?.available ?? false)
  const liveUnavailable = editor.isError || (liveData !== undefined && !liveData.available)
  const liveReadDetail = editor.isError ? editor.error.message : (liveData?.error ?? null)
  const resetGeneration = liveData?.resetGeneration ?? 0

  const borderRevision = editor.data?.borderRevision ?? border.document?.revision
  const overworldName = editor.data?.overworldName?.trim() || worlds.values["world-nordtal"]?.trim() || "nordtal"
  const polygonNames = useMemo(() => {
    const names = new Set<string>(editor.data?.borderRegions ?? [])
    for (const world of border.values.worlds) {
      if (world.world.trim() !== overworldName) continue
      for (const poly of world.polygons) {
        const trimmed = poly.name.trim()
        if (trimmed !== "") names.add(trimmed)
      }
    }
    return [...names].toSorted((a, b) => a.localeCompare(b))
  }, [editor.data?.borderRegions, border.values.worlds, overworldName])

  const storedMilestoneKeys = useMemo(
    () => new Set(liveAvailable ? (liveData?.milestones.map((m) => m.key) ?? []) : []),
    [liveAvailable, liveData],
  )
  const liveByKey = useMemo(
    () => new Map<string, SmpMilestone>(liveAvailable ? (liveData?.milestones.map((m) => [m.key, m]) ?? []) : []),
    [liveAvailable, liveData],
  )
  const storedObjectivesByMilestone = useMemo(() => {
    const map = new Map<string, Map<string, SmpObjective>>()
    if (!liveAvailable) return map
    for (const m of liveData?.milestones ?? []) {
      map.set(m.key, new Map(m.objectives.map((o) => [o.key, o])))
    }
    return map
  }, [liveAvailable, liveData])

  const resolvedMilestoneNames = useMemo(
    () => new Map<string, MilestoneResolvedName>(Object.entries(editor.data?.milestoneNames ?? {})),
    [editor.data?.milestoneNames],
  )
  const resolvedObjectiveNames = useMemo(
    () => new Map<string, MilestoneResolvedName>(Object.entries(editor.data?.objectiveNames ?? {})),
    [editor.data?.objectiveNames],
  )

  const prepareChanges = useCallback(
    (changes: Record<string, Json>) => ({
      changes: enrichMilestonesChanges(changes, milestoneClientIds, objectiveClientIds),
      counterpartRevision: borderRevision,
    }),
    [borderRevision, milestoneClientIds, objectiveClientIds],
  )

  const recordGeneratedKeys = useCallback((keys: Record<string, string>) => {
    const entries = Object.entries(keys)
    if (entries.length === 0) return
    setKeyToClientId((prev) => {
      const next = { ...prev }
      for (const [clientId, generatedKey] of entries) next[generatedKey] = clientId
      return next
    })
  }, [])

  const onSaved = useCallback(
    (saved: { generatedKeys?: Record<string, string> }) => {
      if (saved.generatedKeys) recordGeneratedKeys(saved.generatedKeys)
    },
    [recordGeneratedKeys],
  )

  const onRefused = useCallback(
    (error: Error) => {
      recordGeneratedKeys(generatedKeysOf(error))
    },
    [recordGeneratedKeys],
  )

  const validateMilestones = useCallback(
    (values: { milestones: readonly MilestoneRow[] }) => validateMilestonesTrack(values.milestones, liveByKey),
    [liveByKey],
  )

  const milestones = useSettingGroup("smp/milestones", {
    prepareChanges,
    onSaved,
    onRefused,
    validateValues: validateMilestones,
    skipClientRulesFor: SKIP_CLIENT_KEY_RULES,
  })

  const rows = milestones.get("milestones") as readonly MilestoneRow[]

  const savedMilestoneKeys = useMemo(() => {
    const keys = new Set<string>()
    const raw = milestones.document?.values?.milestones
    if (Array.isArray(raw)) {
      for (const entry of raw) {
        if (isJsonObject(entry) && typeof entry.key === "string" && entry.key.trim() !== "") keys.add(entry.key)
      }
    }
    return keys
  }, [milestones.document])

  // Synchronize stable client row IDs whenever the row count or saved keys shift (e.g. initial load or post-save).
  useEffect(() => {
    setMilestoneClientIds((prev) => {
      const next: string[] = []
      const used = new Set<string>()
      for (let i = 0; i < rows.length; i++) {
        const key = rows[i].key
        let id =
          (key !== "" ? keyToClientId[key] : undefined) ??
          (prev[i] && !used.has(prev[i]) ? prev[i] : undefined) ??
          (key !== "" ? `m:${key}` : `m:new:${nextClientSeq.current++}`)
        if (used.has(id)) id = `m:new:${nextClientSeq.current++}`
        used.add(id)
        next.push(id)
      }
      if (next.length === prev.length && next.every((v, idx) => v === prev[idx])) return prev
      return next
    })
  }, [rows, keyToClientId])

  useEffect(() => {
    setObjectiveClientIds((prev) => {
      const next: Record<string, string[]> = {}
      let changed = false
      for (let mIdx = 0; mIdx < rows.length; mIdx++) {
        const mId = milestoneClientIds[mIdx]
        if (!mId) continue
        const existing = prev[mId] ?? []
        const list: string[] = []
        const used = new Set<string>()
        for (let oIdx = 0; oIdx < rows[mIdx].objectives.length; oIdx++) {
          const obj = rows[mIdx].objectives[oIdx]
          let id =
            (obj.key !== "" ? keyToClientId[`${rows[mIdx].key}:${obj.key}`] : undefined) ??
            (existing[oIdx] && !used.has(existing[oIdx]) ? existing[oIdx] : undefined) ??
            (obj.key !== "" ? `o:${obj.key}` : `o:new:${nextClientSeq.current++}`)
          if (used.has(id)) id = `o:new:${nextClientSeq.current++}`
          used.add(id)
          list.push(id)
        }
        next[mId] = list
        if (list.length !== existing.length || list.some((v, idx) => v !== existing[idx])) changed = true
      }
      if (!changed && Object.keys(prev).length === Object.keys(next).length) return prev
      return next
    })
  }, [rows, milestoneClientIds, keyToClientId])

  const editableKeySet = useMemo(() => new Set(rows.map((row) => row.key).filter(Boolean)), [rows])
  const appliedByKey = useMemo(
    () => new Map<string, AppliedMilestone>((liveData?.appliedMilestones ?? []).map((item) => [item.key, item])),
    [liveData],
  )
  const unmatchedLive = useMemo(() => {
    if (!liveAvailable) return [] as SmpMilestone[]
    const remaining = new Map(
      (liveData?.milestones ?? []).filter((m) => !editableKeySet.has(m.key)).map((m) => [m.key, m]),
    )
    const ordered: SmpMilestone[] = []
    for (const applied of liveData?.appliedMilestones ?? []) {
      const hit = remaining.get(applied.key)
      if (hit) {
        ordered.push(hit)
        remaining.delete(applied.key)
      }
    }
    for (const leftover of remaining.values()) ordered.push(leftover)
    return ordered
  }, [liveAvailable, liveData, editableKeySet])

  const effectiveSelection: TrackSelection | null = useMemo(() => {
    if (selection?.kind === "editable" && milestoneClientIds.includes(selection.clientId)) return selection
    if (selection?.kind === "unmatched" && unmatchedLive.some((m) => m.key === selection.key)) return selection
    if (!isPhone && milestoneClientIds.length > 0) return { kind: "editable", clientId: milestoneClientIds[0] }
    if (!isPhone && unmatchedLive.length > 0) return { kind: "unmatched", key: unmatchedLive[0].key }
    return null
  }, [selection, milestoneClientIds, unmatchedLive, isPhone])

  if (focus !== prevFocus) {
    setPrevFocus(focus)
    if (focus) {
      const targetClientId = milestoneTargetFromControlId(milestones.id, focus, milestoneClientIds, rows, keyToClientId)
      if (targetClientId) {
        setSelection({ kind: "editable", clientId: targetClientId })
        if (isPhone) setDrawerOpen(true)
      } else if (effectiveSelection !== null && isPhone) {
        setDrawerOpen(true)
      }
      setPendingControlFocus(focus)
    }
  }

  useEffect(() => {
    if (!pendingObjectiveFocus) return undefined
    const frame = window.requestAnimationFrame(() => {
      const target = document.getElementById(pendingObjectiveFocus)
      if (target) target.focus({ preventScroll: false })
      setPendingObjectiveFocus(null)
    })
    return () => window.cancelAnimationFrame(frame)
  }, [pendingObjectiveFocus])

  useEffect(() => {
    if (!pendingControlFocus) return undefined
    let inner = 0
    const outer = window.requestAnimationFrame(() => {
      inner = window.requestAnimationFrame(() => {
        if (!focusField(pendingControlFocus)) document.getElementById(headingId)?.focus()
        setPendingControlFocus(null)
      })
    })
    return () => {
      window.cancelAnimationFrame(outer)
      if (inner !== 0) window.cancelAnimationFrame(inner)
    }
  }, [pendingControlFocus, headingId])

  const selectEditable = useCallback(
    (clientId: string, objHeading?: string) => {
      setSelection({ kind: "editable", clientId })
      if (isPhone) setDrawerOpen(true)
      if (objHeading) setPendingObjectiveFocus(objHeading)
    },
    [isPhone],
  )

  const selectUnmatched = useCallback(
    (key: string) => {
      setSelection({ kind: "unmatched", key })
      if (isPhone) setDrawerOpen(true)
    },
    [isPhone],
  )

  const handleErrorJump = useCallback(
    (controlId: string) => {
      const targetClientId = milestoneTargetFromControlId(
        milestones.id,
        controlId,
        milestoneClientIds,
        rows,
        keyToClientId,
      )
      if (targetClientId) {
        setSelection({ kind: "editable", clientId: targetClientId })
        if (isPhone) setDrawerOpen(true)
        setPendingControlFocus(controlId)
        return
      }
      if (effectiveSelection !== null) {
        if (isPhone) setDrawerOpen(true)
        setPendingControlFocus(controlId)
      }
    },
    [milestones.id, milestoneClientIds, rows, keyToClientId, isPhone, effectiveSelection],
  )

  const addMilestone = () => {
    const newId = `m:new:${nextClientSeq.current++}`
    const nextRow: MilestoneRow = {
      key: "",
      name: "",
      "name-de": "",
      unlocks: "NOTHING",
      "border-regions": [],
      "admin-unlocked": false,
      objectives: [],
    }
    setMilestoneClientIds((prev) => [...prev, newId])
    milestones.write("milestones", [...rows, nextRow])
    selectEditable(newId)
    setRovingId(`ms:${newId}`)
  }

  const moveMilestone = (index: number, delta: -1 | 1) => {
    const target = index + delta
    if (target < 0 || target >= rows.length) return
    const nextRows = [...rows]
    const [movedRow] = nextRows.splice(index, 1)
    nextRows.splice(target, 0, movedRow)
    setMilestoneClientIds((prev) => {
      const next = [...prev]
      const [movedId] = next.splice(index, 1)
      if (movedId) next.splice(target, 0, movedId)
      return next
    })
    milestones.write("milestones", nextRows)
    const initiatingDisabled = delta === -1 ? target === 0 : target === nextRows.length - 1
    if (initiatingDisabled) {
      const counterpartId =
        nextRows.length > 1 ? (delta === -1 ? `${inspectorId}-move-down` : `${inspectorId}-move-up`) : headingId
      window.requestAnimationFrame(() => document.getElementById(counterpartId)?.focus())
    }
  }

  const removeMilestone = (index: number) => {
    const removedId = milestoneClientIds[index]
    const nextIds = milestoneClientIds.filter((_, idx) => idx !== index)
    const nextRows = rows.filter((_, idx) => idx !== index)
    if (removedId) milestones.clearUnreadPrefix(`${removedId}:`)
    setMilestoneClientIds(nextIds)
    milestones.write("milestones", nextRows)
    const fallbackId = nextIds[index] ?? nextIds[index - 1]
    if (fallbackId) {
      setSelection({ kind: "editable", clientId: fallbackId })
      setRovingId(`ms:${fallbackId}`)
      if (isPhone) {
        setDrawerOpen(false)
        window.requestAnimationFrame(() => triggerMap.current.get(`ms:${fallbackId}`)?.focus())
      }
    } else if (unmatchedLive.length > 0) {
      const firstUnmatched = unmatchedLive[0].key
      setSelection({ kind: "unmatched", key: firstUnmatched })
      setRovingId(`um:${firstUnmatched}`)
      if (isPhone) {
        setDrawerOpen(false)
        window.requestAnimationFrame(() => triggerMap.current.get(`um:${firstUnmatched}`)?.focus())
      }
    } else {
      setSelection(null)
      setDrawerOpen(false)
      window.requestAnimationFrame(() => addButtonRef.current?.focus())
    }
  }

  const addObjective = (mIdx: number) => {
    const mId = milestoneClientIds[mIdx]
    const newObjId = `o:new:${nextClientSeq.current++}`
    if (mId) {
      setObjectiveClientIds((prev) => ({ ...prev, [mId]: [...(prev[mId] ?? []), newObjId] }))
    }
    const nextObj: ObjectiveRow = {
      key: "",
      name: "",
      "name-de": "",
      type: "HAND_IN",
      target: 1,
      "aura-budget": 0,
      "spin-budget": 0,
      items: [],
      statistic: "",
      subjects: [],
      advancement: "",
      "reward-item": [],
    }
    milestones.write(`milestones.${mIdx}.objectives`, [...rows[mIdx].objectives, nextObj])
  }

  const removeObjective = (mIdx: number, oIdx: number) => {
    const mId = milestoneClientIds[mIdx]
    const objId = mId ? objectiveClientIds[mId]?.[oIdx] : undefined
    if (mId && objId) milestones.clearUnreadPrefix(`${mId}:${objId}:`)
    if (mId) {
      setObjectiveClientIds((prev) => ({
        ...prev,
        [mId]: (prev[mId] ?? []).filter((_, idx) => idx !== oIdx),
      }))
    }
    milestones.write(
      `milestones.${mIdx}.objectives`,
      rows[mIdx].objectives.filter((_, idx) => idx !== oIdx),
    )
    window.requestAnimationFrame(() => document.getElementById(headingId)?.focus())
  }

  const rovingItems = useMemo(
    () => buildRovingItems(rows, milestoneClientIds, objectiveClientIds, unmatchedLive),
    [rows, milestoneClientIds, objectiveClientIds, unmatchedLive],
  )

  const activeRovingId = useMemo(() => {
    if (rovingId && rovingItems.some((item) => item.id === rovingId)) return rovingId
    return rovingItems[0]?.id ?? null
  }, [rovingId, rovingItems])

  const onTrackKeyDown = (event: KeyboardEvent<HTMLElement>) => {
    const nextId = nextRovingTarget(rovingItems, activeRovingId, event.key, isPhone)
    if (!nextId) return
    event.preventDefault()
    setRovingId(nextId)
    const el = triggerMap.current.get(nextId)
    if (el) {
      el.focus()
      el.scrollIntoView?.({ block: "nearest", inline: "nearest" })
    }
  }

  const registerTrigger = useCallback((id: string, el: HTMLButtonElement | null) => {
    if (el) triggerMap.current.set(id, el)
    else triggerMap.current.delete(id)
  }, [])

  const seasonBudgets = useMemo(() => {
    let aura = 0
    let spins = 0
    for (const milestone of rows) {
      const sums = budgetSums(milestone.objectives)
      aura += sums.aura
      spins += sums.spins
    }
    return { aura, spins }
  }, [rows])

  const unlockLabels = milestones.choiceLabels("milestones.unlocks")?.names
  const unlockIcons = milestones.choiceLabels("milestones.unlocks")?.icons
  const typeIcons = milestones.choiceLabels("milestones.objectives.type")?.icons
  const atlas = game.data?.icons
  const editDisabled =
    !milestones.writable || milestones.document === undefined || milestones.environmentOverridden("milestones")
  const pendingReloadBanner =
    liveAvailable &&
    milestones.document !== undefined &&
    liveData?.appliedRevision !== undefined &&
    liveData.appliedRevision !== milestones.document.revision

  const selectedEditableIndex =
    effectiveSelection?.kind === "editable" ? milestoneClientIds.indexOf(effectiveSelection.clientId) : -1
  const selectedRow =
    selectedEditableIndex >= 0 && selectedEditableIndex < rows.length ? rows[selectedEditableIndex] : undefined
  const selectedUnmatched =
    effectiveSelection?.kind === "unmatched"
      ? unmatchedLive.find((item) => item.key === effectiveSelection.key)
      : undefined

  const inspectorBody =
    selectedRow !== undefined && effectiveSelection?.kind === "editable" ? (
      <MilestoneInspector
        inspectorId={inspectorId}
        headingId={headingId}
        milestones={milestones}
        milestoneIndex={selectedEditableIndex}
        milestoneClientId={effectiveSelection.clientId}
        objectiveClientIds={objectiveClientIds[effectiveSelection.clientId] ?? []}
        rows={rows}
        overworldName={overworldName}
        polygonNames={polygonNames}
        liveAvailable={liveAvailable}
        liveMilestone={liveByKey.get(selectedRow.key)}
        resetGeneration={resetGeneration}
        savedMilestoneKeys={savedMilestoneKeys}
        storedMilestoneKeys={storedMilestoneKeys}
        storedObjectivesByMilestone={storedObjectivesByMilestone}
        resolvedMilestoneName={resolvedMilestoneNames.get(selectedRow.key)}
        resolvedObjectiveNames={resolvedObjectiveNames}
        onMove={moveMilestone}
        onRemove={removeMilestone}
        onAddObjective={addObjective}
        onRemoveObjective={removeObjective}
        onAsk={setAsk}
      />
    ) : selectedUnmatched ? (
      <UnmatchedMilestoneInspector
        inspectorId={inspectorId}
        headingId={headingId}
        liveMilestone={selectedUnmatched}
        appliedSnapshot={appliedByKey.get(selectedUnmatched.key)}
        resetGeneration={resetGeneration}
        atlas={atlas}
        unlockIcons={unlockIcons}
        typeIcons={typeIcons}
        onAsk={setAsk}
      />
    ) : null

  const drawerTitle =
    selectedRow !== undefined
      ? (selectedRow.name ?? "").trim() ||
        resolvedMilestoneNames.get(selectedRow.key)?.en ||
        selectedRow.key ||
        t("steward.settings-kit.milestones-numbered", { index: selectedEditableIndex + 1 })
      : (selectedUnmatched?.name ?? selectedUnmatched?.key ?? t("steward.settings-kit.milestones-fallback"))

  const phoneDrawerOpen = isPhone && drawerOpen

  return (
    <SettingsWorkspace
      title={title}
      groups={[milestones]}
      focus={focus}
      saveBarHost={phoneDrawerOpen ? drawerSaveBarHost : null}
      onJumpToErrorField={handleErrorJump}
      headerActions={
        <div className="flex flex-wrap items-center gap-2">
          <Button
            ref={addButtonRef}
            type="button"
            variant="outline"
            size="sm"
            disabled={editDisabled}
            onClick={addMilestone}
          >
            <PlusIcon aria-hidden />
            {t("steward.game.milestones-add-milestone")}
          </Button>
          <ResetTrackButton disabled={!liveAvailable || (liveData?.milestones.length ?? 0) === 0} />
        </div>
      }
    >
      <div className="flex flex-col gap-4">
        <div className="flex flex-wrap items-center justify-between gap-2 text-caption text-muted-foreground tnum">
          <div className="flex flex-wrap items-center gap-3">
            <span>{t("steward.game.milestones-configured-totals")}</span>
            <span className="inline-flex items-center gap-1 text-foreground">
              <TERM_ICON.aura className="size-3.5 text-muted-foreground" aria-hidden />
              {t("steward.game.aura-awarded", { total: seasonBudgets.aura })}
            </span>
            <span className="inline-flex items-center gap-1 text-foreground">
              <TERM_ICON.spins className="size-3.5 text-muted-foreground" aria-hidden />
              {t("steward.game.spins-awarded", { total: seasonBudgets.spins })}
            </span>
          </div>
          {liveData?.resetPending ? (
            <span role="status" className="text-caption text-muted-foreground">
              {t("steward.game.reset-pending")}
            </span>
          ) : null}
        </div>

        {liveUnavailable ? (
          <div
            role="alert"
            className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border bg-card px-3 py-2 text-label text-destructive"
          >
            <span>
              {liveReadDetail
                ? `${t("steward.game.milestones-live-unavailable")} ${liveReadDetail}`
                : t("steward.game.milestones-live-unavailable")}
            </span>
            <Button type="button" variant="outline" size="sm" onClick={() => void editor.refetch()}>
              {t("steward.game.milestones-live-retry")}
            </Button>
          </div>
        ) : null}

        {liveAvailable && liveData?.refusedReason ? (
          <div
            role="alert"
            className="flex flex-wrap items-center gap-2 rounded-md border border-border bg-card px-3 py-2 text-label text-destructive"
          >
            <span className="font-medium">{t("steward.game.milestones-reload-refused")}:</span>
            <span>{liveData.refusedReason}</span>
          </div>
        ) : pendingReloadBanner ? (
          <div
            role="status"
            className="flex flex-wrap items-center gap-2 rounded-md border border-border bg-card px-3 py-2 text-caption text-muted-foreground"
          >
            <Badge variant="outline" className="font-normal text-muted-foreground">
              {t("steward.game.milestones-pending-reload")}
            </Badge>
          </div>
        ) : null}

        <MilestonesTrackList
          listId={fieldId(milestones.id, "milestones")}
          inspectorId={inspectorId}
          isPhone={isPhone}
          rows={rows}
          milestoneClientIds={milestoneClientIds}
          objectiveClientIds={objectiveClientIds}
          unmatchedLive={unmatchedLive}
          liveAvailable={liveAvailable}
          liveByKey={liveByKey}
          appliedByKey={appliedByKey}
          storedObjectivesByMilestone={storedObjectivesByMilestone}
          resolvedMilestoneNames={resolvedMilestoneNames}
          resolvedObjectiveNames={resolvedObjectiveNames}
          effectiveSelection={effectiveSelection}
          activeRovingId={activeRovingId}
          atlas={atlas}
          unlockLabels={unlockLabels}
          unlockIcons={unlockIcons}
          typeIcons={typeIcons}
          onRegisterTrigger={registerTrigger}
          onFocusRoving={setRovingId}
          onSelectEditable={selectEditable}
          onSelectUnmatched={selectUnmatched}
          onTrackKeyDown={onTrackKeyDown}
        />

        {!isPhone && inspectorBody ? (
          <div className="rounded-lg border border-border bg-card p-4">{inspectorBody}</div>
        ) : null}

        {isPhone ? (
          <ResponsiveDialog
            open={phoneDrawerOpen && inspectorBody !== null}
            onOpenChange={(open) => {
              setDrawerOpen(open)
              if (!open && activeRovingId) {
                window.requestAnimationFrame(() => triggerMap.current.get(activeRovingId)?.focus())
              }
            }}
          >
            <ResponsiveDialogContent
              onOpenAutoFocus={(event) => {
                if (pendingObjectiveFocus || pendingControlFocus) return
                event.preventDefault()
                window.requestAnimationFrame(() => document.getElementById(headingId)?.focus())
              }}
              className="flex flex-col gap-0 p-0"
            >
              <ResponsiveDialogHeader className="shrink-0 border-b border-border px-4 py-3">
                <ResponsiveDialogTitle>{drawerTitle}</ResponsiveDialogTitle>
                <ResponsiveDialogDescription className="sr-only">
                  {t("steward.game.milestones-close-inspector")}
                </ResponsiveDialogDescription>
              </ResponsiveDialogHeader>
              <div className="min-h-0 flex-1 overflow-y-auto p-4">{inspectorBody}</div>
              <div ref={setDrawerSaveBarHost} className="shrink-0" />
            </ResponsiveDialogContent>
          </ResponsiveDialog>
        ) : null}

        <ActionDialog ask={ask} onClose={() => setAsk(null)} refresh="smp-track" />
      </div>
    </SettingsWorkspace>
  )
}
