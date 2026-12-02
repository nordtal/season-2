import { ArrowLeftIcon } from "@/components/ui/icons"
import { useQueryClient } from "@tanstack/react-query"
import { Link, useLocation, useNavigate } from "@tanstack/react-router"
import { useCallback, useEffect, useMemo, useRef, useState } from "react"
import { toast } from "sonner"

import { api, ApiError, errorMessage, type CommandAsked, type Npc, type NpcView } from "@/lib/api"
import {
  type Language,
  LANGUAGES,
  type NodeSize,
  addStep,
  addStepAt,
  arranged,
  deleteStep,
  inReadingOrder,
  ordered,
  overlapping,
  placeStep,
  problemsOf,
  sameNpc,
  serverProblemsOf,
  setAnswerThen,
  setStart,
  setThen,
  stepNumbers,
  stepOf,
  warningsOf,
} from "@/lib/npc"
import { atMost, useTier } from "@/lib/viewport"
import { readNpcDraft, setNpcDraft, useNpcDraft } from "@/lib/npc-drafts"
import {
  everyNpcText,
  isCanvasShortcutTarget,
  isEditableElement,
  useNpcHistory,
  usePreviewOpen,
} from "@/lib/npc-history"
import { NPCS_PATH } from "@/lib/npc-paths"
import { finalRun } from "@/lib/queries-commands"
import { keys } from "@/lib/query-keys"
import { measureKey, useNpc, useNpcMeasurements, useNpcMenus, usePublishNpc, useRemoveNpc } from "@/lib/queries-npcs"
import { message, t } from "@/lib/texts"
import { useDebounced } from "@/lib/use-debounced"
import { cn } from "@/lib/utils"
import { registerKeyListener } from "@/lib/shortcuts"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { PageHead } from "@/components/steward/page-head"
import { type SourcePort, StepCanvas, type TooLong, parseEdgeId } from "@/components/steward/npc/graph"
import { NpcEditorWaiting } from "@/components/steward/npc/inspector-chrome"
import { NpcHeaderActions } from "@/components/steward/npc/header-actions"
import { requestsOf } from "@/components/steward/npc/preview"
import { dialogueFieldTarget } from "@/components/steward/npc/dialogue-words"
import { DialoguePlaythrough } from "@/components/steward/npc/playthrough"
import { displayDialogueWords, useDialogueWords } from "@/components/steward/npc/dialogue-words"
import type { IssueTarget } from "@/components/steward/npc/problems"
import { NpcSettings, useNpcPlaceInput } from "@/components/steward/npc/settings"
import { NarrowDialogueView } from "@/components/steward/npc/step-list"
import { InspectorEmpty, InspectorHeader, InspectorPreview, StepPanel } from "@/components/steward/npc/step-panel"
import { NpcVersions } from "@/components/steward/npc/versions"
import { QueryState } from "@/components/steward/query-state"
import { StatusBadge } from "@/components/steward/status"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { ScrollArea } from "@/components/ui/scroll-area"
import { TabsContent } from "@/components/ui/tabs"
import { useDraftScope } from "@/lib/draft-scope"
import { PageTabList, PageTabs, useRouteTab } from "@/components/steward/page-tabs"

/**
 * The editor of one NPC. Every change goes into a browser draft with undo history; Publish sends the whole draft
 * against the version it was read at, and a draft that equals what is published is no draft.
 */

type Tab = "dialogue" | "settings"

const NPC_TABS: readonly Tab[] = ["dialogue", "settings"]

/** How long typing rests before texts are measured again. */
const MEASURE_AFTER_MS = 250

/** The NPC's name as the page calls it: the English one, as Steward is English. */
export function npcTitle(npc: Npc): string {
  return npc.name.en.trim() || npc.name.de.trim() || t("steward.npcs.unnamed")
}

export function NpcEditor({ id }: { id: string }) {
  const search = useLocation({ select: (location) => location.searchStr })
  const query = useNpc(id)
  const draft = useNpcDraft(id)
  // An NPC that was never published answers 404 and lives in its draft alone, so a draft shows whatever the read says.
  const shown = draft ? { published: query.data } : query.data ? { published: query.data } : undefined
  return (
    <QueryState
      query={{
        data: shown,
        error: draft ? null : query.error,
        isPending: shown === undefined && query.isPending,
        fetchStatus: query.fetchStatus,
        refetch: () => void query.refetch(),
      }}
    >
      {(open) => {
        const npc = draft?.npc ?? open?.published?.npc
        return open === undefined || npc === undefined ? (
          <NpcEditorWaiting />
        ) : (
          <Editor
            key={id + search}
            linkedField={dialogueFieldTarget(search)}
            npc={npc}
            base={draft?.base ?? open.published?.version ?? 0}
            published={open.published}
            dirty={draft !== undefined}
          />
        )
      }}
    </QueryState>
  )
}

function Editor({
  npc,
  base,
  published,
  dirty,
  linkedField,
}: {
  npc: Npc
  /** The version the draft was read at, 0 for an NPC that was never published. */
  base: number
  published: NpcView | undefined
  dirty: boolean
  linkedField: ReturnType<typeof dialogueFieldTarget>
}) {
  const client = useQueryClient()
  const navigate = useNavigate()
  const tier = useTier()
  /** A tablet uses the narrow step list instead of a cramped canvas. */
  const isDesktop = !atMost(tier, "tablet")
  const [following, setFollowing] = useState(false)
  const menus = useNpcMenus()
  const publish = usePublishNpc()
  const remove = useRemoveNpc()
  const [tab, setTab] = useRouteTab(NPC_TABS, { fallback: linkedField?.tab ?? "dialogue" })
  const [picked, setPicked] = useState<string | null>(linkedField?.step ?? npc.dialogue.start)
  const [selectedEdge, setSelectedEdge] = useState<string | null>(null)
  const [mobileInspectorOpen, setMobileInspectorOpen] = useState(Boolean(linkedField?.step) && !isDesktop)
  const [previewPage, setPreviewPage] = useState(linkedField?.page ?? 0)
  const [previewOpen, togglePreview] = usePreviewOpen(isDesktop)
  const [language, setLanguage] = useState<Language>(linkedField?.language ?? "en")
  const [problemsOpen, setProblemsOpen] = useState(false)
  const [versions, setVersions] = useState(false)
  const [discardOpen, setDiscardOpen] = useState(false)
  const [conflict, setConflict] = useState(false)
  const [playing, setPlaying] = useState<string | null>(null)
  const [starting, setStarting] = useState(false)
  const [fitSignal, setFitSignal] = useState({ fitAll: false })
  const [panSignal, setPanSignal] = useState(0)
  const [measuredSizes, setMeasuredSizes] = useState<ReadonlyMap<string, NodeSize>>(() => new Map())
  const play = useRef<string | null>(null)
  const sending = useRef(false)
  // The canvas writes each card's measured size here, so a new or moved step is placed clear of the real cards.
  const [sizes] = useState(() => new Map<string, NodeSize>())
  const bumpSizes = useCallback(() => setMeasuredSizes(new Map(sizes)), [sizes])

  const { edit, applyEdit, undo, redo, clearHistory, canUndo, canRedo, npcRef } = useNpcHistory({
    npc,
    base,
    published,
    sending,
  })

  const placeInput = useNpcPlaceInput(npc.place, edit)
  const invalidCoordinates = placeInput.invalid.length > 0

  const selectedStep = picked === null ? undefined : stepOf(npc.dialogue, picked)
  const title = npcTitle(npc)

  const focusField = useCallback((selectorKey: string) => {
    requestAnimationFrame(() => {
      requestAnimationFrame(() => {
        const el = document.querySelector<HTMLElement>(`[data-focus-field="${CSS.escape(selectorKey)}"]`)
        el?.focus()
      })
    })
  }, [])

  const selectAndFocusStep = useCallback(
    (stepId: string, fieldKey?: string, pan = true) => {
      setPicked(stepId)
      setSelectedEdge(null)
      setPreviewPage(0)
      if (!isDesktop) setMobileInspectorOpen(true)
      if (pan) setPanSignal((n) => n + 1)
      if (fieldKey) focusField(fieldKey)
    },
    [focusField, isDesktop],
  )

  const targetField = linkedField?.field
  useEffect(() => {
    if (targetField) focusField(targetField)
  }, [targetField, focusField])

  const texts = useDebounced(
    useMemo(() => everyNpcText(npc), [npc]),
    MEASURE_AFTER_MS,
  )
  const measured = useNpcMeasurements(texts).data

  // Keep the previous too-long marks while new measurements arrive.
  const freshTooLong = useMemo(() => {
    const ids: string[] = []
    for (const each of npc.dialogue.steps) {
      let over = false
      for (const code of LANGUAGES) {
        for (const request of requestsOf(npc, each, code).slice(1)) {
          if (request.text === "") continue
          const measurement = measured?.get(measureKey(request))
          if (measurement === undefined) return undefined
          if (!measurement.fits) over = true
        }
      }
      if (over) ids.push(each.id)
    }
    return JSON.stringify(ids)
  }, [npc, measured])
  const [tooLongJson, setTooLongJson] = useState("[]")
  if (freshTooLong !== undefined && freshTooLong !== tooLongJson) setTooLongJson(freshTooLong)
  const tooLong = useMemo<TooLong>(() => {
    const parsed: unknown = JSON.parse(tooLongJson)
    return new Set(Array.isArray(parsed) ? parsed.filter((item): item is string => typeof item === "string") : [])
  }, [tooLongJson])

  const loadedMenus = menus.isSuccess ? menus.data : undefined
  const problems = useMemo(() => problemsOf(npc, measured, loadedMenus), [npc, measured, loadedMenus])
  const warnings = useMemo(() => warningsOf(npc, measured), [npc, measured])

  const handleDeleteStep = useCallback(
    (id: string) => {
      const current = npcRef.current
      if (current.dialogue.steps.length <= 1) return
      const beforeOrder = ordered(current.dialogue).map((entry) => entry.step.id)
      const deletedIndex = beforeOrder.indexOf(id)
      const fallbackId = deletedIndex > 0 ? beforeOrder[deletedIndex - 1] : (beforeOrder[1] ?? null)
      const deletedNumber = stepNumbers(current.dialogue).get(id) ?? 1
      const wasStart = current.dialogue.start === id
      edit((draft) => deleteStep(draft, id))
      setPicked((prev) => (prev === id ? fallbackId : prev))
      setSelectedEdge(null)
      setMobileInspectorOpen(false)
      setPreviewPage(0)
      toast(
        wasStart ? t("steward.npcs.step-deleted-start") : t("steward.npcs.step-deleted", { number: deletedNumber }),
        { action: { label: t("steward.npcs.undo"), onClick: () => undo() } },
      )
    },
    [edit, npcRef, undo],
  )

  const handleUnlinkEdge = useCallback(
    (edgeId: string) => {
      const parsed = parseEdgeId(edgeId)
      if (!parsed) return
      edit((draft) =>
        parsed.port === "then"
          ? setThen(draft, parsed.stepId, { to: "end" })
          : setAnswerThen(draft, parsed.stepId, parsed.port, { to: "end" }),
      )
      setSelectedEdge(null)
      toast(t("steward.npcs.link-removed"), { action: { label: t("steward.npcs.undo"), onClick: () => undo() } })
    },
    [edit, undo],
  )

  const handleLinkPort = useCallback(
    (sourceId: string, port: SourcePort, targetId: string) => {
      edit((draft) =>
        port === "then"
          ? setThen(draft, sourceId, { to: "step", step: targetId })
          : setAnswerThen(draft, sourceId, port, { to: "step", step: targetId }),
      )
    },
    [edit],
  )

  /** Adds a step where `place` puts it, links the port `from` names to it, and opens it. */
  const addAndOpen = useCallback(
    (place: (draft: Npc) => { npc: Npc; id: string }, from?: { sourceId: string; port: SourcePort }) => {
      let createdId = ""
      edit((draft) => {
        const added = place(overlapping(draft.dialogue, sizes) ? arranged(draft, sizes) : draft)
        createdId = added.id
        if (from === undefined) return added.npc
        const then = { to: "step", step: added.id } as const
        return from.port === "then"
          ? setThen(added.npc, from.sourceId, then)
          : setAnswerThen(added.npc, from.sourceId, from.port, then)
      })
      if (createdId) selectAndFocusStep(createdId, `step-text:${createdId}:0:en`, true)
    },
    [edit, selectAndFocusStep, sizes],
  )

  const handleAddLinked = useCallback(
    (sourceId: string, port: SourcePort) => addAndOpen((draft) => addStep(draft, sourceId, sizes), { sourceId, port }),
    [addAndOpen, sizes],
  )

  const handleAddStepToolbar = useCallback(
    () => addAndOpen((draft) => addStep(draft, picked ?? draft.dialogue.start, sizes)),
    [addAndOpen, picked, sizes],
  )

  const handleQuickNext = useCallback(() => {
    if (!selectedStep) return
    if (selectedStep.answers.length > 0) {
      const openIndex = selectedStep.answers.findIndex(
        (answer) => answer.next === undefined && answer.menu === undefined,
      )
      if (openIndex >= 0) handleAddLinked(selectedStep.id, openIndex)
      else handleAddStepToolbar()
      return
    }
    if (selectedStep.next === undefined && selectedStep.menu === undefined) {
      handleAddLinked(selectedStep.id, "then")
    } else {
      handleAddStepToolbar()
    }
  }, [handleAddLinked, handleAddStepToolbar, selectedStep])

  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (isEditableElement(event.target)) return
      const mod = event.metaKey || event.ctrlKey
      if (mod && event.key.toLowerCase() === "z") {
        event.preventDefault()
        if (event.shiftKey) redo()
        else undo()
        return
      }
      if (mod && event.key.toLowerCase() === "y") {
        event.preventDefault()
        redo()
        return
      }
      if (tab !== "dialogue") return
      if (!isCanvasShortcutTarget(event.target)) return
      if (event.key === "Escape") {
        if (event.defaultPrevented || problemsOpen || versions || conflict) return
        setPicked(null)
        setSelectedEdge(null)
        return
      }
      if (event.key === "Delete" || event.key === "Backspace") {
        if (selectedEdge) {
          event.preventDefault()
          handleUnlinkEdge(selectedEdge)
        } else if (picked && npcRef.current.dialogue.steps.length > 1) {
          const focusedNode =
            event.target instanceof Element ? event.target.closest<HTMLElement>(".react-flow__node") : null
          if (focusedNode && focusedNode.dataset.id !== picked) return
          event.preventDefault()
          handleDeleteStep(picked)
        }
        return
      }
      if (event.key === "Enter" && picked) {
        event.preventDefault()
        focusField(`step-text:${picked}:0:en`)
      }
    }
    return registerKeyListener("npc-editor", onKeyDown, [
      { id: "npc.undo", keys: "Mod+Z", label: t("steward.npcs.shortcut-undo"), scope: "Editor" },
      { id: "npc.redo", keys: "Mod+Shift+Z", label: t("steward.npcs.shortcut-redo"), scope: "Editor" },
      { id: "npc.redo-y", keys: "Mod+Y", label: t("steward.npcs.shortcut-redo"), scope: "Editor" },
      { id: "npc.deselect", keys: "Escape", label: t("steward.npcs.shortcut-deselect"), scope: "Editor" },
      { id: "npc.delete", keys: "Delete", label: t("steward.npcs.shortcut-delete"), scope: "Editor" },
      { id: "npc.delete-backspace", keys: "Backspace", label: t("steward.npcs.shortcut-delete"), scope: "Editor" },
      { id: "npc.edit-step", keys: "Enter", label: t("steward.npcs.shortcut-edit-step"), scope: "Editor" },
    ])
  }, [
    conflict,
    focusField,
    handleDeleteStep,
    handleUnlinkEdge,
    npcRef,
    picked,
    problemsOpen,
    redo,
    selectedEdge,
    tab,
    undo,
    versions,
  ])

  const handleSelectIssue = useCallback(
    (target: IssueTarget) => {
      if (target.kind === "problem") {
        const item = target.item
        if (item.problem === "name") {
          setTab("settings")
          focusField(`npc-name:${item.language}`)
          return
        }
        if (item.problem === "place") {
          setTab("settings")
          focusField("npc-place")
          return
        }
        setTab("dialogue")
        setPicked(item.step)
        setSelectedEdge(null)
        if (!isDesktop) setMobileInspectorOpen(true)
        setPanSignal((n) => n + 1)
        if (item.problem === "step-text" || item.problem === "step-tall") {
          setPreviewPage(item.page)
          focusField(`step-text:${item.step}:${item.page}:${item.language}`)
        } else if (item.problem === "answer-text") {
          focusField(`answer-text:${item.step}:${item.answer}:${item.language}`)
        } else if (item.problem === "answer-menu-unknown") {
          focusField(`answer-then:${item.step}:${item.answer}`)
        } else {
          focusField(`step-then:${item.step}`)
        }
        return
      }
      const item = target.item
      setTab("dialogue")
      setPicked(item.step)
      setSelectedEdge(null)
      if (!isDesktop) setMobileInspectorOpen(true)
      setPanSignal((n) => n + 1)
      if (item.warning === "step-wide") {
        setPreviewPage(item.page)
        focusField(`step-text:${item.step}:${item.page}:${item.language}`)
      } else if (item.warning === "answer-wide") {
        focusField(`answer-text:${item.step}:${item.answer}:${item.language}`)
      }
    },
    [focusField, isDesktop, setTab],
  )

  const send = (version: number) => {
    if (invalidCoordinates) return
    if (problems.length > 0) {
      setProblemsOpen(true)
      return
    }
    sending.current = true
    publish.mutateAsync({ npc, version }).then(
      (view) => {
        sending.current = false
        const held = readNpcDraft(npc.id)
        setNpcDraft(npc.id, held && !sameNpc(held.npc, npc) ? { npc: held.npc, base: view.version } : undefined)
        setConflict(false)
        toast.success(t("steward.npcs.published", { name: npcTitle(view.npc), version: view.version }))
      },
      (error: unknown) => {
        sending.current = false
        if (error instanceof ApiError && error.code === "NPC_CHANGED") {
          void client.invalidateQueries({ queryKey: keys.npcs }).then(() => {
            const read = client.getQueryState(keys.npc(npc.id))?.error
            if (read instanceof ApiError && read.status === 404) toast.error(t("steward.answer.no-npc"))
            else setConflict(true)
          })
        } else {
          const messages = serverProblemsOf(error)
          toast.error(t("steward.npcs.not-published-yet"), {
            description: messages.length > 1 ? messages.join("\n") : errorMessage(error),
          })
        }
      },
    )
  }

  const ended = (id: string) => {
    if (play.current !== id) return false
    play.current = null
    setPlaying(null)
    return true
  }

  const startPlaying = async () => {
    if (problems.length > 0) {
      setProblemsOpen(true)
      return
    }
    setStarting(true)
    try {
      const asked = await api<CommandAsked>("/api/npc-preview", { method: "POST", body: { npc, language } })
      setStarting(false)
      play.current = asked.id
      setPlaying(asked.id)
      const run = await finalRun(client, asked.id)
      if (!ended(asked.id) || run.status === "DONE" || run.status === "CANCELLED") return
      if (run.status === "REFUSED" || run.status === "EXPIRED") toast.error(t("steward.answer.take-in-offline"))
      else toast.error(t("steward.npcs.not-played"), { description: run.result ? message(run.result) : undefined })
    } catch (error) {
      setStarting(false)
      play.current = null
      setPlaying(null)
      toast.error(t("steward.npcs.not-played"), { description: errorMessage(error) })
    }
  }

  const cancelPlaying = () => {
    const id = playing
    if (id === null || !ended(id)) return
    api<void>(`/api/commands/${id}`, { method: "DELETE" }).catch((error: unknown) =>
      toast.error(t("steward.npcs.not-played"), { description: errorMessage(error) }),
    )
  }

  // Deterministic hierarchical DAG auto-layout is the default layout so cards never overlap or churn manual x/y.
  const words = useDialogueWords()
  const arrangedDialogue = useMemo(() => arranged(npc, measuredSizes).dialogue, [npc, measuredSizes])
  const displayDialogue = displayDialogueWords(arrangedDialogue, words)
  const outlineDialogue = displayDialogueWords(npc.dialogue, words)
  const live = published?.version ?? 0
  const selectedNumber = selectedStep ? (stepNumbers(npc.dialogue).get(selectedStep.id) ?? 1) : 1

  const inspectorBody = selectedStep ? (
    <div className="flex min-h-0 flex-1 flex-col overflow-hidden">
      <InspectorHeader
        npc={npc}
        step={selectedStep}
        number={selectedNumber}
        edit={edit}
        onDeleteStep={handleDeleteStep}
        onClose={isDesktop ? undefined : () => setMobileInspectorOpen(false)}
      />
      <ScrollArea
        className={cn(
          "min-h-0 flex-1",
          previewOpen &&
            "after:pointer-events-none after:absolute after:inset-x-0 after:bottom-0 after:h-4 after:bg-linear-to-t after:from-popover after:to-transparent",
        )}
      >
        <div className={cn("px-3 py-2.5", previewOpen && "pb-4")}>
          <StepPanel
            npc={npc}
            step={selectedStep}
            menus={menus.data ?? []}
            measured={measured}
            edit={edit}
            onSelectPage={setPreviewPage}
            onQuickNext={handleQuickNext}
            onAddLinked={handleAddLinked}
            onFocusField={focusField}
          />
        </div>
      </ScrollArea>
      <InspectorPreview
        npc={npc}
        step={selectedStep}
        pageIndex={previewPage}
        language={language}
        measured={measured}
        open={previewOpen}
        onToggle={togglePreview}
        onSelectPage={setPreviewPage}
      />
    </div>
  ) : (
    <InspectorEmpty npc={npc} />
  )

  useDraftScope({
    file: `npc:${npc.id}`,
    label: title,
    changes: dirty ? 1 : 0,
    errors: [],
    save: () => {
      if (!publish.isPending) send(base)
    },
    discard: () => setDiscardOpen(true),
  })

  const statusBadge =
    live === 0 ? (
      <StatusBadge tone="warn">{t("steward.npcs.draft-unpublished")}</StatusBadge>
    ) : dirty ? (
      <StatusBadge tone="warn">{t("steward.npcs.changed")}</StatusBadge>
    ) : (
      <Badge variant="secondary">{t("steward.npcs.live", { version: live })}</Badge>
    )

  return (
    <div className="flex flex-col">
      <PageTabs value={tab} onValueChange={setTab}>
        <PageHead
          title={title}
          state={statusBadge}
          back={
            <Button asChild variant="ghost" size="icon-sm">
              <Link {...NPCS_PATH} aria-label={t("steward.npcs.back")}>
                <ArrowLeftIcon aria-hidden />
              </Link>
            </Button>
          }
          actions={
            <NpcHeaderActions
              npc={npc}
              live={live}
              dirty={dirty}
              playing={playing}
              starting={starting}
              publishing={publish.isPending}
              invalidCoordinates={invalidCoordinates}
              problems={problems}
              warnings={warnings}
              problemsOpen={problemsOpen}
              onProblemsOpenChange={setProblemsOpen}
              onSelectIssue={handleSelectIssue}
              onDiscard={() => setDiscardOpen(true)}
              onVersions={() => setVersions(true)}
              onPlay={() => void startPlaying()}
              onCancelPlay={cancelPlaying}
              onPublish={() => send(base)}
            />
          }
          tabs={
            <PageTabList tabs={NPC_TABS.map((value) => ({ value, label: t("steward.npcs.tab", { tab: value }) }))} />
          }
        />

        <TabsContent value="dialogue" className="flex flex-col items-start gap-2 pt-3">
          <Button type="button" size="sm" variant="outline" onClick={() => setFollowing(true)}>
            {t("steward.npcs.browser-preview")}
          </Button>
          {isDesktop ? (
            <div className="flex h-npc-canvas min-h-96 w-full overflow-hidden rounded-lg border bg-background">
              <div className="relative min-w-0 flex-1 overflow-hidden">
                <StepCanvas
                  dialogue={displayDialogue}
                  menus={menus.data ?? []}
                  selected={selectedStep?.id ?? null}
                  selectedEdge={selectedEdge}
                  tooLong={tooLong}
                  language={language}
                  canUndo={canUndo}
                  canRedo={canRedo}
                  fitSignal={fitSignal}
                  panSignal={panSignal}
                  sizes={sizes}
                  onSizesChange={bumpSizes}
                  onSelect={(id) => {
                    setPicked(id)
                    setPreviewPage(0)
                    if (id !== null) setPanSignal((n) => n + 1)
                  }}
                  onSelectEdge={setSelectedEdge}
                  onFocusSelectedText={(id) => focusField(`step-text:${id}:0:en`)}
                  onPlace={(id, x, y) =>
                    edit((draft) =>
                      placeStep(overlapping(draft.dialogue, sizes) ? arranged(draft, sizes) : draft, id, x, y, sizes),
                    )
                  }
                  onLink={handleLinkPort}
                  onCreateFromPort={(sourceId, port, x, y) =>
                    addAndOpen((draft) => addStepAt(draft, x, y, sizes), { sourceId, port })
                  }
                  onAddLinked={handleAddLinked}
                  onCreateAt={(x, y) => addAndOpen((draft) => addStepAt(draft, x, y, sizes))}
                  onMoveStart={(targetId) => edit((draft) => setStart(draft, targetId))}
                  onAddStep={handleAddStepToolbar}
                  onArrange={() => {
                    edit((draft) => inReadingOrder(arranged(draft, sizes)))
                    setFitSignal({ fitAll: false })
                  }}
                  onUndo={undo}
                  onRedo={redo}
                  onLanguage={setLanguage}
                />
              </div>
              <aside
                aria-label={
                  selectedStep ? t("steward.npcs.step-number", { number: selectedNumber }) : t("steward.npcs.graph")
                }
                className="flex w-72 shrink-0 flex-col border-l bg-popover text-popover-foreground xl:w-npc-inspector"
              >
                {inspectorBody}
              </aside>
            </div>
          ) : (
            <NarrowDialogueView
              dialogue={outlineDialogue}
              menus={menus.data ?? []}
              selected={selectedStep?.id ?? null}
              selectedNumber={selectedNumber}
              tooLong={tooLong}
              language={language}
              canUndo={canUndo}
              canRedo={canRedo}
              inspectorOpen={mobileInspectorOpen}
              inspectorBody={inspectorBody}
              onSelect={(id) => {
                setPicked(id)
                setPreviewPage(0)
                setMobileInspectorOpen(true)
              }}
              onInspectorOpenChange={setMobileInspectorOpen}
              onAddStep={handleAddStepToolbar}
              onUndo={undo}
              onRedo={redo}
              onLanguage={setLanguage}
            />
          )}
        </TabsContent>

        <TabsContent value="settings" className="mt-4">
          <NpcSettings
            npc={npc}
            published={published?.npc}
            measured={measured}
            edit={edit}
            placeInput={placeInput}
            onDelete={async () => {
              if (published) await remove.mutateAsync({ id: npc.id, version: base })
              clearHistory()
              setNpcDraft(npc.id, undefined)
              toast.success(t("steward.npcs.deleted", { name: title }))
              await navigate({ ...NPCS_PATH, replace: true })
            }}
          />
        </TabsContent>
      </PageTabs>

      {following ? (
        <DialoguePlaythrough
          npc={npc}
          selected={selectedStep?.id}
          language={language}
          menus={menus.data ?? []}
          measured={measured}
          onClose={() => setFollowing(false)}
        />
      ) : null}
      {live > 0 ? (
        <NpcVersions
          id={npc.id}
          name={title}
          open={versions}
          onOpenChange={setVersions}
          onLoad={(version) => {
            const restored = version.npc ?? (version.dialogue ? { ...npc, dialogue: version.dialogue } : undefined)
            if (restored === undefined) return
            placeInput.reset(restored.place)
            applyEdit(() => restored)
            setPicked(restored.dialogue.start)
            setSelectedEdge(null)
            setPreviewPage(0)
            setVersions(false)
            setFitSignal({ fitAll: true })
            toast.success(t("steward.npcs.loaded", { number: version.number }), {
              description: t("steward.npcs.loaded-undo"),
            })
          }}
        />
      ) : null}

      <AskThenAct
        open={discardOpen}
        onOpenChange={setDiscardOpen}
        title={t("steward.npcs.discard-ask", { name: title })}
        description={live > 0 ? t("steward.npcs.discard-note", { version: base }) : undefined}
        action={t("steward.npcs.discard")}
        destructive
        act={() => {
          clearHistory()
          placeInput.reset(published?.npc.place)
          setNpcDraft(npc.id, undefined)
          if (live === 0) void navigate({ ...NPCS_PATH, replace: true })
        }}
      />

      <AskThenAct
        open={conflict}
        onOpenChange={setConflict}
        title={t("steward.npcs.conflict", { name: title })}
        description={t("steward.npcs.conflict-note", { live, read: base })}
        action={t("steward.npcs.load-live", { live })}
        act={() => {
          clearHistory()
          placeInput.reset(published?.npc.place)
          setNpcDraft(npc.id, undefined)
        }}
      >
        <Button
          type="button"
          variant="outline"
          disabled={publish.isPending || live === base || invalidCoordinates}
          onClick={() => send(live)}
        >
          {t("steward.npcs.overwrite", { live })}
        </Button>
      </AskThenAct>
    </div>
  )
}
