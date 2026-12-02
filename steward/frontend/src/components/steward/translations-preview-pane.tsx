import { useCallback, useEffect, useRef, type ReactNode, type RefObject } from "react"
import { ListIcon } from "@/components/ui/icons"
import type { AdminBlockDraft, DocumentProblem } from "@/lib/api"
import type { PartPath } from "@/lib/document-edit"
import { setDraftValue } from "@/lib/drafts"
import { documentOf } from "@/lib/documents"
import { ENGLISH, type Language } from "@/lib/message-text"
import { useShortcut } from "@/lib/shortcuts"
import { t } from "@/lib/texts"
import { isBuildingBlock } from "@/lib/text-places"
import type { Item } from "@/lib/translation-items"
import { AdminBlockEditor, AdminBlockPreview } from "@/components/steward/building-blocks"
import { DocumentSaveBar, type DocumentSaveHandle } from "@/components/steward/document-save-bar"
import { LanguageToggle } from "@/components/steward/document-fields"
import { ShortcutKeys } from "@/components/steward/kbd"
import { DocumentPreview } from "@/components/steward/message-editor/document-preview"
import { OpenBlock } from "@/components/steward/message-editor/preview"
import { ShortTextPreview } from "@/components/steward/message-editor/short-text-editor"
import { SaveBar } from "@/components/steward/save-bar"
import { Segmented } from "@/components/steward/segmented"
import { SplitView } from "@/components/steward/split-view"
import { Hint } from "@/components/steward/status"
import { TEXTS_FILE, type TextsModel } from "@/components/steward/texts"
import { documentFor, type WorkspaceItem } from "@/components/steward/translations-list"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
} from "@/components/ui/responsive-dialog"

/** The key of a building block item, or undefined for other items. */
export function blockKey(item: {
  card?: Item["card"]
  customBlock?: WorkspaceItem["customBlock"]
}): string | undefined {
  if (item.customBlock) return item.customBlock.key
  return item.card?.kind === "text" && isBuildingBlock(item.card.text.entry) ? item.card.text.entry.key : undefined
}

/** Route search state that opens `item`. */
export function openState(item: WorkspaceItem): { area?: string; document?: string; text?: string } {
  return item.card?.kind === "document"
    ? { area: item.area.id, document: item.id, text: undefined }
    : { area: item.area.id, document: undefined, text: item.id }
}

/** Whether the open item is a document limited to English. */
export function inEnglishOnly(item: { card?: Item["card"] }): boolean {
  return item.card?.kind === "document" && item.card.view.declaration.englishOnly
}

/** The language edited for `item`, clamped to English for English-only documents. */
export function editedIn(item: { card?: Item["card"] }, language: Language): Language {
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

/** Docked live preview pane for the currently open text or document. */
export function TranslationsPreviewPane({
  open,
  model,
  service,
  languages,
  openTextLanguages,
  previewLanguage,
  adminBlockDraft,
  onLanguage,
  openBlock,
}: {
  open: WorkspaceItem
  model: TextsModel
  service: string | undefined
  languages: Language[]
  openTextLanguages: Language[]
  previewLanguage: Language
  adminBlockDraft?: AdminBlockDraft
  onLanguage: (next: Language) => void
  openBlock: (key: string) => (() => void) | undefined
}) {
  return (
    <div data-slot="translations-preview-pane" className="flex h-full min-h-0 flex-col bg-background">
      <div className="flex h-page-head shrink-0 items-center justify-between gap-2 border-b border-border px-4">
        <span className="text-label font-medium text-foreground">{t("steward.texts.live-preview")}</span>
        {open.card?.kind === "document" && inEnglishOnly(open) ? (
          <Badge variant="outline" className="text-badge text-muted-foreground">
            EN
          </Badge>
        ) : (
          <LanguageToggle
            languages={open.card?.kind === "text" ? openTextLanguages : languages}
            language={previewLanguage}
            onLanguage={onLanguage}
          />
        )}
      </div>
      <div className="min-h-0 flex-1 overflow-y-auto p-4">
        <OpenBlock value={openBlock}>
          {open.customBlock ? (
            <AdminBlockPreview block={open.customBlock} draft={adminBlockDraft} language={previewLanguage} />
          ) : open.card?.kind === "text" ? (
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
          ) : open.card ? (
            <DocumentPreview
              declaration={open.card.view.declaration}
              game={open.card.view.game}
              document={documentFor(model, open.card)}
              language={previewLanguage}
            />
          ) : null}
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
  onDocSaveProblems,
  onJumpToDocPart,
  docSaveRef,
}: {
  open: WorkspaceItem
  model: TextsModel
  language: Language
  openDraftCount: number
  shortTextError: { language: Language; message: string } | null
  onJumpToError: () => void
  onSaveAndNext: () => void
  onDocSaveProblems?: (problems: readonly DocumentProblem[]) => void
  onJumpToDocPart?: (path: PartPath) => void
  docSaveRef: RefObject<DocumentSaveHandle | null>
}) {
  if (open.customBlock || !open.card) return null
  if (open.card.kind === "text") {
    return (
      <SaveBar
        scope={{ file: TEXTS_FILE, label: t("steward.shell.page", { page: "translations" }) }}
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
        draftRevision={model.documentDraftRevision(open.id)}
        draft={documentFor(model, docCard)}
        language={editedIn(open, language)}
        onDraft={(next) =>
          model.setDocumentDraft(
            open.id,
            next && JSON.stringify(next) !== JSON.stringify(documentOf(docCard.view)) ? next : undefined,
            docCard.view.revision,
          )
        }
        onSaved={(sent, revision) => model.clearDocumentDraftIfUnchanged(open.id, sent, revision)}
        onSaveAndNext={onSaveAndNext}
        onSaveProblems={onDocSaveProblems}
        onJumpToPart={onJumpToDocPart}
        saveHandleRef={docSaveRef}
      />
    )
  }
  return null
}

/** Registers the Translations workspace keyboard shortcuts (`/` search, arrows/J/K, Enter, Mod+Enter, Escape). */
export function useTranslationsShortcuts({
  hasOpen,
  openId,
  searchInputRef,
  listContainerRef,
  editorPaneRef,
  onSearch,
  onMove,
  onFocusEditor,
  onSaveAndNext,
  onReturnToList,
}: {
  hasOpen: boolean
  openId: string | undefined
  searchInputRef: RefObject<HTMLInputElement | null>
  listContainerRef: RefObject<HTMLDivElement | null>
  editorPaneRef: RefObject<HTMLDivElement | null>
  onSearch: () => void
  onMove: (delta: -1 | 1) => void
  onFocusEditor: () => void
  onSaveAndNext: () => void
  onReturnToList: () => void
}) {
  useShortcut({
    id: "translations.search",
    keys: "/",
    label: t("steward.texts.shortcut-search"),
    scope: "List",
    when: (event) => !hasOpenMenuOrListbox(event.target),
    run: onSearch,
  })
  useShortcut({
    id: "translations.next",
    keys: "ArrowDown",
    label: t("steward.texts.shortcut-next"),
    scope: "List",
    when: (event) => !hasOpenMenuOrListbox(event.target),
    run: () => onMove(1),
  })
  useShortcut({
    id: "translations.next-j",
    keys: "j",
    label: t("steward.texts.shortcut-next"),
    scope: "List",
    when: (event) => !hasOpenMenuOrListbox(event.target),
    run: () => onMove(1),
  })
  useShortcut({
    id: "translations.previous",
    keys: "ArrowUp",
    label: t("steward.texts.shortcut-previous"),
    scope: "List",
    when: (event) => !hasOpenMenuOrListbox(event.target),
    run: () => onMove(-1),
  })
  useShortcut({
    id: "translations.previous-k",
    keys: "k",
    label: t("steward.texts.shortcut-previous"),
    scope: "List",
    when: (event) => !hasOpenMenuOrListbox(event.target),
    run: () => onMove(-1),
  })
  useShortcut({
    id: "translations.edit",
    keys: "Enter",
    label: t("steward.texts.shortcut-edit"),
    scope: "List",
    when: (event) => hasOpen && isListEnterTarget(event.target, listContainerRef.current, openId),
    run: onFocusEditor,
  })
  useShortcut({
    id: "translations.save-and-next",
    keys: "Mod+Enter",
    label: t("steward.texts.shortcut-save-next"),
    scope: "Editor",
    allowInInput: true,
    when: () => hasOpen,
    run: onSaveAndNext,
  })
  useShortcut({
    id: "translations.back",
    keys: "Escape",
    label: t("steward.texts.shortcut-back"),
    scope: "Editor",
    allowInInput: true,
    when: (event) => {
      if (event.defaultPrevented || hasOpenMenuOrListbox(event.target)) return false
      const active = document.activeElement
      return (
        active === searchInputRef.current ||
        (active instanceof HTMLElement && Boolean(editorPaneRef.current?.contains(active)))
      )
    },
    run: onReturnToList,
  })
}

/** Standalone editor pane for creating a new custom building block (`snippets.*`). */
export function NewBlockPane({
  editorPaneRef,
  showListButton,
  onOpenList,
  languages,
  onActiveLanguage,
  onSaved,
  onCancelCreate,
  resolveLabel,
  onOpenId,
}: {
  editorPaneRef: RefObject<HTMLDivElement | null>
  showListButton: boolean
  onOpenList: () => void
  languages: Language[]
  onActiveLanguage: (language: Language) => void
  onSaved: (savedKey: string) => void
  onCancelCreate: () => void
  resolveLabel: (id: string) => string
  onOpenId: (id: string) => void
}) {
  return (
    <article
      ref={editorPaneRef}
      aria-label={t("steward.texts.new-block")}
      className="flex h-full min-h-0 min-w-0 flex-1 flex-col bg-background"
    >
      <div className="flex shrink-0 flex-col gap-1.5 border-b border-border px-4 py-2.5">
        <div className="flex min-w-0 items-center gap-2">
          {showListButton ? (
            <Button type="button" variant="outline" size="xs" onClick={onOpenList}>
              <ListIcon aria-hidden />
              {t("steward.texts.open-list")}
            </Button>
          ) : null}
          <h2 className="min-w-0 flex-1 truncate text-heading font-semibold text-foreground">
            {t("steward.texts.new-block")}
          </h2>
          <Button type="button" variant="ghost" size="xs" onClick={onCancelCreate}>
            {t("steward.form.cancel")}
          </Button>
        </div>
      </div>
      <AdminBlockEditor
        block={undefined}
        languages={languages}
        onActiveLanguage={onActiveLanguage}
        onSaved={onSaved}
        onCancelCreate={onCancelCreate}
        resolveLabel={resolveLabel}
        onOpenId={onOpenId}
      />
    </article>
  )
}

export type MobileScreen = "LIST" | "EDITOR" | "PREVIEW"

/** Responsive three-pane shell shared by Translations: SplitView on desktop, drawer on tablet, segmented on phone. */
export function TranslationsWorkspaceShell({
  isPhone,
  isDrawerList,
  isTogglePreview,
  previewOpen,
  listDrawerOpen,
  onListDrawerOpenChange,
  mobileScreen,
  onMobileScreenChange,
  hasEditor,
  hasPreview,
  listNode,
  editorNode,
  previewNode,
}: {
  isPhone: boolean
  isDrawerList: boolean
  isTogglePreview: boolean
  previewOpen: boolean
  listDrawerOpen: boolean
  onListDrawerOpenChange: (open: boolean) => void
  mobileScreen: MobileScreen
  onMobileScreenChange: (screen: MobileScreen) => void
  hasEditor: boolean
  hasPreview: boolean
  listNode: ReactNode
  editorNode: ReactNode
  previewNode: ReactNode
}) {
  return (
    <div className="flex h-translations-workspace min-h-0 flex-col overflow-hidden rounded-lg border border-border bg-background">
      {isPhone ? (
        <>
          <div className="flex shrink-0 items-center justify-between gap-2 border-b border-border bg-card px-3 py-2">
            <Segmented
              value={mobileScreen}
              onChange={onMobileScreenChange}
              ariaLabel={t("steward.shell.page", { page: "translations" })}
              fullWidth
              options={[
                { value: "LIST", label: t("steward.texts.open-list") },
                { value: "EDITOR", label: t("steward.texts.editor"), disabled: !hasEditor },
                { value: "PREVIEW", label: t("steward.texts.preview"), disabled: !hasPreview },
              ]}
            />
          </div>
          <div className="flex min-h-0 flex-1 flex-col overflow-hidden">
            {mobileScreen === "LIST" ? listNode : mobileScreen === "EDITOR" ? editorNode : previewNode}
          </div>
        </>
      ) : (
        <SplitView
          className="min-h-0 flex-1"
          sidebar={
            isDrawerList ? undefined : isTogglePreview && previewOpen && previewNode ? (
              <div className="flex h-full min-h-0 w-translations-preview flex-col">{previewNode}</div>
            ) : (
              <div className="flex h-full min-h-0 w-translations-list flex-col">{listNode}</div>
            )
          }
          inspector={
            previewNode && (!isTogglePreview || (isDrawerList && previewOpen)) ? (
              <div className="flex h-80 min-h-0 w-full flex-col lg:h-full lg:w-translations-preview">{previewNode}</div>
            ) : undefined
          }
        >
          {editorNode}
        </SplitView>
      )}

      {!isPhone && isDrawerList ? (
        <ResponsiveDialog open={listDrawerOpen} onOpenChange={onListDrawerOpenChange}>
          <ResponsiveDialogContent showCloseButton={true} className="flex h-list flex-col gap-0 p-0 sm:max-w-md">
            <ResponsiveDialogHeader className="border-b border-border px-3 py-2.5 pr-10 text-left">
              <ResponsiveDialogTitle className="text-label font-medium">
                {t("steward.shell.page", { page: "translations" })}
              </ResponsiveDialogTitle>
            </ResponsiveDialogHeader>
            <div className="min-h-0 flex-1">{listNode}</div>
          </ResponsiveDialogContent>
        </ResponsiveDialog>
      ) : null}
    </div>
  )
}
