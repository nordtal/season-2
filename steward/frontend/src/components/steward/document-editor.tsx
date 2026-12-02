import { revisionOfDocument } from "@/lib/documents"
import { Hint, StatusBadge } from "@/components/steward/status"
import { CaretRightIcon, PaperPlaneTiltIcon, PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useEffect, useMemo, useRef, useState, type ReactNode } from "react"

import type {
  Document,
  DocumentItem,
  DocumentLine,
  DocumentLineStyle,
  DocumentPart,
  DocumentPartType,
  DocumentProblem,
  DocumentValue,
  DocumentView,
} from "@/lib/api"
import {
  addPart,
  changePart,
  holdsRequired,
  lastPath,
  movePart,
  newLink,
  newPart,
  newText,
  slotPart,
  slotsOf,
  unplacedSlots,
  versionsOf,
  withItem,
  withLine,
  type PartPath,
} from "@/lib/document-edit"
import { documentNamed, languagesOf } from "@/lib/documents"
import { notify } from "@/lib/notify"
import { ENGLISH, type Language } from "@/lib/message-text"
import { useDocumentDrawing, useDocuments, useGameAction, useSaveDocument } from "@/lib/queries"
import { choice, t } from "@/lib/texts"
import { useDebounced } from "@/lib/use-debounced"
import { useDraftScope } from "@/lib/draft-scope"
import { DOCUMENTS_FILE } from "@/lib/drafts"
import { cn } from "@/lib/utils"
import { RequestIcon } from "@/components/steward/game-actions"
import { PinnedRow } from "@/components/steward/settings-view"
import { Failure } from "@/components/steward/query-state"
import {
  AccentField,
  AddButton,
  argsOf,
  CodeMark,
  findFirstTextPath,
  IconButton,
  ImageField,
  Images,
  Labelled,
  mergeProblems,
  Move,
  partMissingLanguages,
  Required,
  TextField,
  WhenField,
  type Context,
} from "@/components/steward/document-fields"
import { DocumentVersions, Outdated, ProblemList } from "@/components/steward/document-versions"
import { PAUSE_MS } from "@/components/steward/message-editor/document-preview"
import { useDrawLine } from "@/components/steward/message-editor/examples"
import { Button } from "@/components/ui/button"
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuTrigger } from "@/components/ui/dropdown-menu"
import { Input } from "@/components/ui/input"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"

/** The parts an admin adds; a block per language comes only with its slot. */
const ADDED: Exclude<DocumentPartType, "LANGUAGES" | "ITEM" | "LABEL">[] = [
  "CONTAINER",
  "TEXT",
  "SECTION",
  "SEPARATOR",
  "GALLERY",
  "FILE",
  "ROW",
]

const STYLES: DocumentLineStyle[] = ["TITLE", "HEADING"]

/**
 * A document's editor: every part of its structure folded to a line, its texts in all languages side by side and what a
 * save would be refused for. A save is live at once.
 */
export function DocumentEditor({
  view,
  draft,
  onDraft,
  language,
  languages,
  globals: providedGlobals,
  onActiveLanguage,
  externalProblems,
  focusPart,
  renderActions,
  foldPreviewOnPhone = false,
  hideActions = false,
  onSaved,
  draftRevision,
}: {
  view: DocumentView
  draftRevision?: string
  draft: Document
  onDraft: (draft: Document | undefined) => void
  /** The language previewed, which the page holds. */
  language: Language
  /** The languages edited simultaneously. Clamped to English for English-only documents. */
  languages?: readonly Language[]
  /** Global placeholders supplied directly by the caller, avoiding a separate `/api/documents` request. */
  globals?: Record<string, DocumentValue>
  /** Syncs the docked preview language when an admin focuses an EN or DE field. */
  onActiveLanguage?: (language: Language) => void
  /** Structured problems returned by a 400 save refusal, highlighted inline beside live problems. */
  externalProblems?: readonly DocumentProblem[]
  /** Part to expand and focus when jumping from a save-bar error. */
  focusPart?: { path: PartPath; seq: number } | null
  /**
   * The pinned row's buttons beside the test send, in place of discard and save, for a page that keeps the document
   * itself. Its versions are left out with them. `refused` says whether the draft has a problem a save is refused for.
   */
  renderActions?: (refused: boolean, preview?: { label: string; disabled: boolean; onSend: () => void }) => ReactNode
  /** Hides the standalone preview icon button below `sm` when `renderActions` folds it into an overflow menu. */
  foldPreviewOnPhone?: boolean
  /** Omits the inline action bar and its draft scope when the workspace docks a `DocumentSaveBar` outside the scroll pane. */
  hideActions?: boolean
  /** Clears the draft snapshot that was open when a save, reset or restore began. */
  onSaved?: (snapshot: Document, revision: string | undefined) => void
}) {
  const save = useSaveDocument(view.declaration)
  // The same debounced draft the preview draws, so both share one drawing.
  const drawing = useDocumentDrawing(view.declaration, useDebounced(draft, PAUSE_MS), language)
  const shown = view.written ?? view.packaged
  const changed = JSON.stringify(draft) !== JSON.stringify(shown)
  const problems = useMemo(
    () => mergeProblems(drawing.data?.problems ?? [], externalProblems),
    [drawing.data?.problems, externalProblems],
  )
  const refused = problems.some((problem) => problem.error)
  const documentsQuery = useDocuments(providedGlobals === undefined)
  const globals = providedGlobals ?? documentsQuery.data?.globals ?? {}
  const [added, setAdded] = useState<PartPath>()
  const editLanguages = useMemo<readonly Language[]>(() => {
    if (view.declaration.englishOnly) return [ENGLISH]
    const all = languages && languages.length > 0 ? languages : [language]
    return [...new Set([ENGLISH, ...all, ...languagesOf(draft)])]
  }, [view.declaration.englishOnly, languages, language, draft])
  const firstTextPath = useMemo(() => findFirstTextPath(draft.parts), [draft.parts])
  const context: Context = {
    view,
    language,
    editLanguages,
    onActiveLanguage,
    globals,
    problems,
    onPart: (path, change) => onDraft({ parts: changePart(draft.parts, path, change) }),
    onMove: (path, by) => onDraft({ parts: movePart(draft.parts, path, by) }),
    languages: editLanguages,
    onAdd: (path, part) => {
      const parts = addPart(draft.parts, path, part)
      setAdded(lastPath(parts, path))
      onDraft({ parts })
    },
    added,
    firstTextPath,
    focusPart,
  }
  const name = view.declaration.title
  // A modal and a channel's name are no direct message; a game text goes to the admin's player.
  const sendable = view.game || view.declaration.shape === "MESSAGE" || view.declaration.shape === "PLAIN"
  const sendLabel = view.game ? t("steward.message-editor.show-in-game") : t("steward.message-editor.send-in-discord")
  const send = useGameAction()
  function submit(document: Document | null = draft) {
    save.mutate(
      { document, revision: draftRevision ?? view.revision },
      {
        onSuccess: (saved) => {
          onSaved?.(draft, revisionOfDocument(saved, view.declaration))
          notify.saved(t("steward.document-editor.saved", { document: name }))
        },
      },
    )
  }

  useDraftScope({
    files: [DOCUMENTS_FILE],
    label: name,
    changes: !hideActions && !renderActions && changed ? 1 : 0,
    errors: refused ? problems.filter((problem) => problem.error).map((problem) => problem.text) : [],
    save: () => {
      if (changed && !refused && !save.isPending) submit()
    },
    discard: () => onDraft(undefined),
  })

  const sendPreview = () =>
    send.mutate({
      path: "/api/document-preview",
      body: { declaration: view.declaration, document: draft, language },
    })

  const previewAction = sendable
    ? { label: sendLabel, disabled: refused || send.isPending, onSend: sendPreview }
    : undefined

  const actionBar = hideActions ? null : (
    <div className="pointer-events-auto flex min-w-0 flex-1 flex-wrap items-center gap-1 rounded-md border border-border bg-card p-1 shadow-sm md:gap-2 md:p-2">
      {sendable ? (
        <Hint tip={sendLabel}>
          <Button
            type="button"
            variant="outline"
            size="icon"
            aria-label={sendLabel}
            aria-invalid={send.isError || undefined}
            disabled={refused || send.isPending}
            className={cn(foldPreviewOnPhone && "max-sm:hidden")}
            onClick={sendPreview}
          >
            <RequestIcon request={send} icon={PaperPlaneTiltIcon} />
          </Button>
        </Hint>
      ) : null}
      {renderActions ? (
        renderActions(refused, previewAction)
      ) : (
        <span className="ml-auto flex items-center gap-1 md:gap-2">
          <Button
            type="button"
            variant="ghost"
            size="sm"
            disabled={!changed || save.isPending}
            onClick={() => onDraft(undefined)}
          >
            {t("steward.document-editor.discard")}
          </Button>
          <Button type="button" size="sm" disabled={!changed || refused || save.isPending} onClick={() => submit()}>
            {t("steward.document-editor.save")}
          </Button>
        </span>
      )}
    </div>
  )

  const body = (
    <>
      {view.outdated ? (
        <Outdated
          view={view}
          language={language}
          busy={save.isPending}
          onResetToPackaged={() => submit(null)}
          onKeepVersion={() => submit()}
        />
      ) : null}
      {/* A problem in no part, or in a part the draft no longer has. */}
      <ProblemList problems={problems.filter((problem) => draft.parts[problem.part[0] ?? -1] === undefined)} />
      <Parts parts={draft.parts} path={[]} context={context} />
      <AddPart parts={draft.parts} path={[]} context={context} />
      {renderActions ? null : <DocumentVersions view={view} disabled={save.isPending} onRestore={submit} />}
      {save.error ? <Failure error={save.error} write /> : null}
      {send.error ? <Failure error={send.error} write /> : null}
      {actionBar ? <PinnedRow>{actionBar}</PinnedRow> : null}
    </>
  )
  return hideActions ? (
    <div className="flex min-w-0 flex-col gap-3">{body}</div>
  ) : (
    <section aria-label={name} className="flex min-w-0 flex-col gap-3">
      {body}
    </section>
  )
}

function Parts({ parts, path, context }: { parts: DocumentPart[]; path: PartPath; context: Context }) {
  return (
    <ol className={cn("flex flex-col divide-y divide-border", path.length > 0 && "border-l border-border pl-3")}>
      {parts.map((part, index) => (
        <li key={index} className="py-2.5 first:pt-0 last:pb-0">
          <PartEditor part={part} path={[...path, index]} last={index === parts.length - 1} context={context} />
        </li>
      ))}
    </ol>
  )
}

/**
 * One part folded to a line: on its left the buttons that move it and lock or remove it, then its kind and its first
 * words in the language picked. A click opens what it holds. The document's first part and an added one start open.
 */
function PartEditor({
  part,
  path,
  last,
  context,
}: {
  part: DocumentPart
  path: PartPath
  last: boolean
  context: Context
}) {
  const { view, onPart } = context
  const set = (change: (part: DocumentPart) => DocumentPart | undefined) => onPart(path, change)
  const at = path[path.length - 1]
  // The part added last and every part it holds mount together, and all of them start open.
  const [added] = useState(context.added?.every((index, level) => path[level] === index) ?? false)
  const onFirstTextBranch =
    context.firstTextPath !== undefined &&
    path.length <= context.firstTextPath.length &&
    path.every((index, level) => context.firstTextPath?.[level] === index)
  const box = useRef<HTMLDivElement>(null)
  useEffect(() => {
    if (added && path.length === context.added?.length) box.current?.scrollIntoView?.({ block: "nearest" })
  }, [added, path.length, context.added?.length])
  const focusSeq = context.focusPart?.seq
  const focusTarget = context.focusPart?.path
  const [seenFocusSeq, setSeenFocusSeq] = useState(focusSeq)
  const onFocusBranch =
    focusTarget !== undefined &&
    focusTarget.length > 0 &&
    path.length <= focusTarget.length &&
    path.every((index, level) => focusTarget[level] === index)
  const [open, setOpen] = useState(added || (path.length === 1 && at === 0) || onFirstTextBranch || onFocusBranch)
  if (focusSeq !== undefined && focusSeq !== seenFocusSeq) {
    setSeenFocusSeq(focusSeq)
    if (onFocusBranch) setOpen(true)
  }
  useEffect(() => {
    if (focusSeq === undefined || !onFocusBranch || !focusTarget || path.length !== focusTarget.length) return
    box.current?.scrollIntoView?.({ block: "nearest" })
    const field = box.current?.querySelector<HTMLElement>(
      '[data-document-text-field="true"] [contenteditable="true"], [data-document-text-field="true"] textarea:not(:disabled), [contenteditable="true"], textarea:not(:disabled), input:not(:disabled):not([type="color"])',
    )
    field?.focus()
  }, [focusSeq, focusTarget, onFocusBranch, path.length])
  // A separator holds nothing to open.
  const empty = part.type === "SEPARATOR"
  const missingLangs = partMissingLanguages(part, context.editLanguages ?? [context.language])
  const partProblems = context.problems.filter(
    (problem) =>
      path.every((index, level) => problem.part[level] === index) &&
      // Folded, a part shows the problems of what it holds too; open, each inner part shows its own.
      (!open || part.parts?.[problem.part[path.length] ?? -1] === undefined),
  )
  const hasError = partProblems.some((problem) => problem.error)
  const drawLine = useDrawLine()
  const first = firstWords(part, context.language)
  const words =
    first &&
    drawLine(
      first.source,
      view.game ? "MINIMESSAGE" : "DISCORD_MARKDOWN",
      argsOf({ ...view.declaration.values, ...view.slotLabels }, context.globals),
      first.language,
    )
  return (
    <div ref={box} className="min-w-0">
      <div className="flex min-w-0 items-center gap-1 max-md:flex-wrap">
        <span className="flex shrink-0 items-center">
          <Move first={at === 0} last={last} onMove={(by) => context.onMove(path, by)} />
          {holdsRequired(view.declaration, slotsOf(part)) ? (
            <Required />
          ) : (
            <IconButton label={t("steward.document-editor.remove")} onPress={() => set(() => undefined)}>
              <TrashIcon aria-hidden />
            </IconButton>
          )}
        </span>
        <button
          type="button"
          aria-expanded={empty ? undefined : open}
          disabled={empty}
          onClick={() => setOpen(!open)}
          className="flex min-w-0 flex-1 items-center gap-1.5 rounded-sm p-1 text-left outline-none focus-visible:ring-2 focus-visible:ring-ring"
        >
          {empty ? null : (
            <CaretRightIcon
              aria-hidden
              className={cn(
                "size-3.5 shrink-0 transition-transform motion-reduce:transition-none",
                open && "rotate-90",
              )}
            />
          )}
          <span className="min-w-0 truncate text-xs font-medium">
            {t("steward.document-editor.part", { part: choice(part.type) })}
          </span>
          {part.slot ? <CodeMark slot={part.slot} /> : null}
          {open || !words ? null : (
            <span className="min-w-0 flex-1 truncate text-xs text-muted-foreground">{words}</span>
          )}
        </button>
        {hasError ? (
          <StatusBadge tone="down" className="shrink-0">
            {t("steward.document-editor.error-count", {
              count: partProblems.filter((problem) => problem.error).length,
            })}
          </StatusBadge>
        ) : !open && missingLangs.length > 0 ? (
          <StatusBadge tone="warn" className="shrink-0">
            {t("steward.texts.status", { status: choice("MISSING") })}
          </StatusBadge>
        ) : null}
      </div>
      <ProblemList problems={partProblems} className="pt-1" />
      {open && (!empty || Object.keys(documentNamed(view, context.globals)).length > 0) ? (
        <div className="flex min-w-0 flex-col gap-2.5 pt-2">
          <WhenField
            view={view}
            of="PART"
            globals={context.globals}
            when={part.when}
            onWhen={(when) => set((it) => ({ ...it, when }))}
          />
          {empty ? null : <PartBody part={part} path={path} context={context} set={set} />}
        </div>
      ) : null}
    </div>
  )
}

/** The source of a part's first written words in `language`, or in English where it has none, for its folded line. */
function firstWords(part: DocumentPart, language: Language): { source: string; language: Language } | undefined {
  const texts = [...(part.lines ?? []).map((line) => line.text), ...(part.items ?? []).map((item) => item.label)]
  for (const text of texts) {
    const own = versionsOf(text, language)[0]
    if (own) return { source: own, language }
    const english = versionsOf(text, ENGLISH)[0]
    if (english) return { source: english, language: ENGLISH }
  }
  for (const inner of part.parts ?? []) {
    const words = firstWords(inner, language)
    if (words) return words
  }
  return undefined
}

export function PartBody({
  part,
  path,
  context,
  set,
}: {
  part: DocumentPart
  path: PartPath
  context: Context
  set: (change: (part: DocumentPart) => DocumentPart | undefined) => void
}) {
  switch (part.type) {
    case "CONTAINER":
      return (
        <>
          <AccentField accent={part.accent} onAccent={(accent) => set((it) => ({ ...it, accent }))} />
          <Parts parts={part.parts ?? []} path={path} context={context} />
          <AddPart parts={part.parts ?? []} path={path} context={context} />
        </>
      )
    case "LANGUAGES":
      return <Parts parts={part.parts ?? []} path={path} context={context} />
    case "TEXT":
    case "ITEM":
    case "LABEL":
      return <TextBlock part={part} context={context} set={set} />
    case "SECTION":
      return (
        <>
          <Parts parts={part.parts ?? []} path={path} context={context} />
          {(part.parts?.length ?? 0) < 3 ? (
            <AddButton
              label={t("steward.document-editor.add-text")}
              onPress={() => context.onAdd(path, newPart("TEXT", context.languages))}
            />
          ) : null}
          <SectionBeside part={part} context={context} set={set} />
        </>
      )
    case "SEPARATOR":
      return null
    case "GALLERY":
      return <Images part={part} most={10} set={set} />
    case "FILE":
      return <Images part={part} most={1} set={set} />
    case "ROW":
      return (
        <>
          {(part.items ?? []).map((item, index) => (
            <ItemEditor
              key={index}
              item={item}
              context={context}
              onItem={(next) => set((it) => withItem(it, index, next))}
            />
          ))}
          {(part.items ?? []).every((item) => isButton(context, item)) && (part.items?.length ?? 0) < 5 ? (
            <AddButton
              label={t("steward.document-editor.add-link")}
              onPress={() => set((it) => ({ ...it, items: [...(it.items ?? []), newLink(context.languages)] }))}
            />
          ) : null}
        </>
      )
    default: {
      const exhaustive: never = part.type
      throw new Error(`unreachable part type: ${String(exhaustive)}`)
    }
  }
}

function isButton(context: Context, item: DocumentItem): boolean {
  return (
    item.slot === undefined || context.view.declaration.slots.find((slot) => slot.id === item.slot)?.type === "BUTTON"
  )
}

function TextBlock({
  part,
  context,
  set,
}: {
  part: DocumentPart
  context: Context
  set: (change: (part: DocumentPart) => DocumentPart | undefined) => void
}) {
  const { view } = context
  const menu = part.type === "ITEM" || part.type === "LABEL"
  // An item or label drawn once per entry also names the entry's values.
  const entry = menu ? view.declaration.slots.find((slot) => slot.id === part.slot)?.values : undefined
  return (
    <>
      {(part.lines ?? []).map((line, index) => (
        <LineEditor
          key={index}
          line={line}
          context={context}
          styled={!view.game}
          entry={entry}
          removable={(part.lines?.length ?? 0) > 1 && !(line.list && holdsRequired(view.declaration, [line.list]))}
          onLine={(next) => set((it) => withLine(it, index, next))}
        />
      ))}
      {part.type === "LABEL" ? null : (
        <AddButton
          label={t("steward.document-editor.add-line")}
          onPress={() => set((it) => ({ ...it, lines: [...(it.lines ?? []), { text: newText(context.languages) }] }))}
        />
      )}
    </>
  )
}

function LineEditor({
  line,
  context,
  styled,
  entry,
  removable,
  onLine,
}: {
  line: DocumentLine
  context: Context
  /** Whether the line offers a title or heading, which only Discord draws. */
  styled: boolean
  entry: Record<string, DocumentValue> | undefined
  removable: boolean
  onLine: (line: DocumentLine | undefined) => void
}) {
  const { view } = context
  const listed = line.list ? view.declaration.slots.find((slot) => slot.id === line.list)?.values : undefined
  const item = entry || listed ? { ...entry, ...listed } : undefined
  return (
    <div className="flex min-w-0 flex-col gap-1">
      <div className="flex min-w-0 flex-wrap items-center gap-1">
        {line.list ? (
          <CodeMark slot={line.list} />
        ) : !styled ? null : (
          <Select
            value={line.style ?? "PLAIN"}
            onValueChange={(next) => onLine({ ...line, style: STYLES.find((style) => style === next) })}
          >
            <SelectTrigger
              size="sm"
              aria-label={t("steward.document-editor.style", { style: choice(line.style ?? "PLAIN") })}
              className="w-24"
            >
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {(["PLAIN", ...STYLES] as const).map((style) => (
                <SelectItem key={style} value={style}>
                  {t("steward.document-editor.style", { style: choice(style) })}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        )}
        <span className="flex-1" />
        <WhenField
          view={view}
          of="LINE"
          values={entry}
          globals={context.globals}
          when={line.when}
          onWhen={(when) => onLine({ ...line, when })}
        />
        {removable ? (
          <IconButton label={t("steward.document-editor.remove")} onPress={() => onLine(undefined)}>
            <TrashIcon aria-hidden />
          </IconButton>
        ) : null}
      </div>
      <TextField
        text={line.text}
        context={context}
        values={item}
        onText={(text) => onLine({ ...line, text })}
        multiline
      />
    </div>
  )
}

function ItemEditor({
  item,
  context,
  onItem,
}: {
  item: DocumentItem
  context: Context
  onItem: (item: DocumentItem | undefined) => void
}) {
  const { view } = context
  const slot = item.slot ? view.declaration.slots.find((each) => each.id === item.slot) : undefined
  const locked = slot?.required === true
  return (
    <div className="flex min-w-0 flex-col gap-1">
      <div className="flex min-w-0 flex-wrap items-center gap-1">
        {item.slot ? (
          <CodeMark slot={item.slot} />
        ) : (
          <span className="text-xs">{t("steward.document-editor.link")}</span>
        )}
        <span className="flex-1" />
        <WhenField
          view={view}
          globals={context.globals}
          when={item.when}
          onWhen={(when) => onItem({ ...item, when })}
        />
        {locked ? (
          <Required />
        ) : (
          <IconButton label={t("steward.document-editor.remove")} onPress={() => onItem(undefined)}>
            <TrashIcon aria-hidden />
          </IconButton>
        )}
      </div>
      {item.slot === undefined ? (
        <Input
          aria-label={t("steward.document-editor.link")}
          value={item.link ?? ""}
          inputMode="url"
          onChange={(event) => onItem({ ...item, link: event.target.value })}
        />
      ) : null}
      {item.label !== undefined || item.slot === undefined || slot?.type === "BUTTON" || slot?.type === "INPUT" ? (
        <Labelled label={t("steward.document-editor.label")}>
          <TextField text={item.label} context={context} onText={(label) => onItem({ ...item, label })} />
        </Labelled>
      ) : null}
      {item.placeholder !== undefined || slot?.type === "SELECT" ? (
        <Labelled label={t("steward.document-editor.placeholder")}>
          <TextField
            text={item.placeholder}
            context={context}
            onText={(placeholder) => onItem({ ...item, placeholder })}
          />
        </Labelled>
      ) : null}
      {item.option !== undefined ? (
        <Labelled label={t("steward.document-editor.option")}>
          <TextField
            text={item.option}
            context={context}
            values={slot?.values}
            onText={(option) => onItem({ ...item, option })}
          />
        </Labelled>
      ) : null}
    </div>
  )
}

/** A section's button or thumbnail. A slot's button stays a button. */
function SectionBeside({
  part,
  context,
  set,
}: {
  part: DocumentPart
  context: Context
  set: (change: (part: DocumentPart) => DocumentPart | undefined) => void
}) {
  const beside = part.button ? "BUTTON" : "THUMBNAIL"
  return (
    <div className="flex min-w-0 flex-col gap-1">
      <Select
        value={beside}
        disabled={part.button?.slot !== undefined}
        onValueChange={(next) =>
          set((it) =>
            next === "BUTTON"
              ? { ...it, button: newLink(context.languages), thumbnail: undefined }
              : { ...it, button: undefined, thumbnail: "" },
          )
        }
      >
        <SelectTrigger
          size="sm"
          aria-label={t("steward.document-editor.beside", { part: choice(beside) })}
          className="w-36"
        >
          <SelectValue />
        </SelectTrigger>
        <SelectContent>
          {(["BUTTON", "THUMBNAIL"] as const).map((each) => (
            <SelectItem key={each} value={each}>
              {t("steward.document-editor.beside", { part: choice(each) })}
            </SelectItem>
          ))}
        </SelectContent>
      </Select>
      {part.button ? (
        <ItemEditor
          item={part.button}
          context={context}
          onItem={(button) => set((it) => ({ ...it, button, thumbnail: button ? undefined : "" }))}
        />
      ) : (
        <ImageField address={part.thumbnail ?? ""} onAddress={(thumbnail) => set((it) => ({ ...it, thumbnail }))} />
      )}
    </div>
  )
}

/** The menu that adds a part or a slot the code fills that no part places yet. */
function AddPart({ parts, path, context }: { parts: DocumentPart[]; path: PartPath; context: Context }) {
  const { view, languages } = context
  const inside = path.length > 0
  const onAdd = (part: DocumentPart) => context.onAdd(path, part)
  const slots = inside ? [] : unplacedSlots(view.declaration, [])
  const missing = unplacedSlots(view.declaration, parts).filter((slot) => slots.some((each) => each.id === slot.id))
  // A menu holds its title, then only the items and labels the code places; any other game text holds text blocks.
  const kinds =
    view.declaration.shape === "MENU"
      ? []
      : view.game
        ? (["TEXT"] as const)
        : inside
          ? ADDED.filter((type) => type !== "CONTAINER")
          : ADDED
  if (kinds.length === 0 && missing.length === 0) return null
  const addLabel = inside
    ? t("steward.document-editor.add-inside-embed")
    : parts.some((part) => part.type === "CONTAINER")
      ? t("steward.document-editor.add-top-level")
      : t("steward.document-editor.add")
  return (
    <DropdownMenu>
      <DropdownMenuTrigger asChild>
        <Button type="button" variant="outline" size="sm" className="self-start">
          <PlusIcon aria-hidden />
          {addLabel}
        </Button>
      </DropdownMenuTrigger>
      <DropdownMenuContent className="w-auto">
        {kinds.map((type) => (
          <DropdownMenuItem key={type} onSelect={() => onAdd(newPart(type, languages))}>
            {t("steward.document-editor.part", { part: choice(type) })}
          </DropdownMenuItem>
        ))}
        {missing.map((slot) => (
          <DropdownMenuItem
            key={slot.id}
            onSelect={() => onAdd(slotPart(slot, languages))}
            className="font-mono text-xs"
          >
            {t("steward.document-editor.slot", { slot: slot.id })}
          </DropdownMenuItem>
        ))}
      </DropdownMenuContent>
    </DropdownMenu>
  )
}

export { DocumentMarks } from "@/components/steward/document-fields"
