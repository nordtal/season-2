import { useCallback, useEffect, useRef, type RefObject } from "react"
import type { DocumentView } from "@/lib/api"
import { setDraftValue } from "@/lib/drafts"
import { documentOf } from "@/lib/documents"
import { ENGLISH, type Language } from "@/lib/message-text"
import { t } from "@/lib/texts"
import { isBuildingBlock } from "@/lib/text-places"
import type { Item } from "@/lib/translation-items"
import { DocumentSaveBar, type DocumentSaveHandle } from "@/components/steward/document-save-bar"
import { LanguageToggle } from "@/components/steward/document-fields"
import { EmptyState } from "@/components/steward/empty-state"
import { ShortcutKeys } from "@/components/steward/kbd"
import { DocumentPreview } from "@/components/steward/message-editor/document-preview"
import { OpenBlock } from "@/components/steward/message-editor/preview"
import { ShortTextPreview } from "@/components/steward/message-editor/short-text-editor"
import { SaveBar } from "@/components/steward/save-bar"
import { Hint } from "@/components/steward/status"
import { TEXTS_FILE, type TextsModel } from "@/components/steward/texts"
import { documentFor, sharedPartFor, type WorkspaceItem } from "@/components/steward/translations-list"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"

/** The key of a building block item, or undefined for other items. */
export function blockKey(item: Item): string | undefined {
  return item.card.kind === "text" && isBuildingBlock(item.card.text.entry) ? item.card.text.entry.key : undefined
}

/** Route search state that opens `item`. */
export function openState(item: WorkspaceItem): { area?: string; document?: string; text?: string } {
  return item.card.kind !== "text"
    ? { area: item.area.id, document: item.id, text: undefined }
    : { area: item.area.id, document: undefined, text: item.id }
}

/** Whether the open item is a document limited to English. */
export function inEnglishOnly(item: Item): boolean {
  return item.card.kind === "document" && item.card.view.declaration.englishOnly
}

/** The language edited for `item`, clamped to English for English-only documents. */
export function editedIn(item: Item, language: Language): Language {
  return inEnglishOnly(item) ? ENGLISH : language
}

/** Whether a floating menu, listbox, select or popover is currently open or owns `eventTarget`. */
export function hasOpenMenuOrListbox(eventTarget: EventTarget | null): boolean {
  if (
    typeof document !== "undefined" &&
    document.querySelector(
      '[role="listbox"], [role="menu"], [data-slot="select-content"], [data-slot="dropdown-menu-content"], [data-slot="popover-content"]',
    ) !== null
  ) {
    return true
  }
  return (
    eventTarget instanceof HTMLElement &&
    Boolean(
      eventTarget.closest(
        '[role="listbox"], [role="menu"], [role="combobox"][aria-expanded="true"], [aria-haspopup][aria-expanded="true"]',
      ),
    )
  )
}

/** Whether Enter on `eventTarget` should move focus into the open item's editor instead of activating a control. */
export function isListEnterTarget(
  eventTarget: EventTarget | null,
  listContainer: HTMLElement | null,
  openId: string | undefined,
): boolean {
  if (hasOpenMenuOrListbox(eventTarget)) return false
  if (eventTarget === document.body || eventTarget === document.documentElement) return true
  if (!(eventTarget instanceof HTMLElement)) return false
  const list = listContainer?.querySelector('[data-slot="translations-virtual-list"]')
  if (!list?.contains(eventTarget)) return false
  const row = eventTarget.closest<HTMLElement>("[data-row-id]")
  if (row) return row.dataset.rowId === openId
  return eventTarget === list
}

/** Focuses the list search input immediately when mounted, or as soon as `listVisible` mounts it. */
export function useSearchFocus(listVisible: boolean, inputRef: RefObject<HTMLInputElement | null>) {
  const pendingRef = useRef<{ select: boolean } | null>(null)

  useEffect(() => {
    const pending = pendingRef.current
    if (!listVisible || !pending) return
    const input = inputRef.current
    if (!input) return
    pendingRef.current = null
    input.focus()
    if (pending.select) input.select()
  }, [listVisible, inputRef])

  return useCallback(
    (select: boolean) => {
      const input = inputRef.current
      if (input) {
        pendingRef.current = null
        input.focus()
        if (select) input.select()
      } else {
        pendingRef.current = { select }
      }
    },
    [inputRef],
  )
}

/** Docked live preview pane for the currently open text, document or shared part. */
export function TranslationsPreviewPane({
  open,
  model,
  service,
  languages,
  openTextLanguages,
  previewLanguage,
  onLanguage,
  openBlock,
  sharedBase,
  isPhone,
}: {
  open: WorkspaceItem
  model: TextsModel
  service: string | undefined
  languages: Language[]
  openTextLanguages: Language[]
  previewLanguage: Language
  onLanguage: (next: Language) => void
  openBlock: (key: string) => (() => void) | undefined
  sharedBase: DocumentView | undefined
  isPhone: boolean
}) {
  return (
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
            onLanguage={onLanguage}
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
  )
}

/** Docked save bar for the currently open text or document in the Translations editor pane. */
export function TranslationsSaveBar({
  open,
  model,
  language,
  openDraftCount,
  shortTextError,
  onJumpToError,
  onSaveAndNext,
  docSaveRef,
}: {
  open: WorkspaceItem
  model: TextsModel
  language: Language
  openDraftCount: number
  shortTextError: { language: Language; message: string } | null
  onJumpToError: () => void
  onSaveAndNext: () => void
  docSaveRef: RefObject<DocumentSaveHandle | null>
}) {
  if (open.card.kind === "text") {
    return (
      <SaveBar
        changes={openDraftCount}
        saving={model.save.isPending}
        error={shortTextError?.message}
        onJumpToError={shortTextError ? onJumpToError : undefined}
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
              onClick={onSaveAndNext}
            >
              {t("steward.texts.save-and-next")}
            </Button>
          </Hint>
        }
      />
    )
  }
  if (open.card.kind === "document") {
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
        onSaved={(sent) => model.clearDocumentDraftIfUnchanged(open.id, sent)}
        onSaveAndNext={onSaveAndNext}
        saveHandleRef={docSaveRef}
      />
    )
  }
  return null
}
