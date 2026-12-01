import { useCallback, useEffect, useMemo, useRef, useState, type KeyboardEvent } from "react"
import { EyeIcon, EyeSlashIcon, ListIcon } from "@/components/ui/icons"

import type { BlockUses, DocumentList, MessageTexts } from "@/lib/api"
import { documentId, documentOf } from "@/lib/documents"
import { ENGLISH, type Language } from "@/lib/message-text"
import { useTranslationSearch } from "@/lib/queries"
import { servicePlace } from "@/lib/services"
import { useShortcut } from "@/lib/shortcuts"
import { isBuildingBlock } from "@/lib/text-places"
import { t } from "@/lib/texts"
import { areasOf, hitItemId, untranslated } from "@/lib/translation-items"
import { DocumentEditor } from "@/components/steward/document-editor"
import type { DocumentSaveHandle } from "@/components/steward/document-save-bar"
import { LanguageToggle } from "@/components/steward/document-fields"
import { EmptyState } from "@/components/steward/empty-state"
import { OpenBlock } from "@/components/steward/message-editor/preview"
import { ShortTextEditor } from "@/components/steward/message-editor/short-text-editor"
import { Segmented } from "@/components/steward/segmented"
import type { Highlight, Target } from "@/components/steward/settings-view"
import { SharedPartEditor } from "@/components/steward/shared-parts"
import { SplitView } from "@/components/steward/split-view"
import { useTextsModel } from "@/components/steward/texts"
import {
  documentFor,
  haystackOf,
  ItemMarks,
  liveDraftStatus,
  matchesStatus,
  sharedPartFor,
  statusFlagsOf,
  Trail,
  TranslationsList,
  UsedInLinks,
  useMaxWidth,
  type ListFilters,
  type WorkspaceItem,
} from "@/components/steward/translations-list"
import {
  blockKey,
  editedIn,
  hasOpenMenuOrListbox,
  inEnglishOnly,
  isListEnterTarget,
  openState,
  TranslationsPreviewPane,
  TranslationsSaveBar,
  useSearchFocus,
} from "@/components/steward/translations-preview-pane"
import { Button } from "@/components/ui/button"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
} from "@/components/ui/responsive-dialog"

/** Where the page stands: the area listed and the document or text open, each by its id. */
export type TranslationsState = { area?: string; document?: string; text?: string }

type MobileScreen = "LIST" | "EDITOR" | "PREVIEW"

const NO_USES: BlockUses = { texts: [], documents: [] }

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
  onState: (next: TranslationsState, options?: { replace?: boolean }) => void
  target: Target | null
}) {
  const model = useTextsModel(texts, documents, service)
  const [language, setLanguage] = useState<Language>(ENGLISH)
  const [query, setQuery] = useState("")
  const [highlight, setHighlight] = useState<Highlight | null>(null)
  const [filters, setFilters] = useState<ListFilters>({
    includeSteward: state.area === "STEWARD" || (state.text?.startsWith("steward/") ?? false),
    surface: undefined,
    kind: undefined,
    status: undefined,
  })
  const isPhone = useMaxWidth(767)
  const isDrawerList = useMaxWidth(1023)
  const isTogglePreview = useMaxWidth(1279)
  const [previewOpen, setPreviewOpen] = useState(false)
  const [listDrawerOpen, setListDrawerOpen] = useState(false)
  const [mobileScreen, setMobileScreen] = useState<MobileScreen>("LIST")

  const searchInputRef = useRef<HTMLInputElement>(null)
  const listContainerRef = useRef<HTMLDivElement>(null)
  const editorPaneRef = useRef<HTMLDivElement>(null)
  const docSaveRef = useRef<DocumentSaveHandle | null>(null)
  const pendingFocusId = useRef<string | null>(null)
  const [shortTextError, setShortTextError] = useState<{ language: Language; message: string } | null>(null)

  const areas = useMemo(() => areasOf(model.nodes), [model.nodes])
  const { languagesOf, draft, draftIds, drafts, shared } = model

  const languages = useMemo(
    () => [
      ...new Set([
        ENGLISH,
        ...texts.languages,
        ...shared.languages,
        ...texts.texts.flatMap((text) => languagesOf(text.entry.bundle)),
      ]),
    ],
    [texts.languages, texts.texts, shared.languages, languagesOf],
  )

  const availableServices = useMemo(
    () =>
      [...new Set([...texts.texts, ...(documents?.documents ?? [])].flatMap((shown) => shown.services))].toSorted(
        (a, b) => servicePlace(a) - servicePlace(b) || a.localeCompare(b),
      ),
    [texts.texts, documents?.documents],
  )

  const documentServices = useMemo(() => {
    const byId = new Map<string, string[]>()
    for (const view of documents?.documents ?? []) {
      byId.set(documentId(view.declaration), view.services)
    }
    return byId
  }, [documents?.documents])

  const allItems = useMemo<WorkspaceItem[]>(() => {
    const nonEnglish = languages.filter((lang) => lang !== ENGLISH)
    return areas.flatMap((area) =>
      area.sections.flatMap((section) =>
        section.items.map((item): WorkspaceItem => {
          const isDraft = item.card.kind === "text" ? draftIds.has(item.id) : drafts[item.id] !== undefined
          const serverStatus =
            item.card.kind === "text"
              ? item.card.text.status
              : item.card.kind === "document"
                ? item.card.view.status
                : undefined
          const missingFallback = nonEnglish.some((lang) => untranslated(item.card, lang, languagesOf))
          const fallbackFromApi = shared.fallenBack.has(item.id)
          const itemKind: WorkspaceItem["itemKind"] =
            item.card.kind === "document"
              ? "DOCUMENT"
              : item.card.kind === "shared" || isBuildingBlock(item.card.text.entry)
                ? "BLOCK"
                : "TEXT"
          const services =
            item.card.kind === "text"
              ? item.card.text.services
              : item.card.kind === "document"
                ? item.card.view.services
                : [...new Set(item.card.shared.documents.flatMap((id) => documentServices.get(id) ?? []))]
          const status = liveDraftStatus(
            statusFlagsOf(serverStatus, isDraft, fallbackFromApi, missingFallback),
            item,
            draft[item.id],
            languagesOf,
          )
          return {
            ...item,
            area,
            section,
            surface: area.id,
            services,
            itemKind,
            status,
            haystack: haystackOf(item, section.label, area.label),
          }
        }),
      ),
    )
  }, [areas, documentServices, draft, draftIds, drafts, languages, languagesOf, shared.fallenBack])

  const stewardCount = useMemo(() => allItems.filter((item) => item.surface === "STEWARD").length, [allItems])

  const scopedItems = useMemo(
    () => (filters.includeSteward ? allItems : allItems.filter((item) => item.surface !== "STEWARD")),
    [allItems, filters.includeSteward],
  )

  const searched = useTranslationSearch(query)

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
        if (nextFilters.kind !== undefined && item.itemKind !== nextFilters.kind) return false
        if (nextFilters.status !== undefined && !matchesStatus(item.status, nextFilters.status)) return false
        return true
      }),
    [],
  )

  const filteredItems = useMemo(
    () => filterWith(queryMatchedItems, filters, service),
    [filterWith, queryMatchedItems, filters, service],
  )

  const openId = state.document ?? state.text
  const open = useMemo(() => {
    if (openId !== undefined) {
      const exact = allItems.find((item) => item.id === openId)
      if (exact) return exact
    }
    return filteredItems[0]
  }, [allItems, filteredItems, openId])

  // Write the shown fallback item to the URL so edits never swap the open item out from under the admin.
  useEffect(() => {
    const hasExact = openId !== undefined && allItems.some((item) => item.id === openId)
    if (!hasExact && filteredItems.length > 0) {
      onState(openState(filteredItems[0]), { replace: true })
    }
  }, [openId, allItems, filteredItems, onState])

  const selectItem = useCallback(
    (item: WorkspaceItem) => {
      onState(openState(item))
      setListDrawerOpen(false)
      setMobileScreen("EDITOR")
    },
    [onState],
  )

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

  // Command palette jump opens the target item (turning on Steward scope if needed) in the hit's language.
  const [seen, setSeen] = useState<number | null>(null)
  if (target && seen !== target.seq) {
    setSeen(target.seq)
    setQuery("")
    if (target.language) setLanguage(target.language)
    if (target.id.startsWith("steward/") && !filters.includeSteward) {
      setFilters((current) => ({ ...current, includeSteward: true }))
    }
    setMobileScreen("EDITOR")
    setHighlight({ id: target.id, seq: target.seq, language: target.language })
  }
  const landed = useRef<number | null>(null)
  useEffect(() => {
    if (!highlight || landed.current === highlight.seq) return
    const item = allItems.find((each) => each.id === highlight.id)
    if (!item) return
    landed.current = highlight.seq
    onState(openState(item))
  }, [highlight, allItems, onState])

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
      if (filteredItems.length === 0) return
      const currentIndex = open ? filteredItems.findIndex((item) => item.id === open.id) : -1
      const nextIndex = currentIndex < 0 ? 0 : Math.min(filteredItems.length - 1, Math.max(0, currentIndex + delta))
      const next = filteredItems[nextIndex]
      if (next && next.id !== open?.id) {
        onState(openState(next), { replace: true })
      }
    },
    [filteredItems, open, onState],
  )

  const focusEditor = useCallback(() => {
    const pane = editorPaneRef.current
    if (!pane) return
    const editable = pane.querySelector<HTMLElement>(
      '[contenteditable="true"], textarea:not(:disabled), input:not(:disabled)',
    )
    if (editable) {
      editable.focus()
      setMobileScreen("EDITOR")
    }
  }, [])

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
    onState(openState(next), { replace: true })
  }, [filteredItems, open, onState, focusEditor])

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
    if (!open) return
    if (open.card.kind === "text") {
      if (shortTextError) {
        jumpToShortTextError()
        return
      }
      model.submit(open.id, openNextFiltered)
      return
    }
    if (open.card.kind === "document") {
      docSaveRef.current?.(openNextFiltered)
      return
    }
    if (model.drafts[open.id] !== undefined) return
    openNextFiltered()
  }, [model, open, openNextFiltered, shortTextError, jumpToShortTextError])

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
      } else if (!isDrawerList && isTogglePreview && previewOpen) {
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

  useShortcut({
    id: "translations.search",
    keys: "/",
    label: t("steward.texts.shortcut-search"),
    scope: "List",
    when: (event) => !hasOpenMenuOrListbox(event.target),
    run: () => {
      if (isPhone) setMobileScreen("LIST")
      else if (isDrawerList) setListDrawerOpen(true)
      else if (isTogglePreview) setPreviewOpen(false)
      focusSearch(true)
    },
  })

  useShortcut({
    id: "translations.next",
    keys: "ArrowDown",
    label: t("steward.texts.shortcut-next"),
    scope: "List",
    when: (event) => !hasOpenMenuOrListbox(event.target),
    run: () => moveSelection(1),
  })
  useShortcut({
    id: "translations.next-j",
    keys: "j",
    label: t("steward.texts.shortcut-next"),
    scope: "List",
    when: (event) => !hasOpenMenuOrListbox(event.target),
    run: () => moveSelection(1),
  })
  useShortcut({
    id: "translations.previous",
    keys: "ArrowUp",
    label: t("steward.texts.shortcut-previous"),
    scope: "List",
    when: (event) => !hasOpenMenuOrListbox(event.target),
    run: () => moveSelection(-1),
  })
  useShortcut({
    id: "translations.previous-k",
    keys: "k",
    label: t("steward.texts.shortcut-previous"),
    scope: "List",
    when: (event) => !hasOpenMenuOrListbox(event.target),
    run: () => moveSelection(-1),
  })
  useShortcut({
    id: "translations.edit",
    keys: "Enter",
    label: t("steward.texts.shortcut-edit"),
    scope: "List",
    when: (event) => Boolean(open) && isListEnterTarget(event.target, listContainerRef.current, open?.id),
    run: () => focusEditor(),
  })
  useShortcut({
    id: "translations.save-and-next",
    keys: "Mod+Enter",
    label: t("steward.texts.shortcut-save-next"),
    scope: "Editor",
    allowInInput: true,
    when: () => Boolean(open),
    run: () => saveAndNext(),
  })

  useShortcut({
    id: "translations.back",
    keys: "Escape",
    label: t("steward.texts.shortcut-back"),
    scope: "Editor",
    allowInInput: true,
    when: () => {
      const active = document.activeElement
      return (
        active === searchInputRef.current ||
        (active instanceof HTMLElement && Boolean(editorPaneRef.current?.contains(active)))
      )
    },
    run: () => returnToList(),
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
      return block && (() => selectItem(block))
    },
    [allItems, selectItem],
  )

  const usesOf = (item: WorkspaceItem): BlockUses | undefined => {
    if (item.card.kind === "shared") return { texts: [], documents: item.card.shared.documents }
    const key = blockKey(item)
    return key === undefined ? undefined : (texts.uses[key] ?? NO_USES)
  }

  const findItem = (id: string) => allItems.find((item) => item.id === id) ?? id

  const listNode = (
    <TranslationsList
      scopedItems={queryMatchedItems}
      filteredItems={filteredItems}
      availableServices={availableServices}
      service={service}
      onService={handleService}
      stewardCount={stewardCount}
      selectedId={open?.id}
      query={query}
      onQuery={setQuery}
      filters={filters}
      onFilters={handleFilters}
      onSelect={selectItem}
      onSearchKeyDown={handleSearchKeyDown}
      searchInputRef={searchInputRef}
      listContainerRef={listContainerRef}
    />
  )

  const openTextLanguages = useMemo(() => {
    if (!open || open.card.kind !== "text") return languages
    return model.languagesOf(open.card.text.entry.bundle)
  }, [open, languages, model])

  const previewLanguage = useMemo(() => {
    if (!open) return language
    if (open.card.kind === "text") {
      return openTextLanguages.includes(language) ? language : ENGLISH
    }
    return editedIn(open, language)
  }, [open, openTextLanguages, language])

  const openDraftCount = useMemo(() => {
    if (!open || open.card.kind !== "text") return 0
    const entryDraft = model.draft[open.id]
    return entryDraft ? Object.keys(entryDraft).length : 0
  }, [open, model.draft])

  const sharedBase = useMemo(() => {
    if (!open || open.card.kind !== "shared") return undefined
    const list = documents?.documents ?? []
    const sharedPart = open.card.shared
    return list.find((view) => sharedPart.documents.includes(documentId(view.declaration))) ?? list[0]
  }, [open, documents])

  const previewPaneContent = open ? (
    <TranslationsPreviewPane
      open={open}
      model={model}
      service={service}
      languages={languages}
      openTextLanguages={openTextLanguages}
      previewLanguage={previewLanguage}
      onLanguage={setLanguage}
      openBlock={openBlock}
      sharedBase={sharedBase}
      isPhone={isPhone}
    />
  ) : null

  const editorPaneContent = open ? (
    <article
      ref={editorPaneRef}
      aria-label={open.name}
      className="flex h-full min-h-0 min-w-0 flex-1 flex-col bg-background"
    >
      <div className="flex shrink-0 flex-col gap-1.5 border-b border-border px-4 py-2.5">
        <div className="flex min-w-0 items-center gap-2">
          {!isPhone && isDrawerList ? (
            <Button type="button" variant="outline" size="xs" onClick={() => setListDrawerOpen(true)}>
              <ListIcon aria-hidden />
              {t("steward.texts.open-list")}
            </Button>
          ) : null}
          <h2 className="min-w-0 flex-1 truncate text-heading font-semibold text-foreground">{open.name}</h2>
          {open.card.kind !== "text" && !inEnglishOnly(open) ? (
            <LanguageToggle languages={languages} language={language} onLanguage={setLanguage} />
          ) : null}
          {!isPhone && isTogglePreview ? (
            <Button type="button" variant="outline" size="xs" onClick={() => setPreviewOpen((shown) => !shown)}>
              {previewOpen ? <EyeSlashIcon aria-hidden /> : <EyeIcon aria-hidden />}
              {t("steward.texts.preview")}
            </Button>
          ) : null}
        </div>
        <div className="flex min-w-0 flex-wrap items-center gap-x-2 gap-y-1">
          <Trail labels={[open.area.label, open.section.label, ...open.trail].filter((label) => label !== "")} />
          <ItemMarks model={model} item={open} language={previewLanguage} uses={usesOf(open)} />
        </div>
      </div>

      {(() => {
        const scrollAndBar = (
          <>
            <div data-slot="translations-editor-scroll" className="min-h-0 flex-1 overflow-y-auto p-4">
              <div className="flex min-w-0 flex-col gap-4">
                {model.notices}
                <UsedInLinks
                  label={t("steward.texts.used-in")}
                  links={(() => {
                    const uses = usesOf(open)
                    return uses ? [...uses.texts, ...uses.documents].map(findItem) : []
                  })()}
                  onOpen={selectItem}
                />
                <OpenBlock value={openBlock}>
                  {(() => {
                    const card = open.card
                    if (card.kind === "shared") {
                      return (
                        <SharedPartEditor
                          key={open.id}
                          shared={card.shared}
                          draft={sharedPartFor(model, card)}
                          language={language}
                          onDraft={(next) =>
                            model.setDocumentDraft(
                              open.id,
                              next && JSON.stringify(next) !== JSON.stringify(card.shared.part)
                                ? { parts: [next] }
                                : undefined,
                            )
                          }
                        />
                      )
                    }
                    if (card.kind === "document") {
                      return (
                        <DocumentEditor
                          key={open.id}
                          view={card.view}
                          draft={documentFor(model, card)}
                          language={editedIn(open, language)}
                          hideActions
                          onDraft={(next) =>
                            model.setDocumentDraft(
                              open.id,
                              next && JSON.stringify(next) !== JSON.stringify(documentOf(card.view)) ? next : undefined,
                            )
                          }
                        />
                      )
                    }
                    return (
                      <ShortTextEditor
                        key={open.id}
                        entry={card.text.entry}
                        path={card.text.path}
                        languages={openTextLanguages}
                        colours={model.colours}
                        draft={model.draft[open.id]}
                        status={card.text.status}
                        highlight={highlight?.id === open.id ? highlight : null}
                        fallbacks={model.shared.fallenBack.get(open.id) ?? []}
                        takingOver={model.takingOver}
                        onChange={(changedLanguage, value) => model.set(open.id, changedLanguage, value)}
                        onTakeOver={model.takeOverOf(card.text.entry)}
                        onActiveLanguage={setLanguage}
                        onErrorChange={setShortTextError}
                      />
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
              docSaveRef={docSaveRef}
            />
          </>
        )
        return open.card.kind === "document" ? (
          <section aria-label={open.name} className="flex min-h-0 flex-1 flex-col">
            {scrollAndBar}
          </section>
        ) : (
          scrollAndBar
        )
      })()}
    </article>
  ) : (
    <div className="flex h-full flex-1 items-center justify-center p-6">
      <EmptyState title={t("steward.texts.none-open")} />
    </div>
  )

  return (
    <div className="flex h-translations-workspace min-h-0 flex-col overflow-hidden rounded-lg border border-border bg-background">
      {isPhone ? (
        <>
          <div className="flex shrink-0 items-center justify-between gap-2 border-b border-border bg-card px-3 py-2">
            <Segmented
              value={mobileScreen}
              onChange={setMobileScreen}
              ariaLabel={t("steward.shell.page", { page: "translations" })}
              className="w-full"
              options={[
                { value: "LIST", label: t("steward.texts.open-list") },
                { value: "EDITOR", label: t("steward.texts.editor"), disabled: !open },
                { value: "PREVIEW", label: t("steward.texts.preview"), disabled: !open },
              ]}
            />
          </div>
          <div className="flex min-h-0 flex-1 flex-col overflow-hidden">
            {mobileScreen === "LIST" ? listNode : mobileScreen === "EDITOR" ? editorPaneContent : previewPaneContent}
          </div>
        </>
      ) : (
        <SplitView
          className="min-h-0 flex-1"
          sidebar={
            isDrawerList ? undefined : isTogglePreview && previewOpen && previewPaneContent ? (
              <div className="flex h-full min-h-0 w-translations-preview flex-col">{previewPaneContent}</div>
            ) : (
              <div className="flex h-full min-h-0 w-translations-list flex-col">{listNode}</div>
            )
          }
          inspector={
            previewPaneContent && (!isTogglePreview || (isDrawerList && previewOpen)) ? (
              <div className="flex h-80 min-h-0 w-full flex-col lg:h-full lg:w-translations-preview">
                {previewPaneContent}
              </div>
            ) : undefined
          }
        >
          {editorPaneContent}
        </SplitView>
      )}

      {!isPhone && isDrawerList ? (
        <ResponsiveDialog open={listDrawerOpen} onOpenChange={setListDrawerOpen}>
          <ResponsiveDialogContent showCloseButton={false} className="flex h-list flex-col p-0 sm:max-w-md">
            <ResponsiveDialogHeader className="sr-only">
              <ResponsiveDialogTitle>{t("steward.shell.page", { page: "translations" })}</ResponsiveDialogTitle>
            </ResponsiveDialogHeader>
            {listNode}
          </ResponsiveDialogContent>
        </ResponsiveDialog>
      ) : null}
    </div>
  )
}
