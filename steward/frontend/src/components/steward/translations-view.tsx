import { useCallback, useEffect, useMemo, useRef, useState, type KeyboardEvent, type ReactNode } from "react"
import { EyeIcon, EyeSlashIcon, ListIcon } from "@/components/ui/icons"

import type { BlockUses, DocumentList, MessageTexts } from "@/lib/api"
import { setDraftValue } from "@/lib/drafts"
import { documentId, documentOf } from "@/lib/documents"
import { ENGLISH, type Language } from "@/lib/message-text"
import { useTranslationSearch } from "@/lib/queries"
import { useShortcut } from "@/lib/shortcuts"
import { isBuildingBlock } from "@/lib/text-places"
import { t } from "@/lib/texts"
import { areasOf, hitItemId, type Item, untranslated } from "@/lib/translation-items"
import { DocumentEditor } from "@/components/steward/document-editor"
import { DocumentSaveBar, type DocumentSaveHandle } from "@/components/steward/document-save-bar"
import { LanguageToggle } from "@/components/steward/document-fields"
import { EmptyState } from "@/components/steward/empty-state"
import { ShortcutKeys } from "@/components/steward/kbd"
import { DocumentPreview } from "@/components/steward/message-editor/document-preview"
import { OpenBlock } from "@/components/steward/message-editor/preview"
import { ShortTextEditor, ShortTextPreview } from "@/components/steward/message-editor/short-text-editor"
import { SaveBar } from "@/components/steward/save-bar"
import { Segmented } from "@/components/steward/segmented"
import type { Highlight, Target } from "@/components/steward/settings-view"
import { SharedPartEditor } from "@/components/steward/shared-parts"
import { SplitView } from "@/components/steward/split-view"
import { Hint } from "@/components/steward/status"
import { TEXTS_FILE, useTextsModel } from "@/components/steward/texts"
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
  type ListFilters,
  type WorkspaceItem,
} from "@/components/steward/translations-list"
import { Badge } from "@/components/ui/badge"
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

function blockKey(item: Item): string | undefined {
  return item.card.kind === "text" && isBuildingBlock(item.card.text.entry) ? item.card.text.entry.key : undefined
}

function openState(item: WorkspaceItem): TranslationsState {
  return item.card.kind !== "text"
    ? { area: item.area.id, document: item.id, text: undefined }
    : { area: item.area.id, document: undefined, text: item.id }
}

function inEnglishOnly(item: Item): boolean {
  return item.card.kind === "document" && item.card.view.declaration.englishOnly
}

function editedIn(item: Item, language: Language): Language {
  return inEnglishOnly(item) ? ENGLISH : language
}

/** Tracks a media query. Using `max-width` keeps jsdom (where `matchMedia` always returns false) on desktop layout. */
function useMaxWidth(maxPx: number): boolean {
  const query = `(max-width: ${maxPx}px)`
  const [matches, setMatches] = useState(() =>
    typeof window !== "undefined" && typeof window.matchMedia === "function" ? window.matchMedia(query).matches : false,
  )
  useEffect(() => {
    if (typeof window === "undefined" || typeof window.matchMedia !== "function") return undefined
    const media = window.matchMedia(query)
    const update = () => setMatches(media.matches)
    update()
    media.addEventListener("change", update)
    return () => media.removeEventListener("change", update)
  }, [query])
  return matches
}

/**
 * Viewport-filling three-pane Translations workspace: virtualised 32 px list with filters and instant search,
 * dual-language short-text editor or document editor, and docked live preview.
 */
export function TranslationsView({
  texts,
  documents,
  service,
  serviceFilter,
  state,
  onState,
  target,
}: {
  texts: MessageTexts
  documents: DocumentList | undefined
  service: string | undefined
  serviceFilter: ReactNode
  state: TranslationsState
  onState: (next: TranslationsState) => void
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
          const fallbackFromApi =
            shared.fallenBack.has(item.id) || (item.card.kind === "document" && item.card.view.outdated)
          const itemKind: WorkspaceItem["itemKind"] =
            item.card.kind === "document"
              ? "DOCUMENT"
              : item.card.kind === "shared" || isBuildingBlock(item.card.text.entry)
                ? "BLOCK"
                : "TEXT"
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
            itemKind,
            status,
            haystack: haystackOf(item, section.label, area.label),
          }
        }),
      ),
    )
  }, [areas, draft, draftIds, drafts, languages, languagesOf, shared.fallenBack])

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

  const filteredItems = useMemo(() => {
    return queryMatchedItems.filter((item) => {
      if (filters.surface !== undefined && item.surface !== filters.surface) return false
      if (filters.kind !== undefined && item.itemKind !== filters.kind) return false
      if (filters.status !== undefined && !matchesStatus(item.status, filters.status)) return false
      return true
    })
  }, [queryMatchedItems, filters])

  const openId = state.document ?? state.text
  const open = useMemo(() => {
    if (openId !== undefined) {
      const exact = allItems.find((item) => item.id === openId)
      if (exact) return exact
    }
    return filteredItems[0]
  }, [allItems, filteredItems, openId])

  const selectItem = useCallback(
    (item: WorkspaceItem) => {
      onState(openState(item))
      setListDrawerOpen(false)
      setMobileScreen("EDITOR")
    },
    [onState],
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
      if (filteredItems[0].id !== open?.id) {
        onState(openState(filteredItems[0]))
      }
    }
  }, [query, filteredItems, open?.id, onState])

  const moveSelection = useCallback(
    (delta: -1 | 1) => {
      if (filteredItems.length === 0) return
      const currentIndex = open ? filteredItems.findIndex((item) => item.id === open.id) : -1
      const nextIndex = currentIndex < 0 ? 0 : Math.min(filteredItems.length - 1, Math.max(0, currentIndex + delta))
      const next = filteredItems[nextIndex]
      if (next && next.id !== open?.id) {
        onState(openState(next))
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

  const openNextFiltered = useCallback(() => {
    if (filteredItems.length === 0) return
    const currentIndex = open ? filteredItems.findIndex((item) => item.id === open.id) : -1
    const nextIndex = currentIndex >= 0 && currentIndex + 1 < filteredItems.length ? currentIndex + 1 : 0
    const next = filteredItems[nextIndex]
    if (next) onState(openState(next))
  }, [filteredItems, open, onState])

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

  const returnToList = useCallback(() => {
    const active = document.activeElement
    if (active instanceof HTMLElement && editorPaneRef.current?.contains(active)) {
      active.blur()
      searchInputRef.current?.focus()
      setMobileScreen("LIST")
      return
    }
    if (active === searchInputRef.current) {
      if (query !== "") {
        setQuery("")
      } else {
        searchInputRef.current?.blur()
      }
    }
  }, [query])

  // Register all Translations keyboard shortcuts in the central registry (lib/shortcuts.ts).
  useShortcut({
    id: "translations.search",
    keys: "/",
    label: t("steward.texts.shortcut-search"),
    scope: "List",
    run: () => {
      if (isDrawerList) setListDrawerOpen(true)
      else if (isTogglePreview) setPreviewOpen(false)
      setMobileScreen("LIST")
      searchInputRef.current?.focus()
      searchInputRef.current?.select()
    },
  })

  useShortcut({
    id: "translations.next",
    keys: "ArrowDown",
    label: t("steward.texts.shortcut-next"),
    scope: "List",
    run: () => moveSelection(1),
  })
  useShortcut({
    id: "translations.next-j",
    keys: "j",
    label: t("steward.texts.shortcut-next"),
    scope: "List",
    run: () => moveSelection(1),
  })
  useShortcut({
    id: "translations.previous",
    keys: "ArrowUp",
    label: t("steward.texts.shortcut-previous"),
    scope: "List",
    run: () => moveSelection(-1),
  })
  useShortcut({
    id: "translations.previous-k",
    keys: "k",
    label: t("steward.texts.shortcut-previous"),
    scope: "List",
    run: () => moveSelection(-1),
  })
  useShortcut({
    id: "translations.edit",
    keys: "Enter",
    label: t("steward.texts.shortcut-edit"),
    scope: "List",
    when: () => Boolean(open),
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
      stewardCount={stewardCount}
      selectedId={open?.id}
      query={query}
      onQuery={setQuery}
      filters={filters}
      onFilters={setFilters}
      serviceFilter={serviceFilter}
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
    <div data-slot="translations-preview-pane" className="flex h-full min-h-0 flex-col bg-background">
      <div className="flex h-page-head shrink-0 items-center justify-between gap-2 border-b border-border px-4">
        <span className="text-label font-medium text-foreground">{t("steward.texts.live-preview")}</span>
        {open.card.kind === "document" && inEnglishOnly(open) ? (
          <Badge variant="outline" className="text-badge text-muted-foreground">
            EN
          </Badge>
        ) : open.card.kind === "text" || isPhone ? (
          <LanguageToggle
            languages={open.card.kind === "text" ? openTextLanguages : languages}
            language={previewLanguage}
            onLanguage={setLanguage}
          />
        ) : null}
      </div>
      <div className="min-h-0 flex-1 overflow-y-auto p-4">
        <OpenBlock value={openBlock}>
          {open.card.kind === "text" ? (
            <ShortTextPreview
              entry={open.card.text.entry}
              path={open.card.text.path}
              service={service}
              colours={model.colours}
              places={model.shared.places}
              draft={model.draft[open.id]}
              previews={open.card.text.previews}
              language={previewLanguage}
            />
          ) : open.card.kind === "document" ? (
            <DocumentPreview
              declaration={open.card.view.declaration}
              game={open.card.view.game}
              document={documentFor(model, open.card)}
              language={previewLanguage}
            />
          ) : sharedBase ? (
            <DocumentPreview
              declaration={sharedBase.declaration}
              game={sharedBase.game}
              document={{ parts: [sharedPartFor(model, open.card)] }}
              language={previewLanguage}
            />
          ) : (
            <EmptyState title={t("steward.texts.live-preview")} />
          )}
        </OpenBlock>
      </div>
    </div>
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

            {open.card.kind === "text" ? (
              <SaveBar
                changes={openDraftCount}
                saving={model.save.isPending}
                error={shortTextError?.message}
                onJumpToError={shortTextError ? jumpToShortTextError : undefined}
                onDiscard={() => setDraftValue(TEXTS_FILE, open.id, undefined)}
                onSave={() => model.submit(open.id)}
                saveLabel={t("steward.document-editor.save")}
                discardLabel={t("steward.document-editor.discard")}
                extraActions={
                  <Hint
                    tip={
                      <span className="inline-flex items-center gap-1.5">
                        <span>{t("steward.texts.shortcut-save-next")}</span>
                        <ShortcutKeys keys="Mod+Enter" />
                      </span>
                    }
                  >
                    <Button
                      type="button"
                      variant="secondary"
                      size="sm"
                      disabled={openDraftCount === 0 || model.save.isPending || Boolean(shortTextError)}
                      onClick={saveAndNext}
                    >
                      {t("steward.texts.save-and-next")}
                    </Button>
                  </Hint>
                }
              />
            ) : open.card.kind === "document" ? (
              (() => {
                const docCard = open.card
                return (
                  <DocumentSaveBar
                    key={open.id}
                    view={docCard.view}
                    draft={documentFor(model, docCard)}
                    language={editedIn(open, language)}
                    onDraft={(next) =>
                      model.setDocumentDraft(
                        open.id,
                        next && JSON.stringify(next) !== JSON.stringify(documentOf(docCard.view)) ? next : undefined,
                      )
                    }
                    onSaveAndNext={saveAndNext}
                    saveHandleRef={docSaveRef}
                  />
                )
              })()
            ) : null}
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
              ariaLabel={t("steward.texts.areas")}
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
              <ResponsiveDialogTitle>{t("steward.texts.areas")}</ResponsiveDialogTitle>
            </ResponsiveDialogHeader>
            {listNode}
          </ResponsiveDialogContent>
        </ResponsiveDialog>
      ) : null}
    </div>
  )
}
