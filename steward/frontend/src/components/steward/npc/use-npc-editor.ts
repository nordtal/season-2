import { useQueryClient } from "@tanstack/react-query"
import { useCallback, useEffect, useMemo, useRef, useState } from "react"
import { toast } from "sonner"

import { ApiError, errorMessage, type Npc, type NpcView } from "@/lib/api"
import {
  type Language,
  LANGUAGES,
  type NodeSize,
  addStep,
  arranged,
  deleteStep,
  npcTitle,
  ordered,
  overlapping,
  problemsOf,
  sameNpc,
  serverProblemsOf,
  setAnswerThen,
  setThen,
  stepNumbers,
  stepOf,
  warningsOf,
} from "@/lib/npc"
import { readNpcDraft, setNpcDraft } from "@/lib/npc-drafts"
import {
  everyNpcText,
  isCanvasShortcutTarget,
  isEditableElement,
  useNpcHistory,
  usePreviewOpen,
} from "@/lib/npc-history"
import { keys } from "@/lib/query-keys"
import { measureKey, npcQuery, useNpcMeasurements, useNpcMenus, usePublishNpc, useRemoveNpc } from "@/lib/queries-npcs"
import { t } from "@/lib/texts"
import { useDebounced } from "@/lib/use-debounced"
import { registerKeyListener } from "@/lib/shortcuts"
import { type SourcePort, type TooLong, parseEdgeId } from "@/components/steward/npc/graph"
import { requestsOf } from "@/components/steward/npc/preview"
import type { dialogueFieldTarget } from "@/components/steward/npc/dialogue-words"
import type { IssueTarget } from "@/components/steward/npc/problems"
import { usePlayOnMe } from "@/components/steward/npc/play-on-me"
import { useDraftScope } from "@/lib/draft-scope"

/** How long typing rests before texts are measured again. */
export const MEASURE_AFTER_MS = 250

/** Holds NPC editor state, live text measurements, keyboard shortcuts, and publish mutations. */
export function useNpcEditorState({
  npc,
  base,
  published,
  dirty,
  linkedField,
  isDesktop,
  tab,
  setTab,
}: {
  npc: Npc
  base: number
  published: NpcView | undefined
  dirty: boolean
  linkedField: ReturnType<typeof dialogueFieldTarget>
  isDesktop: boolean
  tab: "dialogue" | "character"
  setTab: (next: "dialogue" | "character") => void
}) {
  const client = useQueryClient()
  const [following, setFollowing] = useState(false)
  const menus = useNpcMenus()
  const publish = usePublishNpc()
  const remove = useRemoveNpc()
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
  const [publishAsk, setPublishAsk] = useState(false)
  const playOnMe = usePlayOnMe()
  const [fitSignal, setFitSignal] = useState({ fitAll: false })
  const [panSignal, setPanSignal] = useState(0)
  const [measuredSizes, setMeasuredSizes] = useState<ReadonlyMap<string, NodeSize>>(() => new Map())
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
          setTab("character")
          focusField(`npc-name:${item.language}`)
          return
        }
        if (item.problem === "place") {
          setTab("character")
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

  /** Asks before the draft goes live, with the changes it makes, unless a problem holds it back first. */
  const askPublish = () => {
    if (problems.length > 0) {
      setProblemsOpen(true)
      return
    }
    setPublishAsk(true)
  }

  const send = (version: number) => {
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
          void client
            .invalidateQueries({ queryKey: keys.npcs })
            // The read of a draft that was never published stays switched off, so the live NPC is read here.
            .then(() => (version === 0 ? client.fetchQuery(npcQuery(npc.id)) : undefined))
            .catch(() => undefined)
            .then(() => {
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

  const startPlaying = () => {
    if (problems.length > 0) setProblemsOpen(true)
    else void playOnMe.start(npc, language)
  }

  useDraftScope({
    files: [`npc:${npc.id}`],
    label: title,
    changes: dirty ? 1 : 0,
    errors: [],
    save: () => {
      if (!publish.isPending) askPublish()
    },
    discard: () => setDiscardOpen(true),
  })

  return {
    following,
    setFollowing,
    menus,
    publish,
    remove,
    setPicked,
    selectedStep,
    selectedEdge,
    setSelectedEdge,
    mobileInspectorOpen,
    setMobileInspectorOpen,
    previewPage,
    setPreviewPage,
    previewOpen,
    togglePreview,
    language,
    setLanguage,
    problemsOpen,
    setProblemsOpen,
    versions,
    setVersions,
    discardOpen,
    setDiscardOpen,
    conflict,
    setConflict,
    publishAsk,
    setPublishAsk,
    playOnMe,
    fitSignal,
    setFitSignal,
    panSignal,
    setPanSignal,
    sizes,
    measuredSizes,
    bumpSizes,
    edit,
    applyEdit,
    undo,
    redo,
    clearHistory,
    canUndo,
    canRedo,
    title,
    focusField,
    measured,
    tooLong,
    problems,
    warnings,
    handleDeleteStep,
    handleLinkPort,
    addAndOpen,
    handleAddLinked,
    handleAddStepToolbar,
    handleQuickNext,
    handleSelectIssue,
    askPublish,
    send,
    startPlaying,
  }
}
