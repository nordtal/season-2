import { PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useQueryClient } from "@tanstack/react-query"
import { useEffect, useEffectEvent, useRef, useState } from "react"
import { toast } from "sonner"

import { captureModeKey, newProtocolId } from "@/components/steward/game-groups/border-editor-model"
import {
  CaptureBlockedNote,
  CaptureSessionControls,
  CaptureStartButton,
  captureBlockedBy,
  useCaptureReadiness,
} from "@/components/steward/game-groups/in-game-capture"
import { NumberSetting, SelectSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { ListInspector } from "@/components/steward/settings-kit/list-inspector"
import { useListKeys } from "@/components/steward/settings-kit/list-keys"
import { BLOCK, LocationSummaryRow, locationOf, settingLocation } from "@/components/steward/settings-kit/location"
import { useSelectedRecordAtFocus } from "@/components/steward/settings-kit/record-focus"
import { Hint } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { api, type CommandAsked, type CommandRun, type SpawnExceptionBlock } from "@/lib/api"
import { notify } from "@/lib/notify"
import { askUntilDone, finalRun, RunNotDone } from "@/lib/queries-commands"
import { keys } from "@/lib/query-keys"
import { fieldId } from "@/lib/setting-groups"
import { t } from "@/lib/texts"
import type { SettingGroupState } from "@/lib/use-setting-group"

export type ExceptionRow = SettingGroupState<"smp/spawn-exceptions">["values"]["entries"][number]

export function exceptionPosKey(world: string, x: number, y: number, z: number): string {
  return `${world}:${x},${y},${z}`
}

function isSpawnExceptionBlock(value: unknown): value is SpawnExceptionBlock {
  return (
    typeof value === "object" &&
    value !== null &&
    "world" in value &&
    typeof value.world === "string" &&
    "x" in value &&
    typeof value.x === "number" &&
    "y" in value &&
    typeof value.y === "number" &&
    "z" in value &&
    typeof value.z === "number" &&
    "kind" in value &&
    (value.kind === "DOOR" || value.kind === "TRAPDOOR") &&
    "facing" in value &&
    (value.facing === "NORTH" || value.facing === "SOUTH" || value.facing === "EAST" || value.facing === "WEST") &&
    "defaultOpen" in value &&
    typeof value.defaultOpen === "boolean"
  )
}

type SpawnExceptionProtocolAnswer = {
  status: string | null
  draftId: string | null
  revision: number
  entries: SpawnExceptionBlock[]
  activeMode: string | null
}

function parseExceptionAnswer(run: CommandRun): SpawnExceptionProtocolAnswer | undefined {
  const raw = run.answer
  if (!raw || typeof raw !== "object") return undefined
  const status = typeof raw.status === "string" ? raw.status : null
  const draftId = typeof raw.draftId === "string" && raw.draftId.length > 0 ? raw.draftId : null
  const revision = typeof raw.revision === "number" && Number.isFinite(raw.revision) ? raw.revision : 1
  const entries = Array.isArray(raw.entries) && raw.entries.every(isSpawnExceptionBlock) ? raw.entries : []
  const activeMode = typeof raw.activeMode === "string" ? raw.activeMode : null
  if (status === null && !Array.isArray(raw.entries)) return undefined
  return { status, draftId, revision, entries, activeMode }
}

function toFacing(value: string): SpawnExceptionBlock["facing"] {
  if (value === "SOUTH" || value === "EAST" || value === "WEST") return value
  return "NORTH"
}

function blocksFromRows(rows: readonly ExceptionRow[]): SpawnExceptionBlock[] {
  return rows.map((entry) => ({
    world: entry.world,
    x: entry.x,
    y: entry.y,
    z: entry.z,
    kind: entry.kind === "TRAPDOOR" ? "TRAPDOOR" : "DOOR",
    facing: toFacing(entry.facing),
    defaultOpen: entry["default-state"] === "OPEN",
  }))
}

/** Merges captured blocks with existing rows, keeping labels, reset settings and icon side. */
export function mergeCapturedExceptions(
  existing: readonly ExceptionRow[],
  captured: readonly SpawnExceptionBlock[],
): ExceptionRow[] {
  const byPos = new Map(existing.map((entry) => [exceptionPosKey(entry.world, entry.x, entry.y, entry.z), entry]))
  return captured.map((block): ExceptionRow => {
    const prior = byPos.get(exceptionPosKey(block.world, block.x, block.y, block.z))
    if (prior !== undefined) {
      return {
        ...prior,
        kind: block.kind,
        facing: block.facing,
      }
    }
    return {
      world: block.world,
      x: block.x,
      y: block.y,
      z: block.z,
      label: "",
      kind: block.kind,
      facing: block.facing,
      "default-state": block.defaultOpen ? "OPEN" : "CLOSED",
      "reset-mode": "STAY",
      "reset-minutes": 0,
      "reset-seconds": 0,
      "icon-side": "BOTH",
    }
  })
}

/** Returns the human-readable labels for FRONT and BACK icon sides in the block's default state. */
export function iconSideLabels(kind: string, facing: string, defaultState: string): { front: string; back: string } {
  const defaultOpen = defaultState === "OPEN"
  const northSouthFacing = facing === "NORTH" || facing === "SOUTH"
  if (kind === "TRAPDOOR") {
    if (!defaultOpen) {
      return { front: t("steward.game.side-top"), back: t("steward.game.side-bottom") }
    }
    return northSouthFacing
      ? { front: t("steward.game.side-north"), back: t("steward.game.side-south") }
      : { front: t("steward.game.side-east"), back: t("steward.game.side-west") }
  }
  const northSouthDefault = defaultOpen !== northSouthFacing
  return northSouthDefault
    ? { front: t("steward.game.side-north"), back: t("steward.game.side-south") }
    : { front: t("steward.game.side-east"), back: t("steward.game.side-west") }
}

async function ask(client: ReturnType<typeof useQueryClient>, path: string, body: unknown): Promise<CommandRun> {
  const asked = await api<CommandAsked>(path, { method: "POST", body })
  return finalRun(client, asked.id)
}

/** Spawn door and trapdoor exceptions editor with ID-bound in-game capture and applied-areas gating. */
export function SpawnExceptions({
  exceptions,
  protectedAreasDirty,
  protectedAreasReloadFailed = false,
  areaDraftOpen,
  selected: controlledSelected,
  onSelect: onSelectControlled,
  onCaptureStateChange,
}: {
  exceptions: SettingGroupState<"smp/spawn-exceptions">
  protectedAreasDirty: boolean
  /** True when the last save of `smp/spawn` failed to reload on SMP (`document.problem` is set). */
  protectedAreasReloadFailed?: boolean
  areaDraftOpen: boolean
  selected: number | null
  onSelect: (index: number | null) => void
  onCaptureStateChange: (active: boolean, previewBlocks: SpawnExceptionBlock[]) => void
}) {
  const client = useQueryClient()
  const rows = exceptions.get("entries")
  const rawSaved = exceptions.savedValue("entries")
  const savedRows = Array.isArray(rawSaved) ? rawSaved : []
  const rowKeys = useListKeys(rows, savedRows, exceptions.document?.revision, exceptions.fieldState("entries").changed)
  useSelectedRecordAtFocus(exceptions.id, "entries", onSelectControlled)
  const selected =
    controlledSelected !== null && controlledSelected < rows.length ? controlledSelected : rows.length > 0 ? 0 : null
  const locked = exceptions.environmentOverridden("entries")
  const baseDisabled = !exceptions.writable || locked
  const current = selected === null ? undefined : rows[selected]
  const at = (key: string): `${string}.${number}.${string}` => `entries.${selected ?? 0}.${key}`

  const readiness = useCaptureReadiness()
  const [captureDraftId, setCaptureDraftId] = useState<string | null>(null)
  const captureDraftRef = useRef<string | null>(null)
  useEffect(() => {
    captureDraftRef.current = captureDraftId
  }, [captureDraftId])
  const [pendingClose, setPendingClose] = useState<{ draftId: string; opId: string; revision: number } | null>(null)
  const [areasChanged, setAreasChanged] = useState(false)
  const [pending, setPending] = useState<"start" | "save" | "discard" | null>(null)
  const [captureNotice, setCaptureNotice] = useState<{
    tone: "warning" | "error"
    text: string
    retry?: () => void
  } | null>(null)
  const probed = useRef(false)

  const capturing = captureDraftId !== null

  const syncDraft = useEffectEvent(async () => {
    const requestedDraftId = captureDraftRef.current
    try {
      const done = await ask(
        client,
        "/api/smp/spawn-exceptions-draft",
        requestedDraftId && requestedDraftId !== "legacy"
          ? { step: "READ", draftId: requestedDraftId }
          : { step: "READ" },
      )
      if (done.status === "DONE") {
        const answer = parseExceptionAnswer(done)
        if (answer?.status === "none" || answer?.status === "gone" || answer?.status === "closed") {
          if (requestedDraftId !== captureDraftRef.current) return
          const hadCapture = requestedDraftId !== null
          setCaptureDraftId(null)
          setPendingClose(null)
          setAreasChanged(false)
          onCaptureStateChange(false, [])
          if (hadCapture && !pendingClose) {
            setCaptureNotice({ tone: "warning", text: t("steward.game.game-draft-ended") })
          }
          return
        }
        if (answer?.status === "areas-changed") {
          setCaptureDraftId(answer.draftId ?? captureDraftId ?? "legacy")
          setAreasChanged(true)
          onCaptureStateChange(true, answer.entries)
          setCaptureNotice({ tone: "warning", text: t("steward.game.spawn-exceptions-areas-changed") })
          return
        }
        if (answer && (answer.status === "ok" || answer.status === null)) {
          // Probe only highlights capture-local blocks on the map; never writes page draft until Apply.
          setCaptureDraftId(answer.draftId ?? "legacy")
          setAreasChanged(false)
          onCaptureStateChange(true, answer.entries)
        }
      } else if (done.status === "REFUSED" && done.reason === "NO_SPAWN_EXCEPTION_DRAFT") {
        const hadCapture = captureDraftId !== null
        setCaptureDraftId(null)
        setPendingClose(null)
        setAreasChanged(false)
        onCaptureStateChange(false, [])
        if (hadCapture && !pendingClose) {
          setCaptureNotice({ tone: "warning", text: t("steward.game.game-draft-ended") })
        }
      }
    } catch {
      // Silent background probe leaves current state untouched on transient errors.
    }
  })

  useEffect(() => {
    if (baseDisabled || readiness.data?.taker !== "READY" || probed.current) return
    probed.current = true
    void syncDraft()
  }, [baseDisabled, readiness.data?.taker])

  useEffect(() => {
    if (!capturing || baseDisabled) return undefined
    const onFocus = () => void syncDraft()
    window.addEventListener("focus", onFocus)
    return () => window.removeEventListener("focus", onFocus)
  }, [capturing, baseDisabled])

  const runCapture = async (
    action: "start" | "save" | "discard",
    path: string,
    body: unknown,
  ): Promise<CommandRun | undefined> => {
    setPending(action)
    try {
      return await askUntilDone(client, path, body)
    } catch (error) {
      if (error instanceof RunNotDone) {
        if (error.run.status === "REFUSED" && error.run.reason === "NO_SPAWN_EXCEPTION_DRAFT") {
          setCaptureDraftId(null)
          onCaptureStateChange(false, [])
        }
        void client.invalidateQueries({ queryKey: keys.captureReadiness })
        const description =
          action === "start" && error.run.status === "EXPIRED"
            ? t("steward.game.spawn-exceptions-capture-timeout")
            : error.message
        toast.error(t("steward.game.spawn-exceptions-capture-failed"), { description })
      } else {
        notify.failed(error, t("steward.game.spawn-exceptions-capture-failed"))
      }
    } finally {
      setPending(null)
    }
    return undefined
  }

  const startCapture = async () => {
    if (protectedAreasDirty || areaDraftOpen) return
    setCaptureNotice(null)
    setAreasChanged(false)
    const done = await runCapture("start", "/api/smp/spawn-exceptions-editor", {
      entries: blocksFromRows(rows),
      requestId: newProtocolId(),
    })
    if (!done) return
    const answer = parseExceptionAnswer(done)
    if (answer?.status === "not-applied") {
      setCaptureNotice({
        tone: protectedAreasReloadFailed ? "error" : "warning",
        text: protectedAreasReloadFailed
          ? t("steward.game.spawn-exceptions-reload-failed")
          : t("steward.game.spawn-exceptions-not-applied"),
        retry: () => void startCapture(),
      })
      return
    }
    if (answer?.status === "capture-active") {
      setCaptureNotice({
        tone: "warning",
        text: t("steward.game.game-draft-busy", {
          mode: t("steward.game.capture-mode", { mode: captureModeKey(answer.activeMode) }),
        }),
      })
      return
    }
    if (answer && (answer.status === "ok" || answer.status === null)) {
      setCaptureDraftId(answer.draftId ?? "legacy")
      setPendingClose(null)
      onCaptureStateChange(true, answer.entries)
    }
  }

  const retryPendingClose = async (close: { draftId: string; opId: string; revision: number }) => {
    setCaptureNotice(null)
    const closed = await runCapture("save", "/api/smp/spawn-exceptions-draft", {
      step: "CLOSE",
      draftId: close.draftId === "legacy" ? undefined : close.draftId,
      opId: close.opId,
      expectedRevision: close.revision,
    })
    const closeAnswer = closed ? parseExceptionAnswer(closed) : undefined
    if (
      closed &&
      (closeAnswer?.status === "ok" ||
        closeAnswer?.status === "closed" ||
        closeAnswer?.status === "gone" ||
        closeAnswer?.status === null)
    ) {
      setPendingClose(null)
      setCaptureDraftId(null)
      setAreasChanged(false)
      onCaptureStateChange(false, [])
      toast.info(t("steward.game.game-draft-applied"))
      return
    }
    setCaptureNotice({
      tone: "warning",
      text: t("steward.game.game-draft-still-open"),
      retry: () => void retryPendingClose(close),
    })
  }

  const doneCapture = async () => {
    if (!captureDraftId || areasChanged) return
    setCaptureNotice(null)
    const read = await runCapture("save", "/api/smp/spawn-exceptions-draft", {
      step: "READ",
      draftId: captureDraftId === "legacy" ? undefined : captureDraftId,
    })
    const answer = read ? parseExceptionAnswer(read) : undefined
    if (!answer) return
    if (answer.status === "areas-changed") {
      setAreasChanged(true)
      setCaptureNotice({
        tone: "warning",
        text: t("steward.game.spawn-exceptions-areas-changed"),
      })
      return
    }
    if (answer.status === "gone" || answer.status === "none" || answer.status === "closed") {
      setCaptureDraftId(null)
      setPendingClose(null)
      setAreasChanged(false)
      onCaptureStateChange(false, [])
      setCaptureNotice({ tone: "warning", text: t("steward.game.game-draft-ended") })
      return
    }
    const previous = structuredClone(rows)
    exceptions.write("entries", mergeCapturedExceptions(rows, answer.entries))
    const closeOpId = newProtocolId()
    const closed = await runCapture("save", "/api/smp/spawn-exceptions-draft", {
      step: "CLOSE",
      draftId: captureDraftId === "legacy" ? undefined : captureDraftId,
      opId: closeOpId,
      expectedRevision: answer.revision,
    })
    const closeAnswer = closed ? parseExceptionAnswer(closed) : undefined
    if (closeAnswer?.status === "changed") {
      exceptions.write("entries", previous)
      onCaptureStateChange(true, closeAnswer.entries)
      setCaptureNotice({ tone: "warning", text: t("steward.game.game-draft-changed") })
      return
    }
    if (
      closed &&
      (closeAnswer?.status === "ok" ||
        closeAnswer?.status === "closed" ||
        closeAnswer?.status === "gone" ||
        closeAnswer?.status === null)
    ) {
      setPendingClose(null)
      setCaptureDraftId(null)
      setAreasChanged(false)
      onCaptureStateChange(false, [])
      toast.info(t("steward.game.game-draft-applied"))
      return
    }
    const pendingRetry = { draftId: captureDraftId, opId: closeOpId, revision: answer.revision }
    setPendingClose(pendingRetry)
    setCaptureNotice({
      tone: "warning",
      text: t("steward.game.game-draft-still-open"),
      retry: () => void retryPendingClose(pendingRetry),
    })
  }

  const cancelCapture = async () => {
    setCaptureNotice(null)
    const closed = await runCapture("discard", "/api/smp/spawn-exceptions-draft", {
      step: "CLOSE",
      draftId: captureDraftId && captureDraftId !== "legacy" ? captureDraftId : undefined,
      opId: newProtocolId(),
    })
    if (closed) {
      setPendingClose(null)
      setCaptureDraftId(null)
      setAreasChanged(false)
      onCaptureStateChange(false, [])
    }
  }

  const blocked = captureBlockedBy(readiness.data)
  const rowDisabled = baseDisabled || capturing
  const startBlockedReason = protectedAreasDirty
    ? t("steward.game.spawn-exceptions-save-areas-first")
    : areaDraftOpen
      ? t("steward.game.game-draft-busy", {
          mode: t("steward.game.capture-mode", { mode: "area-editor" }),
        })
      : null
  const captureOff = baseDisabled || pending !== null || blocked !== null

  const add = () => {
    rowKeys.onAppend()
    exceptions.write("entries", [...rows, exceptions.node("entries").defaults ?? {}])
    onSelectControlled(rows.length)
  }

  const sides = current ? iconSideLabels(current.kind, current.facing, current["default-state"]) : null
  const iconSidePath = at("icon-side")

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-col gap-2">
        <div className="grid grid-cols-1 items-start">
          <div className={`col-start-1 row-start-1 ${capturing ? "invisible" : ""}`} aria-hidden={capturing}>
            <div className="flex flex-wrap items-center gap-2">
              <CaptureStartButton
                label={
                  pending === "start" ? t("steward.game.starting-capture") : t("steward.game.select-spawn-exceptions")
                }
                disabled={captureOff || startBlockedReason !== null}
                busy={pending === "start"}
                onStart={() => void startCapture()}
              />
              {startBlockedReason !== null && blocked === null && !baseDisabled ? (
                <span className="text-caption text-muted-foreground">{startBlockedReason}</span>
              ) : null}
            </div>
          </div>
          <div className={`col-start-1 row-start-1 ${capturing ? "" : "invisible"}`} aria-hidden={!capturing}>
            {pendingClose ? (
              <div className="flex flex-wrap items-center gap-2">
                <Button
                  type="button"
                  variant="secondary"
                  disabled={captureOff}
                  onClick={() => void retryPendingClose(pendingClose)}
                >
                  {t("steward.game.close-game-draft")}
                </Button>
              </div>
            ) : areasChanged ? (
              <div className="flex flex-wrap items-center gap-2">
                <Button type="button" variant="secondary" disabled={captureOff} onClick={() => void cancelCapture()}>
                  {t("steward.game.discard-capture")}
                </Button>
              </div>
            ) : (
              <CaptureSessionControls
                notice={t("steward.game.selecting-spawn-exceptions")}
                disabled={captureOff}
                busyAction={pending === "save" ? "done" : pending === "discard" ? "cancel" : null}
                cancelLabel={t("steward.game.discard-capture")}
                doneLabel={t("steward.game.apply-to-draft")}
                onCancel={() => void cancelCapture()}
                onDone={() => void doneCapture()}
              />
            )}
          </div>
        </div>
        {capturing ? (
          <p className="text-caption text-muted-foreground">{t("steward.game.spawn-exceptions-locked")}</p>
        ) : null}
        {captureNotice ? (
          <div
            role={captureNotice.tone === "error" ? "alert" : "status"}
            className={
              captureNotice.tone === "error"
                ? "flex flex-wrap items-center gap-2 text-caption text-destructive-text"
                : "flex flex-wrap items-center gap-2 text-caption text-warning"
            }
          >
            <TERM_ICON.warning aria-hidden className="size-3 shrink-0" />
            <span>{captureNotice.text}</span>
            {captureNotice.retry ? (
              <Button type="button" variant="ghost" className="h-6 px-2 text-caption" onClick={captureNotice.retry}>
                {t("steward.game.game-draft-retry")}
              </Button>
            ) : null}
          </div>
        ) : null}
        <CaptureBlockedNote blocked={blocked} disabled={baseDisabled} />
      </div>

      <ListInspector
        id={fieldId(exceptions.id, "entries")}
        label={exceptions.node("entries").label}
        rows={rows}
        rowKey={(_, index) => rowKeys.keyAt(index)}
        renderLabel={(entry) => (
          <span className="flex min-w-0 items-center gap-2">
            <Badge variant="secondary" className="shrink-0">
              {entry.kind === "TRAPDOOR" ? t("steward.game.trapdoor") : t("steward.game.door")}
            </Badge>
            <span className="truncate">{entry.label || `${entry.x}, ${entry.y}, ${entry.z}`}</span>
          </span>
        )}
        renderDetail={(entry) => (
          <span className="tnum">
            {entry.world} {entry.x} {entry.y} {entry.z}
          </span>
        )}
        selected={selected}
        onSelect={onSelectControlled}
        empty={t("steward.game.no-spawn-exceptions")}
        actions={
          <Button type="button" variant="outline" disabled={rowDisabled} onClick={add}>
            <PlusIcon aria-hidden />
            {t("steward.settings.add")}
          </Button>
        }
        inspectorTitle={selected === null ? "" : current?.label || t("steward.settings-kit.spawn-exception-fallback")}
        inspectorActions={
          selected === null ? null : (
            <Hint tip={t("steward.form.remove-named", { name: current?.label || String(selected + 1) })}>
              <Button
                type="button"
                variant="ghost"
                size="icon"
                disabled={rowDisabled}
                aria-label={t("steward.form.remove-named", { name: current?.label || String(selected + 1) })}
                onClick={() => {
                  rowKeys.onRemove(selected)
                  exceptions.write(
                    "entries",
                    rows.filter((_, index) => index !== selected),
                  )
                }}
              >
                <TrashIcon aria-hidden />
              </Button>
            </Hint>
          )
        }
      >
        <div className="grid grid-cols-1 gap-x-4 gap-y-3 @inspector-fields/inspector-fields:grid-cols-2">
          <TextSetting
            group={exceptions}
            path={at("label")}
            disabled={rowDisabled}
            placeholder={t("steward.game.label-placeholder")}
            width="full"
            className="@inspector-fields/inspector-fields:col-span-2"
          />
          {selected === null ? null : (
            <div className="@inspector-fields/inspector-fields:col-span-2">
              <LocationSummaryRow
                key={rowKeys.keyAt(selected)}
                flat
                name={current?.label || t("steward.settings-kit.spawn-exception-fallback")}
                shape={BLOCK}
                disabled={rowDisabled}
                {...settingLocation(exceptions, `entries.${selected}`, BLOCK, {
                  saved: locationOf(rowKeys.savedAt(selected)),
                  hasSavedOverride: true,
                })}
              />
            </div>
          )}
          <SelectSetting group={exceptions} path={at("kind")} disabled={rowDisabled} width="full" />
          <SelectSetting group={exceptions} path={at("facing")} disabled={rowDisabled} width="full" />
          <SelectSetting group={exceptions} path={at("default-state")} disabled={rowDisabled} width="full" />
          <SelectSetting group={exceptions} path={at("reset-mode")} disabled={rowDisabled} width="full" />
          {current?.["reset-mode"] === "AUTO_RESET" ? (
            <>
              <NumberSetting group={exceptions} path={at("reset-minutes")} disabled={rowDisabled} width="xs" />
              <NumberSetting group={exceptions} path={at("reset-seconds")} disabled={rowDisabled} width="xs" />
            </>
          ) : null}
          {sides ? (
            <SelectSetting
              group={exceptions}
              path={iconSidePath}
              disabled={rowDisabled}
              width="full"
              options={[
                { value: "BOTH", label: t("steward.game.side-both") },
                { value: "FRONT", label: sides.front },
                { value: "BACK", label: sides.back },
                { value: "NONE", label: t("steward.game.side-none") },
              ]}
            />
          ) : null}
        </div>
      </ListInspector>
    </div>
  )
}
