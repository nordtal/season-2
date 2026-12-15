import {
  ArrowCounterClockwiseIcon,
  ArrowDownIcon,
  ArrowUpIcon,
  CopyIcon,
  PlusIcon,
  TrashIcon,
} from "@/components/ui/icons"
import { useEffect, useEffectEvent, useRef, useState, type KeyboardEvent, type RefObject } from "react"

import { DraftDot } from "@/components/steward/draft-dot"
import { EmptyState } from "@/components/steward/empty-state"
import { Field } from "@/components/steward/field"
import { RowActions, type RowAction as RowMenuAction } from "@/components/steward/row-actions"
import {
  deriveCornerMeta,
  insertCornerKey,
  loadCornerBaseline,
  moveCornerKey,
  reconcileCornerBaseline,
  removeCornerKey,
  restoreCorner,
  saveCornerBaseline,
  type CornerBaselineState,
} from "@/components/steward/settings-kit/corner-keys"
import { NumberBox } from "@/components/steward/settings-kit/fields"
import type { PlanPoint } from "@/components/steward/settings-kit/plan-view"
import { Hint } from "@/components/steward/status"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import type { GroupId } from "@/lib/setting-groups"
import type { SettingGroupState } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

/**
 * Validates area corner paths in `group` by syncing `group.unread` for each path-to-error entry and always clearing
 * the exact paths previously set.
 */
export function useAreaCornerValidation<G extends GroupId>(
  group: SettingGroupState<G>,
  errorsByPath: Readonly<Record<string, string>>,
) {
  const { unread } = group
  const entries = Object.entries(errorsByPath).toSorted(([a], [b]) => a.localeCompare(b))
  const key = entries.map(([path, msg]) => `${path}\u0001${msg}`).join("\0")
  const missingError = entries.some(([path, msg]) => group.errorAt(path) !== msg)
  const activeRef = useRef<Map<string, string>>(new Map())
  useEffect(() => {
    const next = new Map<string, string>(
      key === ""
        ? []
        : key.split("\0").map((entry) => {
            const sep = entry.indexOf("\u0001")
            return [entry.slice(0, sep), entry.slice(sep + 1)]
          }),
    )
    for (const prev of activeRef.current.keys()) {
      if (!next.has(prev)) unread(prev, null)
    }
    for (const [path, msg] of next) {
      if (activeRef.current.get(path) !== msg || missingError) unread(path, msg)
    }
    activeRef.current = next
  }, [unread, key, missingError])
  useEffect(
    () => () => {
      for (const path of activeRef.current.keys()) unread(path, null)
      activeRef.current = new Map()
    },
    [unread],
  )
}

/**
 * Validates that every area in `group` holds at least 3 corners by syncing `group.unread` for each path in
 * `invalidPaths` and always clearing the exact paths previously set.
 */
export function useMinimumCornersValidation<G extends GroupId>(
  group: SettingGroupState<G>,
  invalidPaths: readonly string[],
) {
  const message = t("steward.settings-kit.corners-minimum")
  const errors: Record<string, string> = {}
  for (const path of invalidPaths) errors[path] = message
  useAreaCornerValidation(group, errors)
}

export type AreaCornersConfig = {
  id: string
  /** Scope key for persisting client-only corner identity and saved baseline in sessionStorage. */
  scopeKey?: string
  /** Document revision string so baseline advances cleanly after save. */
  revision?: string | null
  /** Saved corners from the backing document for per-axis undo and restore. */
  savedRows?: PlanPoint[]
  /** Monotonic token bumped when an in-game draft replaces this area so fresh keys and `Revert area` appear. */
  importToken?: number
  label: string
  explanation?: string
  changed?: boolean
  error?: string
  rows: PlanPoint[]
  disabled: boolean
  xHeader?: string
  zHeader?: string
  cornerId: (index: number, axis: "x" | "z") => string
  cornerError: (index: number, axis: "x" | "z") => string | undefined
  onCornerChange: (index: number, axis: "x" | "z", value: number) => void
  onCornerProblem: (index: number, axis: "x" | "z", problem: string | null) => void
  onChange: (corners: PlanPoint[]) => void
  onStart: () => void
  onDirtyIndicesChange?: (indices: ReadonlySet<number>) => void
}

export type CornerKeyActions = {
  insertAt: (insertIndex: number) => void
  removeAt: (removeIndex: number) => void
}

/**
 * Corner coordinate table with stable client-only corner identity, per-axis DraftDot and inline revert,
 * new-corner and moved badges, removed-corner Restore, and whole-area Revert for imported shapes.
 */
export function CornersEditor({
  corners,
  selected,
  onSelect,
  keyActionsRef,
}: {
  corners: AreaCornersConfig
  selected: number | undefined
  onSelect: (corner: number) => void
  /** Exposes key-preserving insert/remove hooks so map keyboard actions keep saved corner identity intact. */
  keyActionsRef?: RefObject<CornerKeyActions | null>
}) {
  const scope = corners.scopeKey ?? corners.id
  const savedRows = corners.savedRows ?? corners.rows
  const revision = corners.revision ?? null
  const [baseline, setBaseline] = useState<CornerBaselineState>(() =>
    loadCornerBaseline(scope, savedRows, corners.rows, revision),
  )
  const [lastScope, setLastScope] = useState(scope)
  const [lastImportToken, setLastImportToken] = useState(corners.importToken ?? 0)
  const [dragged, setDragged] = useState<number | null>(null)

  let active = baseline
  if (lastScope !== scope) {
    active = loadCornerBaseline(scope, savedRows, corners.rows, revision)
    setLastScope(scope)
    setLastImportToken(corners.importToken ?? 0)
    setBaseline(active)
  } else if ((corners.importToken ?? 0) !== lastImportToken) {
    const startSeq = active.nextSeq
    const nextKeys = Array.from({ length: corners.rows.length }, (_, idx) => `imp-${startSeq + idx}`)
    active = { ...active, keys: nextKeys, imported: true, nextSeq: startSeq + corners.rows.length }
    setLastImportToken(corners.importToken ?? 0)
    setBaseline(active)
  } else {
    const reconciled = reconcileCornerBaseline(active, savedRows, corners.rows, revision)
    if (reconciled !== active) {
      active = reconciled
      setBaseline(reconciled)
    }
  }

  useEffect(() => {
    saveCornerBaseline(scope, active)
  }, [scope, active])

  const { rowsMeta, removedCorners, dirtyIndices } = deriveCornerMeta(active, corners.rows)
  const dirtySignature = [...dirtyIndices].join(",")
  const onDirtyChange = corners.onDirtyIndicesChange
  useEffect(() => {
    onDirtyChange?.(new Set(dirtySignature === "" ? [] : dirtySignature.split(",").map(Number)))
  }, [dirtySignature, onDirtyChange])

  const updateBaseline = (next: CornerBaselineState) => {
    setBaseline(next)
    saveCornerBaseline(scope, next)
  }

  const insertKeyFromMap = useEffectEvent((insertIndex: number) => {
    updateBaseline(insertCornerKey(active, insertIndex))
  })

  const removeKeyFromMap = useEffectEvent((removeIndex: number) => {
    updateBaseline(removeCornerKey(active, removeIndex))
  })

  useEffect(() => {
    if (!keyActionsRef) return undefined
    keyActionsRef.current = {
      insertAt: insertKeyFromMap,
      removeAt: removeKeyFromMap,
    }
    return () => {
      keyActionsRef.current = null
    }
  }, [keyActionsRef])

  const moveRow = (from: number, to: number) => {
    if (from === to || to < 0 || to >= corners.rows.length) return
    updateBaseline(moveCornerKey(active, from, to))
    corners.onChange(corners.rows.toSpliced(from, 1).toSpliced(to, 0, corners.rows[from] ?? { x: 0, z: 0 }))
    onSelect(to)
  }

  const duplicateRow = (index: number) => {
    updateBaseline(insertCornerKey(active, index + 1))
    corners.onChange(corners.rows.toSpliced(index + 1, 0, corners.rows[index] ?? { x: 0, z: 0 }))
    onSelect(index + 1)
  }

  const removeRow = (index: number) => {
    if (corners.rows.length <= 3) return
    updateBaseline(removeCornerKey(active, index))
    corners.onChange(corners.rows.toSpliced(index, 1))
  }

  const addCorner = () => {
    const list = corners.rows
    if (list.length === 0) {
      corners.onStart()
      return
    }
    const last = list[list.length - 1]
    const first = list[0]
    const next = { x: Math.round((last.x + first.x) / 2), z: Math.round((last.z + first.z) / 2) }
    updateBaseline(insertCornerKey(active, list.length))
    corners.onChange([...list, next])
    onSelect(list.length)
  }

  const revertArea = () => {
    const restoredRows = active.saved.map((entry) => ({ x: entry.x, z: entry.z }))
    const restoredState: CornerBaselineState = {
      ...active,
      keys: active.saved.map((entry) => entry.key),
      imported: false,
    }
    updateBaseline(restoredState)
    corners.onChange(restoredRows)
  }

  const onTableKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
    if (!(event.target instanceof HTMLElement)) return
    const rowEl = event.target.closest<HTMLElement>("[data-row]")
    const cellEl = event.target.closest<HTMLElement>("[data-cell]")
    if (rowEl === null) return
    const index = Number(rowEl.dataset.row)
    const step = event.key === "ArrowUp" ? -1 : event.key === "ArrowDown" ? 1 : 0
    if (event.altKey && step !== 0 && !corners.disabled) {
      const to = index + step
      if (to < 0 || to >= corners.rows.length) return
      event.preventDefault()
      moveRow(index, to)
      const col = cellEl?.dataset.cell
      const table = event.currentTarget
      requestAnimationFrame(() => {
        if (col) table.querySelector<HTMLElement>(`[data-row="${to}"] [data-cell="${col}"] input`)?.focus()
      })
      return
    }
    if (event.key === "Enter" && event.target instanceof HTMLInputElement && cellEl !== null) {
      event.preventDefault()
      const targetRow = index + (event.shiftKey ? -1 : 1)
      const col = cellEl.dataset.cell
      if (col)
        event.currentTarget.querySelector<HTMLElement>(`[data-row="${targetRow}"] [data-cell="${col}"] input`)?.focus()
    }
  }

  const xHeader = corners.xHeader ?? "X"
  const zHeader = corners.zHeader ?? "Z"
  const countError = corners.rows.length < 3 ? t("steward.settings-kit.corners-minimum") : null

  return (
    <Field
      id={corners.id}
      label={corners.label}
      explanation={corners.explanation}
      changed={corners.changed}
      error={corners.error ?? countError ?? undefined}
      action={
        active.imported && active.saved.length > 0 && !corners.disabled ? (
          <Button type="button" variant="ghost" size="xs" onClick={revertArea}>
            <ArrowCounterClockwiseIcon aria-hidden />
            {t("steward.settings-kit.corner-revert-area")}
          </Button>
        ) : undefined
      }
    >
      <div tabIndex={-1} className="flex flex-col gap-2 outline-none">
        {corners.rows.length === 0 ? (
          <EmptyState
            title={t("steward.settings-kit.border-no-corners")}
            action={
              <Button type="button" variant="outline" disabled={corners.disabled} onClick={corners.onStart}>
                <PlusIcon aria-hidden />
                {t("steward.settings-kit.border-add-corners")}
              </Button>
            }
          />
        ) : (
          <div
            role="table"
            aria-label={corners.label}
            data-slot="corners-editor"
            className="flex min-w-0 flex-col text-body"
            onKeyDown={onTableKeyDown}
          >
            <div
              role="row"
              className="max-sm:sr-only border-b border-border pb-1.5 sm:grid sm:grid-cols-corners sm:items-center sm:gap-x-2"
            >
              <span role="columnheader" aria-label={t("steward.settings-kit.position")} />
              <span role="columnheader" className="truncate text-body font-medium text-muted-foreground">
                {xHeader}
              </span>
              <span role="columnheader" className="truncate text-body font-medium text-muted-foreground">
                {zHeader}
              </span>
              <span role="columnheader" aria-label={t("steward.settings-kit.row-actions")} />
            </div>

            {corners.rows.map((row, index) => {
              const meta = rowsMeta[index]
              const name = t("steward.game.corner", { index: index + 1 })
              const menuActions: RowMenuAction[] = [
                {
                  key: "move-up",
                  label: t("steward.game.move-up", { name }),
                  icon: <ArrowUpIcon aria-hidden />,
                  disabled: corners.disabled || index === 0,
                  onSelect: () => moveRow(index, index - 1),
                },
                {
                  key: "move-down",
                  label: t("steward.game.move-down", { name }),
                  icon: <ArrowDownIcon aria-hidden />,
                  disabled: corners.disabled || index === corners.rows.length - 1,
                  onSelect: () => moveRow(index, index + 1),
                },
                {
                  key: "duplicate",
                  label: t("steward.settings-kit.duplicate", { name }),
                  icon: <CopyIcon aria-hidden />,
                  disabled: corners.disabled,
                  onSelect: () => duplicateRow(index),
                },
                ...(corners.rows.length > 3
                  ? [
                      {
                        key: "remove",
                        label: t("steward.form.remove-named", { name }),
                        icon: <TrashIcon aria-hidden />,
                        disabled: corners.disabled,
                        destructive: true,
                        onSelect: () => removeRow(index),
                      },
                    ]
                  : []),
              ]

              const axisCell = (axis: "x" | "z") => {
                const axisLabel = axis === "x" ? xHeader : zHeader
                const dirty = axis === "x" ? meta.xDirty : meta.zDirty
                const savedVal = axis === "x" ? meta.savedX : meta.savedZ
                const revertTip =
                  dirty && savedVal !== null
                    ? t("steward.settings-kit.corner-revert", {
                        index: index + 1,
                        axis: axis.toUpperCase(),
                        value: String(savedVal),
                      })
                    : null
                return (
                  <div key={axis} role="cell" data-cell={axis} className="min-w-0 max-sm:flex-1">
                    <label
                      htmlFor={corners.cornerId(index, axis)}
                      className="mb-1 block text-caption font-medium text-muted-foreground sm:sr-only"
                    >
                      {axisLabel}
                    </label>
                    <div className="flex min-w-0 items-center gap-1">
                      <div className="relative min-w-0 flex-1">
                        <NumberBox
                          id={corners.cornerId(index, axis)}
                          aria-label={t("steward.settings-kit.border-corner-axis", {
                            index: index + 1,
                            axis: axis.toUpperCase(),
                          })}
                          aria-invalid={corners.cornerError(index, axis) !== undefined}
                          value={row[axis]}
                          whole
                          disabled={corners.disabled}
                          className={cn(dirty && "pr-8")}
                          onChange={(value) => corners.onCornerChange(index, axis, value)}
                          onProblem={(problem) => corners.onCornerProblem(index, axis, problem)}
                        />
                        {dirty ? (
                          <span className="pointer-events-none absolute inset-y-0 right-2 flex items-center">
                            <DraftDot label={t("steward.settings-kit.unsaved-change")} />
                          </span>
                        ) : null}
                      </div>
                      {revertTip !== null && savedVal !== null && !corners.disabled ? (
                        <Hint tip={revertTip}>
                          <Button
                            type="button"
                            variant="ghost"
                            size="icon"
                            aria-label={revertTip}
                            className="shrink-0 tap-target"
                            onClick={() => corners.onCornerChange(index, axis, savedVal)}
                          >
                            <ArrowCounterClockwiseIcon aria-hidden />
                          </Button>
                        </Hint>
                      ) : null}
                    </div>
                  </div>
                )
              }

              return (
                <div
                  key={meta.key}
                  role="row"
                  data-row={index}
                  aria-selected={selected === undefined ? undefined : selected === index}
                  className={cn(
                    "flex flex-col gap-2 border-b border-border py-2 sm:grid sm:min-h-row sm:grid-cols-corners sm:items-center sm:gap-x-2 sm:gap-y-0 sm:py-1",
                    selected === index && "bg-control",
                    dragged !== null && dragged !== index && "transition-colors",
                  )}
                  onFocusCapture={() => onSelect(index)}
                  onDragOver={(event) => {
                    if (dragged !== null) event.preventDefault()
                  }}
                  onDrop={() => {
                    if (dragged !== null && dragged !== index) moveRow(dragged, index)
                    setDragged(null)
                  }}
                >
                  <div
                    role="cell"
                    draggable={!corners.disabled}
                    onDragStart={() => setDragged(index)}
                    onDragEnd={() => setDragged(null)}
                    className="flex items-center justify-between gap-1 sm:justify-center"
                  >
                    <span className="inline-flex cursor-grab items-center gap-1 text-caption text-muted-foreground tnum select-none">
                      <span>#{index + 1}</span>
                      {meta.isNew ? (
                        <DraftDot label={t("steward.settings-kit.corner-new", { index: index + 1 })} />
                      ) : null}
                    </span>
                    {meta.isMoved && meta.savedIndex !== null ? (
                      <Hint tip={t("steward.settings-kit.corner-was", { index: meta.savedIndex + 1 })}>
                        <Badge variant="outline" className="px-1 py-0 text-badge font-normal text-muted-foreground">
                          {t("steward.settings-kit.corner-moved")}
                        </Badge>
                      </Hint>
                    ) : null}
                  </div>
                  <div className="contents max-sm:flex max-sm:items-end max-sm:gap-2">
                    {axisCell("x")}
                    {axisCell("z")}
                  </div>
                  <div role="cell" className="flex items-center justify-end">
                    <RowActions
                      label={t("steward.settings-kit.row-actions")}
                      disabled={corners.disabled}
                      actions={menuActions}
                    />
                  </div>
                </div>
              )
            })}
          </div>
        )}

        {removedCorners.length > 0 && !corners.disabled ? (
          <div className="flex flex-col gap-1 border-t border-border pt-2">
            {removedCorners.map((removed) => {
              const label = t("steward.settings-kit.corner-restore", { index: removed.index + 1 })
              return (
                <div
                  key={removed.key}
                  className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border px-2.5 py-1.5 text-caption text-muted-foreground"
                >
                  <span className="inline-flex items-center gap-2 tnum">
                    <span>#{removed.index + 1}</span>
                    <span>X {removed.x}</span>
                    <span>Z {removed.z}</span>
                  </span>
                  <Button
                    type="button"
                    variant="ghost"
                    onClick={() => {
                      const { nextState, nextRows, insertedAt } = restoreCorner(active, corners.rows, removed)
                      updateBaseline(nextState)
                      corners.onChange(nextRows)
                      onSelect(insertedAt)
                    }}
                  >
                    <ArrowCounterClockwiseIcon aria-hidden />
                    {label}
                  </Button>
                </div>
              )
            })}
          </div>
        ) : null}

        {corners.rows.length > 0 ? (
          <Button
            type="button"
            variant="outline"
            className="self-start"
            disabled={corners.disabled}
            onClick={addCorner}
          >
            <PlusIcon aria-hidden />
            {t("steward.settings.add")}
          </Button>
        ) : null}
      </div>
    </Field>
  )
}
