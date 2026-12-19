import { useCallback, useEffect, useMemo, useRef, useState } from "react"

import type { AdminBlockDraft, DocumentList, DocumentProblem, MessageChanges, MessageTexts, Usage } from "@/lib/api"
import type { PartPath } from "@/lib/document-edit"
import { documentOf } from "@/lib/documents"
import { ENGLISH, type Language } from "@/lib/message-text"
import { useGameAction, useTranslationBlocks } from "@/lib/queries"
import { isBuildingBlock } from "@/lib/text-places"
import { t } from "@/lib/texts"
import { Workspace, useWorkspaceLayout, type WorkspaceScreen } from "@/components/steward/workspace"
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
import type { Target } from "@/components/steward/settings-view"
import { useTextsModel } from "@/components/steward/texts"
import { TranslationsList, type WorkspaceItem } from "@/components/steward/translations-list"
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
import {
  useTranslationsViewState,
  type StateOptions,
  type TranslationsState,
} from "@/components/steward/translations-view-state"

export type { StateOptions, TranslationsState } from "@/components/steward/translations-view-state"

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

  const {
    query,
    setQuery,
    highlight,
    filters,
    handleFilters,
    handleService,
    collapsed,
    toggleGroup,
    stewardCount,
    queryMatchedItems,
    filteredItems,
    open,
    jumpSeq,
    revealItem,
    moveSelection,
    openNextFiltered,
    handleSearchKeyDown,
  } = useTranslationsViewState({
    allItems,
    blocksPending: blocksCatalog.isPending,
    service,
    onService,
    state,
    onState,
    target,
    setLanguage,
    onRevealTarget: () => {
      setCreatingBlock(false)
      setListDrawerOpen(false)
      setMobileScreen("EDITOR")
    },
    focusEditor,
  })

  const jumpToDocPart = (problem: DocumentProblem) => {
    if (problem.language) setLanguage(problem.language)
    if (problem.part.length === 0) {
      editorTitle.current?.scrollIntoView?.({ block: "nearest" })
      editorTitle.current?.focus()
      return
    }
    if (open) setDocFocusPart({ id: open.id, path: problem.part, seq: ++focusPartSeq.current })
  }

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
  }, [focusSearch, isDrawerList, isPhone, isTogglePreview, previewOpen, query, setQuery])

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
      onToggleGroup={toggleGroup}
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
