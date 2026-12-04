import { useCallback, useEffect, useEffectEvent, useMemo, useRef, useState, type KeyboardEvent } from "react"

import type { AdminBlockDraft, DocumentList, DocumentProblem, MessageChanges, MessageTexts, Usage } from "@/lib/api"
import type { PartPath } from "@/lib/document-edit"
import { documentOf } from "@/lib/documents"
import { ENGLISH, type Language } from "@/lib/message-text"
import { useGameAction, useTranslationBlocks, useTranslationSearch } from "@/lib/queries"
import { isBuildingBlock } from "@/lib/text-places"
import { t } from "@/lib/texts"
import { Workspace, useWorkspaceLayout, type WorkspaceScreen } from "@/components/steward/workspace"
import { hitItemId } from "@/lib/translation-items"
import {
  AdminBlockEditor,
  BlockImpactDiff,
  BlockUsageInspector,
  useAdminBlockDrafts,
} from "@/components/steward/building-blocks"
import { useAnnouncementUsageLabels } from "@/components/steward/building-block-panels"
import { DocumentEditor } from "@/components/steward/document-editor"
import { DocumentSendButton, type DocumentSaveHandle } from "@/components/steward/document-save-bar"
import { EmptyState } from "@/components/steward/empty-state"
import { OpenBlock } from "@/components/steward/message-editor/preview"
import { ShortTextEditor } from "@/components/steward/message-editor/short-text-editor"
import type { Highlight, Target } from "@/components/steward/settings-view"
import { useTextsModel } from "@/components/steward/texts"
import {
  COLLAPSED_GROUPS_KEY,
  matchesKind,
  matchesScope,
  matchesStatus,
  readCollapsedGroups,
  translationGroupId,
  TranslationsList,
  type ListFilters,
  type WorkspaceItem,
} from "@/components/steward/translations-list"
import {
  blockKey,
  editedIn,
  NewBlockPane,
  openState,
  TranslationsPreviewPane,
  TranslationsSaveBar,
  useSearchFocus,
  useTranslationsShortcuts,
} from "@/components/steward/translations-preview-pane"
import { TranslationsEditorHeader } from "@/components/steward/translations-editor-header"
import { documentFor, useTranslationWorkspaceItems } from "@/components/steward/translation-workspace-items"

/** Where the page stands: the area listed and the document or text open, each by its id. */
export type TranslationsState = { area?: string; document?: string; text?: string }
export type StateOptions = { replace?: boolean; clearService?: boolean }

const NO_USES: Usage = {
  texts: [],
  documents: [],
  blocks: [],
  announcements: [],
  announcementTemplates: [],
  npcs: [],
  places: [],
}

/**
 * Viewport-filling three-pane Translations workspace: virtualised 32 px list with filters and instant search,
 * dual-language short-text editor or document editor, and docked live preview.
 */
export function TranslationsView({
  texts,
  documents,
  service,
  onService,
  state,
  onState,
  target,
}: {
  texts: MessageTexts
  documents: DocumentList | undefined
  service: string | undefined
  onService: (service: string | undefined) => void
  state: TranslationsState
  onState: (next: TranslationsState, options?: StateOptions) => void
  target: Target | null
}) {
  const sendPreview = useGameAction()
  const [versionsTarget, setVersionsTarget] = useState<HTMLDivElement | null>(null)
  const model = useTextsModel(texts, documents, service)
  const [language, setLanguage] = useState<Language>(ENGLISH)
  const [query, setQuery] = useState("")
  const [highlight, setHighlight] = useState<Highlight | null>(null)
  const [filters, setFilters] = useState<ListFilters>({
    includeSteward: state.area === "STEWARD" || (state.text?.startsWith("steward/") ?? false),
    surface: undefined,
    scope: "ALL",
    textSubtype: undefined,
    status: undefined,
  })
  const [persistedCollapsed, setPersistedCollapsed] = useState(readCollapsedGroups)
  const [overrideCollapsed, setOverrideCollapsed] = useState<ReadonlySet<string>>(() => new Set())
  const autoExpand = query.trim() !== "" || filters.status !== undefined
  const [wasAutoExpanded, setWasAutoExpanded] = useState(autoExpand)
  if (wasAutoExpanded !== autoExpand) {
    setWasAutoExpanded(autoExpand)
    setOverrideCollapsed(new Set())
  }
  const collapsed = autoExpand ? overrideCollapsed : persistedCollapsed
  const setCollapsed = autoExpand ? setOverrideCollapsed : setPersistedCollapsed
  useEffect(() => {
    try {
      sessionStorage.setItem(COLLAPSED_GROUPS_KEY, JSON.stringify([...persistedCollapsed]))
    } catch {
      // The current workspace still keeps the groups when storage is disabled.
    }
  }, [persistedCollapsed])
  const layout = useWorkspaceLayout()
  const { phone: isPhone, drawerList: isDrawerList, togglePreview: isTogglePreview } = layout
  const [previewOpen, setPreviewOpen] = useState(false)
  const [listDrawerOpen, setListDrawerOpen] = useState(false)
  const [mobileScreen, setMobileScreen] = useState<WorkspaceScreen>(state.document || state.text ? "EDITOR" : "LIST")
  const searchInputRef = useRef<HTMLInputElement>(null)
  const listContainerRef = useRef<HTMLDivElement>(null)
  const editorPaneRef = useRef<HTMLDivElement>(null)
  const docSaveRef = useRef<DocumentSaveHandle | null>(null)
  const blockSaveRef = useRef<DocumentSaveHandle | null>(null)
  const pendingFocusId = useRef<string | null>(null)
  const [shortTextError, setShortTextError] = useState<{ language: Language; message: string } | null>(null)
  const [docSaveProblems, setDocSaveProblems] = useState<readonly DocumentProblem[]>([])
  const [docFocusPart, setDocFocusPart] = useState<{ id: string; path: PartPath; seq: number } | null>(null)
  const [creatingBlock, setCreatingBlock] = useState(false)
  const [adminBlockDraft, setAdminBlockDraft] = useState<{ key: string; draft: AdminBlockDraft } | null>(null)
  const focusPartSeq = useRef(0)
  const editorTitle = useRef<HTMLHeadingElement>(null)
  const blocksCatalog = useTranslationBlocks()
  const adminBlockDrafts = useAdminBlockDrafts()
  const { allItems, availableServices, languages } = useTranslationWorkspaceItems(
    model,
    texts,
    documents,
    blocksCatalog.data?.blocks,
    adminBlockDrafts,
  )

  const stewardCount = useMemo(() => allItems.filter((item) => item.surface === "STEWARD").length, [allItems])
  const scopedItems = useMemo(
    () => (filters.includeSteward ? allItems : allItems.filter((item) => item.surface !== "STEWARD")),
    [allItems, filters.includeSteward],
  )
  const searched = useTranslationSearch(query)
  const openId = state.document ?? state.text
  const [initialLink, setInitialLink] = useState(openId)
  const [seenTarget, setSeenTarget] = useState<number>()
  const [jumpSeq, setJumpSeq] = useState(0)
  const [routeJump, setRouteJump] = useState<{ state: TranslationsState; options: StateOptions }>()
  const revealItem = useCallback(
    (item: WorkspaceItem) => {
      const next = filtersForItem(filters, item)
      const needle = query.trim().toLowerCase()
      const clearQuery =
        needle !== "" && !item.haystack.includes(needle) && !searched.data?.some((hit) => hitItemId(hit) === item.id)
      if (clearQuery) setQuery("")
      setFilters(next)
      const nextAutoExpand = (needle !== "" && !clearQuery) || next.status !== undefined
      const update = nextAutoExpand ? setOverrideCollapsed : setPersistedCollapsed
      update((previous) => expandGroup(previous, item))
      setJumpSeq((seq) => seq + 1)
      return service !== undefined && !item.services.includes(service)
    },
    [filters, query, searched.data, service, setJumpSeq],
  )

  const hit = target && seenTarget !== target.seq ? allItems.find((item) => item.id === target.id) : undefined
  const linked = initialLink === openId ? allItems.find((item) => item.id === initialLink) : undefined
  if (target && hit) {
    setSeenTarget(target.seq)
    setInitialLink(undefined)
    if (target.language) setLanguage(target.language)
    setCreatingBlock(false)
    setListDrawerOpen(false)
    setMobileScreen("EDITOR")
    setHighlight({ id: target.id, seq: target.seq, language: target.language })
    setRouteJump({ state: openState(hit), options: { clearService: revealItem(hit) } })
  } else if (linked) {
    setInitialLink(undefined)
    if (revealItem(linked)) setRouteJump({ state: {}, options: { clearService: true, replace: true } })
  }
  const commitRouteJump = useEffectEvent((jump: NonNullable<typeof routeJump>) => onState(jump.state, jump.options))
  useEffect(() => {
    if (routeJump) commitRouteJump(routeJump)
  }, [routeJump])

  const queryMatchedItems = useMemo(() => {
    const trimmed = query.trim().toLowerCase()
    if (!trimmed) return scopedItems
    const serverIds = searched.data ? new Set(searched.data.map(hitItemId)) : null
    return scopedItems.filter((item) => item.haystack.includes(trimmed) || Boolean(serverIds?.has(item.id)))
  }, [scopedItems, query, searched.data])
  const filterWith = useCallback(
    (items: WorkspaceItem[], nextFilters: ListFilters, nextService: string | undefined) =>
      items.filter((item) => {
        if (nextService !== undefined && !item.services.includes(nextService)) return false
        if (nextFilters.surface !== undefined && item.surface !== nextFilters.surface) return false
        if (!matchesKind(item.itemKind, nextFilters)) return false
        if (nextFilters.status !== undefined && !matchesStatus(item.status, nextFilters.status)) return false
        return true
      }),
    [],
  )
  const filteredItems = useMemo(
    () => filterWith(queryMatchedItems, filters, service),
    [filterWith, queryMatchedItems, filters, service],
  )

  const waitingForBlocks = openId !== undefined && blocksCatalog.isPending
  const open = useMemo(
    () =>
      openId !== undefined
        ? (allItems.find((item) => item.id === openId) ?? (waitingForBlocks ? undefined : filteredItems[0]))
        : filteredItems[0],
    [allItems, filteredItems, openId, waitingForBlocks],
  )

  const jumpToDocPart = (problem: DocumentProblem) => {
    if (problem.language) setLanguage(problem.language)
    if (problem.part.length === 0) {
      editorTitle.current?.scrollIntoView?.({ block: "nearest" })
      editorTitle.current?.focus()
      return
    }
    if (open) setDocFocusPart({ id: open.id, path: problem.part, seq: ++focusPartSeq.current })
  }

  // Write the shown fallback item to the URL so edits never swap the open item out from under the admin.
  useEffect(() => {
    if (waitingForBlocks) return
    if (filteredItems.length > 0 && !(openId !== undefined && allItems.some((item) => item.id === openId))) {
      onState(openState(filteredItems[0]), { replace: true })
    }
  }, [openId, allItems, filteredItems, onState, waitingForBlocks])

  const selectItem = useCallback(
    (item: WorkspaceItem, options?: StateOptions) => {
      setCreatingBlock(false)
      onState(openState(item), options)
      setListDrawerOpen(false)
      setMobileScreen("EDITOR")
    },
    [onState],
  )

  const startNewBlock = useCallback(() => {
    setCreatingBlock(true)
    setListDrawerOpen(false)
    setMobileScreen("EDITOR")
  }, [])

  const handleFilters = useCallback(
    (nextFilters: ListFilters) => {
      setFilters(nextFilters)
      const nextScoped = nextFilters.includeSteward ? allItems : allItems.filter((item) => item.surface !== "STEWARD")
      const trimmed = query.trim().toLowerCase()
      const serverIds = searched.data ? new Set(searched.data.map(hitItemId)) : null
      const nextQueryMatched = trimmed
        ? nextScoped.filter((item) => item.haystack.includes(trimmed) || Boolean(serverIds?.has(item.id)))
        : nextScoped
      const nextFiltered = filterWith(nextQueryMatched, nextFilters, service)
      if (nextFiltered.length > 0 && open && !open.status.draft && !nextFiltered.some((item) => item.id === open.id)) {
        onState(openState(nextFiltered[0]), { replace: true })
      }
    },
    [allItems, filterWith, onState, open, query, searched.data, service],
  )

  const handleService = useCallback(
    (nextService: string | undefined) => {
      onService(nextService)
      const nextFiltered = filterWith(queryMatchedItems, filters, nextService)
      if (nextFiltered.length > 0 && open && !open.status.draft && !nextFiltered.some((item) => item.id === open.id)) {
        onState(openState(nextFiltered[0]), { replace: true })
      }
    },
    [filterWith, filters, onService, onState, open, queryMatchedItems],
  )

  useEffect(() => {
    if (!highlight) return undefined
    const timeout = window.setTimeout(() => setHighlight(null), 2400)
    return () => window.clearTimeout(timeout)
  }, [highlight])

  // Instant search opens the first hit once matching items arrive (including async server search hits).
  const autoOpenedQuery = useRef("")
  useEffect(() => {
    const trimmed = query.trim()
    if (trimmed === "") {
      autoOpenedQuery.current = ""
      return
    }
    if (trimmed === autoOpenedQuery.current) return
    if (filteredItems.length > 0) {
      autoOpenedQuery.current = trimmed
      if (filteredItems[0].id !== openId) {
        onState(openState(filteredItems[0]), { replace: true })
      }
    }
  }, [query, filteredItems, openId, onState])

  const moveSelection = useCallback(
    (delta: -1 | 1) => {
      const visible = filteredItems.filter((item) => !collapsed.has(translationGroupId(item)))
      const currentIndex = visible.findIndex((item) => item.id === open?.id)
      const nextIndex = currentIndex < 0 ? 0 : Math.min(visible.length - 1, Math.max(0, currentIndex + delta))
      const next = visible[nextIndex]
      if (next && next.id !== open?.id) {
        onState(openState(next), { replace: true })
      }
    },
    [collapsed, filteredItems, open, onState],
  )

  const editorFocusPending = useRef(false)
  const [, setEditorFocusRequest] = useState(0)
  const focusEditorField = useCallback(() => {
    const pane = editorPaneRef.current
    const editable =
      pane?.querySelector<HTMLElement>(
        '[data-document-text-field="true"] [contenteditable="true"], [data-document-text-field="true"] textarea:not(:disabled)',
      ) ??
      pane?.querySelector<HTMLElement>(
        '[contenteditable="true"], textarea:not(:disabled), input:not(:disabled):not([type="color"])',
      )
    editable?.focus()
    return editable !== null && editable !== undefined && document.activeElement === editable
  }, [])
  const focusEditor = useCallback(() => {
    setMobileScreen("EDITOR")
    if (focusEditorField()) return
    // A hidden phone pane refuses focus until the screen switch renders.
    editorFocusPending.current = true
    setEditorFocusRequest((request) => request + 1)
  }, [focusEditorField])
  useEffect(() => {
    if (editorFocusPending.current && focusEditorField()) editorFocusPending.current = false
  })

  // Remember the open item's filtered position so Save and next still advances to the successor if typing removes it from the active filter.
  const lastFilteredPosRef = useRef<{ openId: string; index: number; nextId: string | undefined } | null>(null)
  useEffect(() => {
    if (!open) return
    const index = filteredItems.findIndex((item) => item.id === open.id)
    if (index >= 0) {
      lastFilteredPosRef.current = { openId: open.id, index, nextId: filteredItems[index + 1]?.id }
    }
  }, [filteredItems, open])

  const openNextFiltered = useCallback(() => {
    if (filteredItems.length === 0) return
    const currentIndex = open ? filteredItems.findIndex((item) => item.id === open.id) : -1
    let next: WorkspaceItem | undefined
    if (currentIndex >= 0) {
      next = filteredItems[currentIndex + 1] ?? filteredItems[0]
    } else if (open && lastFilteredPosRef.current?.openId === open.id) {
      const remembered = lastFilteredPosRef.current
      next =
        (remembered.nextId ? filteredItems.find((item) => item.id === remembered.nextId) : undefined) ??
        filteredItems[remembered.index] ??
        filteredItems[0]
    } else {
      next = filteredItems[0]
    }
    if (!next) return
    if (next.id === open?.id) {
      focusEditor()
      return
    }
    pendingFocusId.current = next.id
    onState(openState(next), { replace: true, clearService: revealItem(next) })
  }, [filteredItems, open, onState, focusEditor, revealItem])

  useEffect(() => {
    if (!open || pendingFocusId.current !== open.id) return
    pendingFocusId.current = null
    focusEditor()
  }, [open, focusEditor])

  const jumpToShortTextError = useCallback(() => {
    if (!shortTextError || !editorPaneRef.current) return
    const section = editorPaneRef.current.querySelector<HTMLElement>(`[data-language="${shortTextError.language}"]`)
    const field = section?.querySelector<HTMLElement>(
      '[contenteditable="true"], textarea:not(:disabled), input:not(:disabled)',
    )
    if (field) {
      field.scrollIntoView?.({ block: "nearest" })
      field.focus()
    }
  }, [shortTextError])

  const saveAndNext = useCallback(() => {
    if (!open || creatingBlock) return
    if (open.card?.kind === "text") {
      if (shortTextError) {
        jumpToShortTextError()
        return
      }
      model.submit(open.id, openNextFiltered)
      return
    }
    if (open.customBlock) {
      blockSaveRef.current?.(openNextFiltered)
      return
    }
    if (open.card?.kind === "document") {
      docSaveRef.current?.(openNextFiltered)
      return
    }
    if (model.drafts[open.id] !== undefined) return
    openNextFiltered()
  }, [creatingBlock, model, open, openNextFiltered, shortTextError, jumpToShortTextError])

  const listVisible = isPhone
    ? mobileScreen === "LIST"
    : isDrawerList
      ? listDrawerOpen
      : !(isTogglePreview && previewOpen)
  const focusSearch = useSearchFocus(listVisible, searchInputRef)

  const returnToList = useCallback(() => {
    const active = document.activeElement
    if (active instanceof HTMLElement && editorPaneRef.current?.contains(active)) {
      active.blur()
      if (isPhone) {
        setMobileScreen("LIST")
        focusSearch(false)
      } else if (isDrawerList) {
        setListDrawerOpen(true)
        focusSearch(false)
      } else if (isTogglePreview && previewOpen) {
        setPreviewOpen(false)
        focusSearch(false)
      } else {
        searchInputRef.current?.focus()
      }
      return
    }
    if (active === searchInputRef.current) {
      if (query !== "") setQuery("")
      else searchInputRef.current?.blur()
    }
  }, [focusSearch, isDrawerList, isPhone, isTogglePreview, previewOpen, query])

  useTranslationsShortcuts({
    hasOpen: Boolean(open),
    openId: open?.id,
    searchInputRef,
    listContainerRef,
    editorPaneRef,
    onSearch: () => {
      if (isPhone) setMobileScreen("LIST")
      else if (isDrawerList) setListDrawerOpen(true)
      else if (isTogglePreview) setPreviewOpen(false)
      focusSearch(true)
    },
    onMove: moveSelection,
    onFocusEditor: focusEditor,
    onSaveAndNext: saveAndNext,
    onReturnToList: returnToList,
  })

  const handleSearchKeyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    if (event.key === "Enter" && open) {
      event.preventDefault()
      focusEditor()
    } else if (event.key === "ArrowDown") {
      event.preventDefault()
      moveSelection(1)
    } else if (event.key === "ArrowUp") {
      event.preventDefault()
      moveSelection(-1)
    }
  }

  const openBlock = useCallback(
    (key: string) => {
      const block = allItems.find((item) => blockKey(item) === key || item.id === key)
      return (
        block &&
        (() => {
          selectItem(block, { clearService: revealItem(block) })
        })
      )
    },
    [allItems, revealItem, selectItem],
  )
  const resolveUsageLabel = useCallback(
    (id: string) => allItems.find((item) => item.id === id || blockKey(item) === id)?.name ?? id,
    [allItems],
  )
  const openById = useCallback(
    (id: string, at?: Language) => {
      const targetItem = allItems.find((item) => item.id === id || blockKey(item) === id)
      if (!targetItem) return
      if (at) setLanguage(at)
      selectItem(targetItem, { clearService: revealItem(targetItem) })
    },
    [allItems, revealItem, selectItem],
  )
  const fullUsageOf = (item: WorkspaceItem): Usage | undefined => {
    if (item.customBlock) return item.customBlock.uses
    const key = blockKey(item)
    if (key === undefined) return undefined
    const fallback = texts.uses[key] ?? NO_USES
    return blocksCatalog.data?.blocks.find((b) => b.key === key)?.uses ?? fallback
  }
  const openBlockUsage = open ? fullUsageOf(open) : undefined
  const { resolveAnnouncementLabel, resolveTemplateLabel } = useAnnouncementUsageLabels(openBlockUsage, language)

  const listNode = (
    <TranslationsList
      scopedItems={queryMatchedItems}
      filteredItems={filteredItems}
      availableServices={availableServices}
      service={service}
      onService={handleService}
      stewardCount={stewardCount}
      selectedId={creatingBlock ? undefined : open?.id}
      query={query}
      onQuery={setQuery}
      filters={filters}
      onFilters={handleFilters}
      jumpSeq={jumpSeq || undefined}
      collapsed={collapsed}
      onToggleGroup={(group) => {
        setCollapsed((previous) => {
          const next = new Set(previous)
          if (next.has(group)) next.delete(group)
          else next.add(group)
          return next
        })
      }}
      onSelect={selectItem}
      onMove={(item) => onState(openState(item), { replace: true })}
      onNewBlock={startNewBlock}
      onSearchKeyDown={handleSearchKeyDown}
      searchInputRef={searchInputRef}
      listContainerRef={listContainerRef}
    />
  )

  const openTextLanguages = useMemo(
    () => (open?.card?.kind === "text" ? model.languagesOf(open.card.text.entry.bundle) : languages),
    [open, languages, model],
  )
  const previewLanguage = useMemo(() => {
    if (!open) return language
    return open.card?.kind === "text"
      ? openTextLanguages.includes(language)
        ? language
        : ENGLISH
      : editedIn(open, language)
  }, [open, openTextLanguages, language])
  const openDraftCount = open?.card?.kind === "text" ? Object.keys(model.draft[open.id] ?? {}).length : 0

  const packagedBlockImpact = useMemo<MessageChanges | null>(() => {
    if (!open || open.card?.kind !== "text" || !isBuildingBlock(open.card.text.entry)) return null
    const entryDraft = model.draft[open.id]
    if (!entryDraft || Object.keys(entryDraft).length === 0) return null
    const { bundle, key } = open.card.text.entry
    return { changes: { [bundle]: { [key]: entryDraft } } }
  }, [open, model.draft])

  const previewVisible = isPhone ? mobileScreen === "PREVIEW" : !isTogglePreview || previewOpen
  const documentSend =
    open?.card?.kind === "document" ? (
      <DocumentSendButton
        view={open.card.view}
        draft={documentFor(model, open.card)}
        language={previewLanguage}
        send={sendPreview}
      />
    ) : null

  const previewPaneContent =
    !creatingBlock && open ? (
      <TranslationsPreviewPane
        open={open}
        model={model}
        service={service}
        languages={languages}
        openTextLanguages={openTextLanguages}
        previewLanguage={previewLanguage}
        adminBlockDraft={adminBlockDraft?.key === open.id ? adminBlockDraft.draft : adminBlockDrafts[open.id]?.draft}
        onLanguage={setLanguage}
        openBlock={openBlock}
        action={previewVisible ? documentSend : null}
      />
    ) : null

  const editorPaneContent = creatingBlock ? (
    <NewBlockPane
      editorPaneRef={editorPaneRef}
      showListButton={!isPhone && isDrawerList}
      onOpenList={() => setListDrawerOpen(true)}
      languages={languages}
      onActiveLanguage={setLanguage}
      onSaved={(savedKey) => {
        setCreatingBlock(false)
        onState({ area: "VALUES", document: undefined, text: savedKey })
      }}
      onCancelCreate={() => setCreatingBlock(false)}
      resolveLabel={resolveUsageLabel}
      onOpenId={openById}
    />
  ) : open ? (
    <article
      ref={editorPaneRef}
      aria-label={open.name}
      className="flex h-full min-h-0 min-w-0 flex-1 flex-col bg-background"
    >
      <TranslationsEditorHeader
        item={open}
        titleRef={editorTitle}
        layout={layout}
        model={model}
        language={previewLanguage}
        uses={openBlockUsage}
        setVersionsTarget={setVersionsTarget}
        testAction={!previewVisible ? documentSend : null}
        previewOpen={previewOpen}
        onTogglePreview={() => setPreviewOpen((shown) => !shown)}
        onOpenList={() => setListDrawerOpen(true)}
      />

      {open.customBlock ? (
        <AdminBlockEditor
          key={open.id}
          block={open.customBlock}
          languages={languages}
          onActiveLanguage={setLanguage}
          onDraftChange={(next) => setAdminBlockDraft(next ? { key: open.id, draft: next } : null)}
          onSaved={(savedKey) => onState({ area: "VALUES", document: undefined, text: savedKey })}
          onDeleted={() => onState({ area: undefined, document: undefined, text: undefined }, { replace: true })}
          onSaveAndNext={saveAndNext}
          saveHandleRef={blockSaveRef}
          resolveLabel={resolveUsageLabel}
          onOpenId={openById}
          resolveAnnouncementLabel={resolveAnnouncementLabel}
          resolveTemplateLabel={resolveTemplateLabel}
        />
      ) : (
        (() => {
          const openUsage = openBlockUsage
          const scrollAndBar = (
            <>
              <div data-slot="translations-editor-scroll" className="@container min-h-0 flex-1 overflow-y-auto p-4">
                <div className="flex min-w-0 flex-col gap-4">
                  {model.notices}
                  {openUsage ? (
                    <BlockUsageInspector
                      uses={openUsage}
                      resolveLabel={resolveUsageLabel}
                      onOpenId={openById}
                      resolveAnnouncementLabel={resolveAnnouncementLabel}
                      resolveTemplateLabel={resolveTemplateLabel}
                    />
                  ) : null}
                  <OpenBlock value={openBlock}>
                    {(() => {
                      const card = open.card
                      if (!card) return null
                      if (card.kind === "document") {
                        return (
                          <DocumentEditor
                            key={open.id}
                            view={card.view}
                            draftRevision={model.documentDraftRevision(open.id)}
                            draft={documentFor(model, card)}
                            language={editedIn(open, language)}
                            languages={languages}
                            onActiveLanguage={setLanguage}
                            externalProblems={docSaveProblems}
                            focusPart={docFocusPart?.id === open.id ? docFocusPart : null}
                            hideActions
                            versionsTarget={versionsTarget}
                            onSaved={(snapshot, revision) =>
                              model.clearDocumentDraftIfUnchanged(open.id, snapshot, revision)
                            }
                            onDraft={(next, saving) => {
                              setDocSaveProblems([])
                              model.setDocumentDraft(
                                open.id,
                                next && (saving || JSON.stringify(next) !== JSON.stringify(documentOf(card.view)))
                                  ? next
                                  : undefined,
                                card.view.revision,
                              )
                            }}
                          />
                        )
                      }
                      const entry = card.text.entry
                      return (
                        <>
                          <ShortTextEditor
                            key={open.id}
                            entry={entry}
                            path={card.text.path}
                            languages={openTextLanguages}
                            colours={model.colours}
                            draft={model.draft[open.id]}
                            status={card.text.status}
                            highlight={highlight?.id === open.id ? highlight : null}
                            fallbacks={model.shared.fallenBack.get(open.id) ?? []}
                            takingOver={model.takingOver}
                            onChange={(changedLanguage, value) => model.set(open.id, changedLanguage, value)}
                            onTakeOver={model.takeOverOf(entry)}
                            onActiveLanguage={setLanguage}
                            onErrorChange={setShortTextError}
                          />
                          {isBuildingBlock(entry) ? <BlockImpactDiff payload={packagedBlockImpact} /> : null}
                        </>
                      )
                    })()}
                  </OpenBlock>
                </div>
              </div>

              <TranslationsSaveBar
                open={open}
                model={model}
                language={language}
                openDraftCount={openDraftCount}
                shortTextError={shortTextError}
                onJumpToError={jumpToShortTextError}
                onSaveAndNext={saveAndNext}
                onDocSaveProblems={setDocSaveProblems}
                onJumpToDocPart={jumpToDocPart}
                docSaveRef={docSaveRef}
              />
            </>
          )
          return open.card?.kind === "document" ? (
            <section aria-label={open.name} className="flex min-h-0 flex-1 flex-col">
              {scrollAndBar}
            </section>
          ) : (
            scrollAndBar
          )
        })()
      )}
    </article>
  ) : (
    <div className="flex h-full flex-1 items-center justify-center p-6">
      <EmptyState title={t("steward.texts.none-open")} />
    </div>
  )

  return (
    <Workspace
      storageKey="translations"
      title={t("steward.shell.page", { page: "translations" })}
      layout={layout}
      previewOpen={previewOpen}
      listDrawerOpen={listDrawerOpen}
      onListDrawerOpenChange={setListDrawerOpen}
      screen={mobileScreen}
      onScreenChange={setMobileScreen}
      hasEditor={Boolean(open) || creatingBlock}
      hasPreview={Boolean(open) && !creatingBlock}
      list={listNode}
      editor={editorPaneContent}
      preview={previewPaneContent}
    />
  )
}

function filtersForItem(filters: ListFilters, item: WorkspaceItem): ListFilters {
  const next = { ...filters }
  if (item.surface === "STEWARD") next.includeSteward = true
  if (next.surface !== undefined && next.surface !== item.surface) next.surface = undefined
  if (next.status !== undefined && !matchesStatus(item.status, next.status)) next.status = undefined
  if (!matchesScope(item.itemKind, next.scope)) next.scope = "ALL"
  if (next.textSubtype !== undefined && next.textSubtype !== item.itemKind) next.textSubtype = undefined
  return next
}

function expandGroup(collapsed: ReadonlySet<string>, item: WorkspaceItem): ReadonlySet<string> {
  const group = translationGroupId(item)
  if (!collapsed.has(group)) return collapsed
  const expanded = new Set(collapsed)
  expanded.delete(group)
  return expanded
}
