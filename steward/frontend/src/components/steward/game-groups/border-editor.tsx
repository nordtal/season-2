import { PlusIcon, SpinnerIcon } from "@/components/ui/icons"
import { useQueryClient } from "@tanstack/react-query"
import { use, useCallback, useEffect, useRef, useState, type FormEvent } from "react"
import { toast } from "sonner"

import {
  AreaEditorDialogs,
  describeProtocolError,
  ForeignDraftBanner,
  LiveDraftShapeList,
  PendingCloseBanner,
  formatAreaProblem,
  livePlayerMarker,
} from "@/components/steward/game-groups/border-editor-dialogs"
import {
  areaSeedFingerprint,
  EDGE_MARGIN,
  edgeDistance,
  mergeInGameShapes,
  newProtocolId,
  parseAreaDraftAnswer,
  polygonSelfIntersects,
  readSeedRecord,
  shapesOf,
  validateAreaShape,
  writeSeedRecord,
  type AreaDraftSeedRecord,
  type AreaEditorPurpose,
  type AreaShape,
  type AreaShapeProblem,
  type LiveDraft,
  type LivePlayerPosition,
} from "@/components/steward/game-groups/border-editor-model"
import {
  CaptureBlockedNote,
  CaptureStartButton,
  captureBlockedBy,
  useCaptureReadiness,
} from "@/components/steward/game-groups/in-game-capture"
import { TopicJumpContext } from "@/components/steward/settings-kit/workspace"
import { Hint, StatusBadge } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { WorldIcon } from "@/components/steward/world-icon"
import { Button } from "@/components/ui/button"
import { api, type CommandAsked, type CommandRun } from "@/lib/api"
import { notify } from "@/lib/notify"
import { finalRun } from "@/lib/queries-commands"
import { keys } from "@/lib/query-keys"
import { message, t } from "@/lib/texts"

/** Background polling interval while an in-game area draft is open, keeping Steward live within 2 seconds without focus. */
export const LIVE_POLL_INTERVAL_MS = 1000

export {
  areaSeedFingerprint,
  EDGE_MARGIN,
  edgeDistance,
  formatAreaProblem,
  livePlayerMarker,
  mergeInGameShapes,
  parseAreaDraftAnswer,
  polygonSelfIntersects,
  readSeedRecord,
  shapesOf,
  validateAreaShape,
  writeSeedRecord,
  type AreaDraftSeedRecord,
  type AreaEditorPurpose,
  type AreaShape,
  type AreaShapeProblem,
  type LiveDraft,
  type LivePlayerPosition,
}

async function ask(client: ReturnType<typeof useQueryClient>, path: string, body: unknown): Promise<CommandRun> {
  const asked = await api<CommandAsked>(path, { method: "POST", body })
  return finalRun(client, asked.id)
}

/**
 * ID-bound in-game area editor controls for Border, Spawn and Duels.
 * Enforces tab ownership, seed-fingerprint locking, slot-preserving merge, and full failure recovery.
 */
export function AreaEditorPanel({
  purpose,
  world,
  shapesForWorld,
  slotsForWorld,
  heights,
  overworld = false,
  disabled,
  collectionLabel,
  hasUnsavedChanges = false,
  liveDraft,
  onDraftChange,
  onLockChange,
  onApply,
}: {
  purpose: AreaEditorPurpose
  world: string | undefined
  shapesForWorld: (world: string) => AreaShape[]
  /** Indices of `world`'s shapes in the full collection list, used for slot-preserving edit merge. */
  slotsForWorld?: (world: string) => number[]
  heights: boolean
  /** Whether the selected world is the overworld (enables map bounds and edge margin checks in live preview). */
  overworld?: boolean
  disabled: boolean
  /** Collection display name for Duels accessible labels and Hints (e.g. "Arenas"). */
  collectionLabel?: string
  /** Clears the post-Apply receipt once the page saves or discards. */
  hasUnsavedChanges?: boolean
  liveDraft: LiveDraft | null
  onDraftChange: (draft: LiveDraft | null) => void
  /** Reports which world's seeded areas are locked read-only by an open edit draft in this tab. */
  onLockChange?: (lockedWorld: string | null) => void
  /** Merges incoming shapes into the page draft. Returns an undo callback invoked if CLOSE refuses with `changed`. */
  onApply: (world: string, shapes: AreaShape[], mode: "edit" | "create", slots: number[] | undefined) => () => void
}) {
  const client = useQueryClient()
  const taker = useCaptureReadiness()
  const jumpToTopic = use(TopicJumpContext)

  const [busy, setBusy] = useState(false)
  const [seed, setSeed] = useState<AreaDraftSeedRecord | null>(() => {
    const stored = readSeedRecord()
    return stored && stored.purpose === purpose ? stored : null
  })
  const [notice, setNotice] = useState<{
    tone: "info" | "warning" | "error"
    text: string
    retry?: () => void
  } | null>(null)
  const [appliedReceipt, setAppliedReceipt] = useState(false)
  const [seedMismatch, setSeedMismatch] = useState(false)
  const [pendingClose, setPendingClose] = useState<{
    draftId: string
    opId: string
    revision: number
    world: string
  } | null>(null)
  const [nameDialogOpen, setNameDialogOpen] = useState(false)
  const [newName, setNewName] = useState("")
  const [dialogError, setDialogError] = useState<string | null>(null)
  const [confirmForeignClose, setConfirmForeignClose] = useState(false)

  const probed = useRef(false)
  const syncInFlight = useRef(false)
  const statusRef = useRef<HTMLDivElement>(null)
  const editButtonRef = useRef<HTMLButtonElement>(null)
  const newButtonRef = useRef<HTMLButtonElement>(null)
  const prevOwnedActive = useRef(false)

  const updateSeed = useCallback((next: AreaDraftSeedRecord | null) => {
    setSeed(next)
    writeSeedRecord(next)
  }, [])

  const isForeignPurpose = liveDraft !== null && liveDraft.purpose !== null && liveDraft.purpose !== purpose
  const isUnidentified = liveDraft !== null && liveDraft.draftId === null
  const isOtherTab =
    liveDraft !== null &&
    liveDraft.draftId !== null &&
    !isForeignPurpose &&
    (seed === null || seed.draftId !== liveDraft.draftId)
  const isOwnedActive =
    liveDraft !== null && liveDraft.draftId !== null && !isForeignPurpose && !isOtherTab && pendingClose === null
  const showAppliedReceipt = appliedReceipt && hasUnsavedChanges

  useEffect(() => {
    onLockChange?.(isOwnedActive && seed?.mode === "edit" ? seed.world : null)
  }, [isOwnedActive, seed?.mode, seed?.world, onLockChange])

  useEffect(() => {
    if (isOwnedActive && !prevOwnedActive.current) {
      statusRef.current?.focus()
    } else if (!isOwnedActive && prevOwnedActive.current) {
      if (editButtonRef.current && !editButtonRef.current.disabled) editButtonRef.current.focus()
      else newButtonRef.current?.focus()
    }
    prevOwnedActive.current = isOwnedActive
  }, [isOwnedActive])

  const activeDraftId = liveDraft?.draftId ?? null

  const syncDraft = useCallback(async () => {
    if (syncInFlight.current) return
    syncInFlight.current = true
    try {
      const done = await ask(
        client,
        "/api/smp/area-draft",
        activeDraftId ? { step: "READ", draftId: activeDraftId } : { step: "READ" },
      )
      if (done.status === "DONE") {
        const answer = parseAreaDraftAnswer(done)
        if (answer?.status === "none" || answer?.status === "gone" || answer?.status === "closed") {
          const priorSeed = readSeedRecord()
          if (activeDraftId && priorSeed && priorSeed.draftId !== activeDraftId) return
          if (priorSeed && priorSeed.purpose === purpose) {
            updateSeed(null)
            if (!pendingClose) {
              setNotice({ tone: "warning", text: t("steward.game.game-draft-ended") })
            }
          }
          setPendingClose(null)
          setSeedMismatch(false)
          onDraftChange(null)
          return
        }
        if (answer?.world) {
          onDraftChange({
            draftId: answer.draftId,
            purpose: answer.purpose,
            mode: answer.mode,
            world: answer.world,
            revision: answer.revision,
            shapes: answer.shapes,
            player: answer.player,
          })
          return
        }
      } else if (done.status === "REFUSED" && done.reason === "NO_AREA_DRAFT") {
        const priorSeed = readSeedRecord()
        if (priorSeed && priorSeed.purpose === purpose) {
          updateSeed(null)
          if (!pendingClose) {
            setNotice({ tone: "warning", text: t("steward.game.game-draft-ended") })
          }
        }
        setPendingClose(null)
        setSeedMismatch(false)
        onDraftChange(null)
      }
    } catch {
      // Silent background probe leaves current state untouched on transient errors.
    } finally {
      syncInFlight.current = false
    }
  }, [activeDraftId, client, onDraftChange, pendingClose, purpose, updateSeed])

  useEffect(() => {
    if (disabled || taker.data?.taker !== "READY" || probed.current) return
    probed.current = true
    void syncDraft()
  }, [disabled, taker.data?.taker, syncDraft])

  const pollActive = liveDraft !== null && !disabled && !busy && pendingClose === null
  useEffect(() => {
    if (!pollActive) return undefined
    let cancelled = false
    let timer: ReturnType<typeof setTimeout> | null = null
    const schedule = () => {
      if (cancelled) return
      timer = setTimeout(() => {
        void syncDraft().finally(schedule)
      }, LIVE_POLL_INTERVAL_MS)
    }
    schedule()
    const onFocus = () => void syncDraft()
    window.addEventListener("focus", onFocus)
    return () => {
      cancelled = true
      if (timer !== null) clearTimeout(timer)
      window.removeEventListener("focus", onFocus)
    }
  }, [pollActive, syncDraft])

  const protocolError = (answer: Parameters<typeof describeProtocolError>[0], fallback?: string) =>
    describeProtocolError(answer, liveDraft?.world ?? world ?? "", fallback)

  const startEdit = async () => {
    if (world === undefined) return
    const shapes = shapesForWorld(world)
    if (shapes.length === 0) return
    const slots = slotsForWorld ? slotsForWorld(world) : shapes.map((_, i) => i)
    setBusy(true)
    setNotice(null)
    setSeedMismatch(false)
    setAppliedReceipt(false)
    try {
      const done = await ask(client, "/api/smp/area-editor", {
        world,
        heights,
        shapes,
        purpose,
        mode: "edit",
        requestId: newProtocolId(),
      })
      if (done.status !== "DONE") {
        void client.invalidateQueries({ queryKey: keys.captureReadiness })
        const text = done.result ? message(done.result) : t("steward.game.area-draft-failed")
        setNotice({ tone: "error", text })
        return
      }
      const answer = parseAreaDraftAnswer(done)
      if (!answer || (answer.status !== "ok" && answer.status !== null) || !answer.draftId || !answer.world) {
        setNotice({ tone: "error", text: protocolError(answer) })
        return
      }
      updateSeed({
        draftId: answer.draftId,
        purpose,
        mode: "edit",
        world: answer.world,
        seedFingerprint: areaSeedFingerprint(shapes),
        slots,
      })
      onDraftChange({
        draftId: answer.draftId,
        purpose,
        mode: "edit",
        world: answer.world,
        revision: answer.revision,
        shapes: answer.shapes,
        player: answer.player,
      })
    } catch (error) {
      notify.failed(error, t("steward.game.area-draft-failed"))
    } finally {
      setBusy(false)
    }
  }

  const addWithRetry = async (draftId: string, trimmedName: string, opId: string): Promise<CommandRun | null> => {
    const payload = { step: "ADD", name: trimmedName, draftId, opId }
    try {
      return await ask(client, "/api/smp/area-draft", payload)
    } catch {
      try {
        return await ask(client, "/api/smp/area-draft", payload)
      } catch (error) {
        notify.failed(error, t("steward.game.area-draft-failed"))
        return null
      }
    }
  }

  const submitNameDialog = async (event: FormEvent) => {
    event.preventDefault()
    const trimmed = newName.trim()
    if (!trimmed || world === undefined) return
    setBusy(true)
    setDialogError(null)
    setNotice(null)
    setSeedMismatch(false)
    setAppliedReceipt(false)
    try {
      let targetDraftId = isOwnedActive ? liveDraft.draftId : null
      let targetWorld = isOwnedActive ? liveDraft.world : world
      const openedEmptyCreateDraft = !targetDraftId
      if (!targetDraftId) {
        const opened = await ask(client, "/api/smp/area-editor", {
          world,
          heights,
          shapes: [],
          purpose,
          mode: "create",
          requestId: newProtocolId(),
        })
        if (opened.status !== "DONE") {
          void client.invalidateQueries({ queryKey: keys.captureReadiness })
          setDialogError(opened.result ? message(opened.result) : t("steward.game.area-draft-failed"))
          return
        }
        const openAnswer = parseAreaDraftAnswer(opened)
        if (
          !openAnswer ||
          (openAnswer.status !== "ok" && openAnswer.status !== null) ||
          !openAnswer.draftId ||
          !openAnswer.world
        ) {
          setDialogError(protocolError(openAnswer))
          return
        }
        targetDraftId = openAnswer.draftId
        targetWorld = openAnswer.world
        updateSeed({ draftId: targetDraftId, purpose, mode: "create", world: targetWorld })
        onDraftChange({
          draftId: targetDraftId,
          purpose,
          mode: "create",
          world: targetWorld,
          revision: openAnswer.revision,
          shapes: openAnswer.shapes,
          player: openAnswer.player,
        })
      }

      const addOpId = newProtocolId()
      const added = await addWithRetry(targetDraftId, trimmed, addOpId)
      if (!added) {
        setNameDialogOpen(false)
        setNotice({
          tone: "error",
          text: t("steward.game.area-draft-failed"),
          retry: () => {
            setNewName(trimmed)
            setNameDialogOpen(true)
          },
        })
        return
      }
      if (added.status !== "DONE") {
        setNameDialogOpen(false)
        setNotice({
          tone: "error",
          text: added.result ? message(added.result) : t("steward.game.area-draft-failed"),
        })
        return
      }
      const addAnswer = parseAreaDraftAnswer(added)
      if (addAnswer?.status === "wrong-world") {
        setNameDialogOpen(false)
        const playerWorld = addAnswer.playerWorld ?? ""
        const text = openedEmptyCreateDraft
          ? t("steward.game.game-draft-wrong-world", { playerWorld, world: targetWorld })
          : t("steward.game.game-draft-wrong-world-existing", { playerWorld, world: targetWorld })
        setNotice({
          tone: "warning",
          text,
          retry: () => {
            setNewName(trimmed)
            setNameDialogOpen(true)
          },
        })
        return
      }
      if (addAnswer?.status === "gone" || addAnswer?.status === "closed") {
        setNameDialogOpen(false)
        updateSeed(null)
        onDraftChange(null)
        setNotice({ tone: "warning", text: t("steward.game.game-draft-ended") })
        return
      }
      if (addAnswer && (addAnswer.status === "ok" || addAnswer.status === null) && addAnswer.world) {
        onDraftChange({
          draftId: addAnswer.draftId ?? targetDraftId,
          purpose: addAnswer.purpose ?? purpose,
          mode: addAnswer.mode,
          world: addAnswer.world,
          revision: addAnswer.revision,
          shapes: addAnswer.shapes,
          player: addAnswer.player,
        })
        setNewName("")
        setNameDialogOpen(false)
      } else {
        setDialogError(protocolError(addAnswer))
      }
    } catch (error) {
      setDialogError(error instanceof Error ? error.message : t("steward.game.area-draft-failed"))
    } finally {
      setBusy(false)
    }
  }

  const retryPendingClose = async (pending: { draftId: string; opId: string; revision: number; world: string }) => {
    setBusy(true)
    setNotice(null)
    try {
      const done = await ask(client, "/api/smp/area-draft", {
        step: "CLOSE",
        draftId: pending.draftId,
        opId: pending.opId,
        expectedRevision: pending.revision,
      })
      const answer = done.status === "DONE" ? parseAreaDraftAnswer(done) : undefined
      if (
        done.status === "DONE" &&
        (answer?.status === "ok" || answer?.status === "closed" || answer?.status === "gone" || answer?.status === null)
      ) {
        setPendingClose(null)
        updateSeed(null)
        onDraftChange(null)
        setAppliedReceipt(true)
        toast.info(t("steward.game.game-draft-applied"))
        return
      }
      setNotice({
        tone: "error",
        text: done.result ? message(done.result) : t("steward.game.area-draft-failed"),
        retry: () => void retryPendingClose(pending),
      })
    } catch (error) {
      notify.failed(error, t("steward.game.area-draft-failed"))
      setNotice({
        tone: "error",
        text: t("steward.game.area-draft-failed"),
        retry: () => void retryPendingClose(pending),
      })
    } finally {
      setBusy(false)
    }
  }

  const applyDraft = async () => {
    if (!isOwnedActive || !liveDraft?.draftId || !seed) return
    setBusy(true)
    setNotice(null)
    try {
      const read = await ask(client, "/api/smp/area-draft", { step: "READ", draftId: liveDraft.draftId })
      if (read.status !== "DONE") {
        setNotice({
          tone: "error",
          text: read.result ? message(read.result) : t("steward.game.game-draft-read-failed"),
          retry: () => void applyDraft(),
        })
        return
      }
      const answer = parseAreaDraftAnswer(read)
      if (answer?.status === "gone" || answer?.status === "none" || answer?.status === "closed") {
        updateSeed(null)
        setSeedMismatch(false)
        onDraftChange(null)
        setNotice({ tone: "warning", text: t("steward.game.game-draft-ended") })
        return
      }
      if (!answer || !answer.world) {
        setNotice({ tone: "error", text: t("steward.game.game-draft-read-failed"), retry: () => void applyDraft() })
        return
      }
      if (answer.draftId !== seed.draftId || answer.purpose !== seed.purpose || answer.world !== seed.world) {
        setSeedMismatch(true)
        setNotice({ tone: "error", text: t("steward.game.game-draft-seed-changed") })
        return
      }
      if (seed.mode === "edit") {
        const expectedCount = seed.slots?.length ?? 0
        if (answer.shapes.length < expectedCount) {
          setNotice({ tone: "error", text: t("steward.game.area-draft-failed") })
          return
        }
        const currentFingerprint = areaSeedFingerprint(shapesForWorld(seed.world))
        if (seed.seedFingerprint && currentFingerprint !== seed.seedFingerprint) {
          setSeedMismatch(true)
          setNotice({ tone: "error", text: t("steward.game.game-draft-seed-changed") })
          return
        }
      }

      const undo = onApply(answer.world, answer.shapes, seed.mode, seed.slots)
      const closeOpId = newProtocolId()
      try {
        const closed = await ask(client, "/api/smp/area-draft", {
          step: "CLOSE",
          draftId: liveDraft.draftId,
          opId: closeOpId,
          expectedRevision: answer.revision,
        })
        const closeAnswer = closed.status === "DONE" ? parseAreaDraftAnswer(closed) : undefined
        if (closed.status === "DONE" && closeAnswer?.status === "changed") {
          undo()
          onDraftChange({
            draftId: closeAnswer.draftId ?? liveDraft.draftId,
            purpose: closeAnswer.purpose ?? purpose,
            mode: closeAnswer.mode,
            world: closeAnswer.world ?? answer.world,
            revision: closeAnswer.revision,
            shapes: closeAnswer.shapes,
          })
          setNotice({ tone: "warning", text: t("steward.game.game-draft-changed") })
          return
        }
        if (
          closed.status === "DONE" &&
          (closeAnswer?.status === "ok" ||
            closeAnswer?.status === "closed" ||
            closeAnswer?.status === "gone" ||
            closeAnswer?.status === null)
        ) {
          updateSeed(null)
          onDraftChange(null)
          setAppliedReceipt(true)
          toast.info(t("steward.game.game-draft-applied"))
          return
        }
        const pending = { draftId: liveDraft.draftId, opId: closeOpId, revision: answer.revision, world: answer.world }
        setPendingClose(pending)
        setNotice({
          tone: "warning",
          text: closed.result ? message(closed.result) : t("steward.game.game-draft-still-open"),
          retry: () => void retryPendingClose(pending),
        })
      } catch {
        const pending = { draftId: liveDraft.draftId, opId: closeOpId, revision: answer.revision, world: answer.world }
        setPendingClose(pending)
        setNotice({
          tone: "warning",
          text: t("steward.game.game-draft-still-open"),
          retry: () => void retryPendingClose(pending),
        })
      }
    } catch (error) {
      notify.failed(error, t("steward.game.game-draft-read-failed"))
      setNotice({ tone: "error", text: t("steward.game.game-draft-read-failed"), retry: () => void applyDraft() })
    } finally {
      setBusy(false)
    }
  }

  const discardDraft = async () => {
    setBusy(true)
    setNotice(null)
    try {
      const done = await ask(client, "/api/smp/area-draft", {
        step: "CLOSE",
        draftId: liveDraft?.draftId ?? undefined,
        opId: newProtocolId(),
      })
      if (done.status === "DONE" || (done.status === "REFUSED" && done.reason === "NO_AREA_DRAFT")) {
        setPendingClose(null)
        setSeedMismatch(false)
        updateSeed(null)
        onDraftChange(null)
        setConfirmForeignClose(false)
        return
      }
      setNotice({
        tone: "error",
        text: done.result ? message(done.result) : t("steward.game.game-draft-close-failed"),
        retry: () => void discardDraft(),
      })
    } catch (error) {
      notify.failed(error, t("steward.game.game-draft-close-failed"))
      setNotice({ tone: "error", text: t("steward.game.game-draft-close-failed"), retry: () => void discardDraft() })
    } finally {
      setBusy(false)
    }
  }

  const blocked = captureBlockedBy(taker.data)
  const off = disabled || busy || blocked !== null
  const currentShapes = world !== undefined ? shapesForWorld(world) : []
  const noAreasInWorld = world !== undefined && currentShapes.length === 0
  const editAccessibleLabel = collectionLabel
    ? t("steward.game.edit-collection-in-game", { collection: collectionLabel })
    : t("steward.game.edit-areas")
  const newAccessibleLabel = collectionLabel
    ? t("steward.game.new-collection-area-in-game", { collection: collectionLabel })
    : t("steward.game.new-area-in-game")

  return (
    <section className="flex flex-col gap-2">
      {pendingClose ? (
        <PendingCloseBanner
          world={pendingClose.world}
          disabled={off}
          onRetryClose={() => void retryPendingClose(pendingClose)}
        />
      ) : isOwnedActive && liveDraft ? (
        <div className="flex flex-col gap-2 rounded-md border border-border bg-card p-3">
          <div
            ref={statusRef}
            role="status"
            aria-live="polite"
            tabIndex={-1}
            className="flex flex-wrap items-center justify-between gap-2 text-body outline-none"
          >
            <span className="flex flex-wrap items-center gap-1.5">
              <span>{t("steward.game.editing-areas")}</span>
              <WorldIcon world={liveDraft.world} />
              <span className="font-mono">{liveDraft.world}</span>
            </span>
            <StatusBadge tone="healthy">{t("steward.game.game-draft-live")}</StatusBadge>
          </div>
          {seed?.mode === "edit" ? (
            <p className="text-caption text-muted-foreground">{t("steward.game.game-draft-locked")}</p>
          ) : null}
          <LiveDraftShapeList shapes={liveDraft.shapes} heights={heights} overworld={overworld} />
          <div className="flex flex-wrap items-center gap-2">
            {!seedMismatch ? (
              <Button type="button" disabled={off} onClick={() => void applyDraft()}>
                {busy ? <SpinnerIcon className="animate-spin" aria-hidden /> : null}
                {t("steward.game.apply-to-draft")}
              </Button>
            ) : null}
            <Button type="button" variant="secondary" disabled={off} onClick={() => void discardDraft()}>
              {t("steward.game.discard-game-draft")}
            </Button>
            {!seedMismatch ? (
              <Button
                type="button"
                variant="ghost"
                disabled={off}
                onClick={() => {
                  setDialogError(null)
                  setNewName("")
                  setNameDialogOpen(true)
                }}
              >
                <PlusIcon aria-hidden />
                {t("steward.game.new-polygon")}
              </Button>
            ) : null}
          </div>
        </div>
      ) : isForeignPurpose && liveDraft && liveDraft.purpose ? (
        <ForeignDraftBanner
          kind="foreign-purpose"
          world={liveDraft.world}
          purpose={liveDraft.purpose}
          disabled={off}
          jumpToTopic={jumpToTopic}
          onRequestClose={() => setConfirmForeignClose(true)}
        />
      ) : (isOtherTab || isUnidentified) && liveDraft ? (
        <ForeignDraftBanner
          kind={isUnidentified ? "unidentified" : "other-tab"}
          world={liveDraft.world}
          disabled={off}
          onRequestClose={() => setConfirmForeignClose(true)}
        />
      ) : (
        <div className="flex flex-wrap items-center gap-2">
          <Hint tip={collectionLabel ? editAccessibleLabel : undefined}>
            <span>
              <CaptureStartButton
                ref={editButtonRef}
                label={t("steward.game.edit-areas")}
                ariaLabel={editAccessibleLabel}
                disabled={off || world === undefined || noAreasInWorld}
                busy={busy}
                onStart={() => void startEdit()}
              />
            </span>
          </Hint>
          <Hint tip={collectionLabel ? newAccessibleLabel : undefined}>
            <Button
              ref={newButtonRef}
              type="button"
              variant="outline"
              aria-label={newAccessibleLabel}
              className="max-sm:w-full"
              disabled={off || world === undefined}
              onClick={() => {
                setDialogError(null)
                setNewName("")
                setNameDialogOpen(true)
              }}
            >
              <PlusIcon aria-hidden />
              {t("steward.game.new-area-in-game")}
            </Button>
          </Hint>
          {noAreasInWorld && blocked === null && !disabled ? (
            <span className="text-caption text-muted-foreground">{t("steward.game.no-areas-in-world")}</span>
          ) : null}
        </div>
      )}

      {showAppliedReceipt ? (
        <p role="status" className="text-caption text-muted-foreground">
          {t("steward.game.game-draft-applied")}
        </p>
      ) : null}

      {notice ? (
        <div
          role={notice.tone === "error" ? "alert" : "status"}
          className={
            notice.tone === "error"
              ? "flex flex-wrap items-center gap-2 text-caption text-destructive-text"
              : notice.tone === "warning"
                ? "flex flex-wrap items-center gap-2 text-caption text-warning"
                : "flex flex-wrap items-center gap-2 text-caption text-muted-foreground"
          }
        >
          {notice.tone !== "info" ? <TERM_ICON.warning aria-hidden className="size-3 shrink-0" /> : null}
          <span>{notice.text}</span>
          {notice.retry ? (
            <Button type="button" variant="ghost" className="h-6 px-2 text-caption" onClick={notice.retry}>
              {t("steward.game.game-draft-retry")}
            </Button>
          ) : null}
        </div>
      ) : null}

      <CaptureBlockedNote blocked={blocked} disabled={disabled} />

      <AreaEditorDialogs
        purpose={purpose}
        nameDialogOpen={nameDialogOpen}
        onNameDialogOpenChange={setNameDialogOpen}
        newName={newName}
        onNewNameChange={setNewName}
        dialogError={dialogError}
        busy={busy}
        onSubmitName={(event) => void submitNameDialog(event)}
        confirmForeignClose={confirmForeignClose}
        onConfirmForeignCloseChange={setConfirmForeignClose}
        foreignWorld={liveDraft?.world ?? ""}
        onConfirmDiscard={() => void discardDraft()}
      />
    </section>
  )
}
