import { CaretRightIcon, PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useEffect, useEffectEvent, useRef, useState } from "react"

import type { DocumentItem, DocumentPart, DocumentPartType } from "@/lib/api"
import {
  holdsRequired,
  newLink,
  newPart,
  slotPart,
  slotsOf,
  unplacedSlots,
  versionsOf,
  withItem,
  type PartPath,
} from "@/lib/document-edit"
import { documentNamed } from "@/lib/documents"
import { focusLinkedField } from "@/lib/linked-field"
import { ENGLISH, type Language } from "@/lib/message-text"
import { choice, t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import {
  AccentField,
  AddButton,
  argsOf,
  CodeMark,
  IconButton,
  Images,
  Move,
  partMissingLanguages,
  Required,
  WhenField,
  type Context,
} from "@/components/steward/document-fields"
import { ItemEditor, SectionBeside, TextBlock } from "@/components/steward/document-part-fields"
import { ProblemList } from "@/components/steward/document-versions"
import { useDrawLine } from "@/components/steward/message-editor/examples"
import { StatusBadge } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuTrigger } from "@/components/ui/dropdown-menu"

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

/** Ordered list of sibling document parts at `path`. */
export function Parts({ parts, path, context }: { parts: DocumentPart[]; path: PartPath; context: Context }) {
  return (
    <ol className="flex flex-col divide-y divide-border">
      {parts.map((part, index) => (
        <li key={index} className={cn(path.length === 0 ? "py-4" : "py-2.5", "first:pt-0 last:pb-0")}>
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
export function PartEditor({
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
  const header = useRef<HTMLButtonElement>(null)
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
  const focusField = useEffectEvent(() => {
    if (!focusLinkedField(box.current, context.language)) header.current?.focus()
  })
  useEffect(() => {
    if (focusSeq === undefined || !onFocusBranch || !focusTarget || path.length !== focusTarget.length) return
    box.current?.scrollIntoView?.({ block: "nearest" })
    focusField()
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
          ref={header}
          type="button"
          aria-expanded={empty ? undefined : open}
          disabled={empty}
          onClick={() => setOpen(!open)}
          className="flex min-h-8 min-w-0 flex-1 items-center gap-1.5 rounded-md px-2 py-1 text-left outline-none transition-colors pointer-coarse:min-h-control hover:bg-control/60 active:bg-control-hover focus-visible:ring-2 focus-visible:ring-ring"
        >
          {empty ? null : (
            <CaretRightIcon
              aria-hidden
              className={cn("size-3 shrink-0 transition-transform motion-reduce:transition-none", open && "rotate-90")}
            />
          )}
          <span className="min-w-0 truncate text-caption font-medium">
            {t("steward.document-editor.part", { part: choice(part.type) })}
          </span>
          {part.slot ? <CodeMark slot={part.slot} /> : null}
          {open || !words ? null : (
            <span className="min-w-0 flex-1 truncate text-caption text-muted-foreground">{words}</span>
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

/** Body fields for an expanded document part, dispatched by `part.type`. */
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
          <div className="flex min-w-0 flex-col gap-3 border-s-2 border-border ps-4">
            <Parts parts={part.parts ?? []} path={path} context={context} />
            <AddPart parts={part.parts ?? []} path={path} context={context} />
          </div>
        </>
      )
    case "LANGUAGES":
      return (
        <div className="flex min-w-0 flex-col gap-3 border-s-2 border-border ps-4">
          <Parts parts={part.parts ?? []} path={path} context={context} />
        </div>
      )
    case "TEXT":
    case "ITEM":
    case "LABEL":
      return <TextBlock part={part} context={context} set={set} />
    case "SECTION":
      return (
        <>
          <div className="flex min-w-0 flex-col gap-3 border-s-2 border-border ps-4">
            <Parts parts={part.parts ?? []} path={path} context={context} />
            {(part.parts?.length ?? 0) < 3 ? (
              <AddButton
                label={t("steward.document-editor.add-text")}
                onPress={() => context.onAdd(path, newPart("TEXT", context.languages))}
              />
            ) : null}
          </div>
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

/** The menu that adds a part or a slot the code fills that no part places yet. */
export function AddPart({ parts, path, context }: { parts: DocumentPart[]; path: PartPath; context: Context }) {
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
        <Button type="button" variant="outline" className="self-start">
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
            className="font-mono text-caption"
          >
            {t("steward.document-editor.slot", { slot: slot.id })}
          </DropdownMenuItem>
        ))}
      </DropdownMenuContent>
    </DropdownMenu>
  )
}
