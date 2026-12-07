import { useMemo, useRef, useState } from "react"
import type { CSSProperties, KeyboardEvent, ReactNode } from "react"
import { cn } from "@/lib/utils"

import type { GlyphInfo, MessageArg, TranslationBlock } from "@/lib/api"
import { argumentText, marksOf, type Mark } from "@/lib/message-tree"
import { capabilities, hexOf, isColour, parse, serialize } from "@/lib/rich-text"
import type { Format, Style } from "@/lib/rich-text"
import type { TextNode } from "@/lib/texts"
import type { Fill } from "@/components/steward/message-editor/examples"
import { GlyphMenu, StyleButtons } from "@/components/steward/message-editor/parts"
import { BreakButton, Toolbar } from "@/components/steward/message-editor/tools"
import type { Tones } from "@/components/steward/message-editor/preview"
import {
  defaultBindingsFor,
  findInlineTrigger,
  formatBlockRef,
  usedPlaceholders,
} from "@/components/steward/message-editor/block-utils"
import {
  completionCandidates,
  InlineCompletion,
  InsertMenu,
  type CompletionCandidate,
  type InsertPayload,
} from "@/components/steward/message-editor/insert-menu"

export type SourceEditorProps = {
  text: string
  onChange: (text: string) => void
  format: Format
  args: MessageArg[]
  slotLabels?: MessageArg[]
  blocks?: TranslationBlock[]
  glyphs: GlyphInfo[]
  fill: Fill
  tones: Tones
  kinds?: Record<string, string[]>
  label: string
  language?: string
  disabled?: boolean
  compact?: boolean
  singleLine?: boolean
  focusField?: string
  onFocus?: () => void
  onQuickNext?: () => void
  /** Controls drawn at the end of the tool row. */
  trailing?: ReactNode
}

const MONO = "font-mono text-body leading-6 max-md:text-base"

/**
 * The browser keeps caret, selection, undo and the phone keyboard. The colours are drawn underneath, from the marks that the one parser leaves where it read syntax, and from where it stopped reading.
 */
export function SourceEditor({
  text,
  onChange,
  format,
  args,
  slotLabels = [],
  blocks = [],
  glyphs,
  fill,
  tones,
  kinds = {},
  label,
  language = "en",
  disabled,
  compact,
  singleLine,
  focusField,
  onFocus,
  onQuickNext,
  trailing,
}: SourceEditorProps) {
  const area = useRef<HTMLTextAreaElement>(null)
  const under = useRef<HTMLPreElement>(null)
  const [caret, setCaret] = useState<number | null>(null)
  const [dismissedAt, setDismissedAt] = useState<number | null>(null)
  const [completionIndex, setCompletionIndex] = useState(0)
  const can = capabilities(format)
  const toneTags = useMemo(() => Object.keys(tones), [tones])
  const allArgs = useMemo(() => [...args, ...slotLabels], [args, slotLabels])
  const used = useMemo(() => usedPlaceholders(null, text), [text])
  const pieces = useMemo(() => highlight(text, format === "MINIMESSAGE", tones), [text, format, tones])

  const inlineTrigger = useMemo(() => {
    if (disabled || caret === null || dismissedAt === caret) return null
    return findInlineTrigger(text.slice(0, caret))
  }, [disabled, caret, dismissedAt, text])

  const candidates = useMemo(
    () => (inlineTrigger ? completionCandidates(inlineTrigger, args, slotLabels, blocks, used, fill, language) : []),
    [inlineTrigger, args, slotLabels, blocks, used, fill, language],
  )
  const activeCompletion = candidates.length === 0 ? 0 : Math.min(completionIndex, candidates.length - 1)

  function replaceRange(from: number, to: number, inserted: string) {
    const element = area.current
    onChange(text.slice(0, from) + inserted + text.slice(to))
    const nextCaret = from + inserted.length
    setCaret(nextCaret)
    setDismissedAt(null)
    requestAnimationFrame(() => {
      element?.focus()
      element?.setSelectionRange(nextCaret, nextCaret)
    })
  }

  function replaceSelection(make: (selected: string) => string) {
    const element = area.current
    if (!element) return
    const { selectionStart: from, selectionEnd: to } = element
    replaceRange(from, to, make(text.slice(from, to)))
  }

  function handleInsert(payload: InsertPayload) {
    if (payload.kind === "block") {
      replaceSelection(() => payload.source)
      return
    }
    const token =
      payload.style && payload.arg.kind
        ? `{${payload.arg.name}, ${payload.arg.kind}, ${payload.style}}`
        : `{${payload.arg.name}}`
    replaceSelection(() => token)
  }

  function acceptCandidate(candidate: CompletionCandidate) {
    if (!inlineTrigger || caret === null) return
    const token =
      candidate.kind === "placeholder"
        ? `{${candidate.arg.name}}`
        : formatBlockRef(candidate.block.key, defaultBindingsFor(candidate.block, allArgs))
    replaceRange(inlineTrigger.start, caret, token)
    setCompletionIndex(0)
  }

  function handleKeyDown(event: KeyboardEvent<HTMLTextAreaElement>) {
    if (candidates.length > 0) {
      if (event.key === "ArrowDown") {
        event.preventDefault()
        setCompletionIndex((activeCompletion + 1) % candidates.length)
        return
      }
      if (event.key === "ArrowUp") {
        event.preventDefault()
        setCompletionIndex((activeCompletion - 1 + candidates.length) % candidates.length)
        return
      }
      if (event.key === "Enter" || event.key === "Tab") {
        event.preventDefault()
        acceptCandidate(candidates[activeCompletion])
        return
      }
      if (event.key === "Escape") {
        event.preventDefault()
        event.stopPropagation()
        event.nativeEvent.stopPropagation()
        setDismissedAt(caret)
        return
      }
    }
    if ((event.metaKey || event.ctrlKey) && event.key === "Enter" && onQuickNext) {
      event.preventDefault()
      onQuickNext()
      return
    }
    if (singleLine && event.key === "Enter") {
      event.preventDefault()
    }
  }

  /** They restyle the selection through the runs when the selection reads on its own. */
  function restyle(change: (style: Style) => Style) {
    const element = area.current
    if (!element || element.selectionStart === element.selectionEnd) return
    const runs = parse(text.slice(element.selectionStart, element.selectionEnd), format, toneTags)
    if (runs === null) return
    replaceSelection(() =>
      serialize(
        runs.map((run) => ({ ...run, style: change(run.style) })),
        format,
      ),
    )
  }

  return (
    <div className="flex min-w-0 flex-col">
      <Toolbar label={label} end={trailing}>
        <InsertMenu
          args={args}
          slotLabels={slotLabels}
          blocks={blocks}
          used={used}
          fill={fill}
          kinds={kinds}
          disabled={disabled}
          onInsert={handleInsert}
        />
        {can.glyph ? (
          <GlyphMenu glyphs={glyphs} disabled={disabled} onPick={(name) => replaceSelection(() => `<glyph:${name}>`)} />
        ) : null}
        {can.breaks && !singleLine ? (
          <BreakButton
            disabled={disabled}
            onPress={() => replaceSelection(() => (format === "MINIMESSAGE" ? "<newline>" : "\n"))}
          />
        ) : null}
        {format !== "PLAIN" ? (
          <StyleButtons
            format={format}
            style={{}}
            tones={tones}
            args={allArgs}
            fill={fill}
            disabled={disabled}
            onStyle={restyle}
            nested
          />
        ) : null}
      </Toolbar>
      <div className="relative min-w-0">
        <pre
          ref={under}
          aria-hidden
          className={cn(
            MONO,
            compact ? (singleLine ? "min-h-8 px-2 py-1" : "min-h-10 px-2 py-1") : "min-h-24 px-2.5 py-2",
            "pointer-events-none m-0 break-words whitespace-pre-wrap",
          )}
        >
          {pieces}
          {"\n"}
        </pre>
        <textarea
          ref={area}
          lang={language}
          aria-label={label}
          data-slot="input-group-control"
          data-focus-field={focusField}
          value={text}
          disabled={disabled}
          spellCheck={false}
          autoCapitalize="off"
          autoCorrect="off"
          onFocus={(event) => {
            setCaret(event.currentTarget.selectionStart)
            onFocus?.()
          }}
          onBlur={() => setCaret(null)}
          onClick={(event) => {
            setCaret(event.currentTarget.selectionStart)
            setDismissedAt(null)
          }}
          onSelect={(event) => setCaret(event.currentTarget.selectionStart)}
          onKeyUp={(event) => setCaret(event.currentTarget.selectionStart)}
          onKeyDown={handleKeyDown}
          onChange={(event) => {
            const next = singleLine ? event.target.value.replace(/\s*\n\s*/g, " ") : event.target.value
            onChange(next)
            setCaret(event.target.selectionStart)
            setDismissedAt(null)
            setCompletionIndex(0)
          }}
          onScroll={(event) => {
            if (under.current) under.current.scrollTop = event.currentTarget.scrollTop
          }}
          className={cn(
            MONO,
            compact ? "px-2 py-1" : "px-2.5 py-2",
            "absolute inset-0 h-full w-full resize-none overflow-hidden bg-transparent break-words whitespace-pre-wrap text-transparent caret-foreground outline-none",
            "selection:bg-primary/25 selection:text-transparent",
          )}
        />
        <InlineCompletion
          candidates={candidates}
          activeIndex={activeCompletion}
          onHover={setCompletionIndex}
          onSelect={acceptCandidate}
        />
      </div>
    </div>
  )
}

/** A mark inside another mark (a value in a tag's argument) keeps the outer one. */
export function highlight(text: string, markup: boolean, tones: Tones): ReactNode[] {
  const { marks, error } = marksOf(text, markup)
  const end = error ?? text.length
  const out: ReactNode[] = []
  let at = 0
  for (const mark of marks.toSorted((a, b) => a.from - b.from || b.to - a.to)) {
    if (mark.from < at || mark.from >= end) continue
    if (mark.from > at) out.push(text.slice(at, mark.from))
    const to = Math.min(mark.to, end)
    out.push(
      <span key={mark.from} className={MARK_CLASSES[mark.kind]} style={styleOf(mark, tones)}>
        {text.slice(mark.from, to)}
      </span>,
    )
    at = to
  }
  if (at < end) out.push(text.slice(at, end))
  if (error !== null) {
    out.push(
      <span key="error" className="text-destructive-text underline decoration-wavy">
        {text.slice(error) || " "}
      </span>,
    )
  }
  return out
}

const MARK_CLASSES: Record<Mark["kind"], string> = {
  value: "rounded-sm bg-control text-primary-text",
  escape: "text-muted-foreground",
  tag: "text-chart-2",
  choice: "text-chart-4",
  pound: "text-chart-4",
  block: "rounded-sm bg-control text-chart-3",
}

function styleOf(mark: Mark, tones: Tones): CSSProperties | undefined {
  const node = mark.node
  if (mark.kind !== "tag" || node === undefined || typeof node !== "object" || !("tag" in node)) return undefined
  const colour = tagColour(node, tones)
  return colour ? { color: colour, fontWeight: 600 } : undefined
}

function tagColour(node: Extract<TextNode, { tag: string }>, tones: Tones): string | null {
  const name = node.tag.toLowerCase()
  const first = node.args[0] ? argumentText(node.args[0]) : null
  if (tones[name]) return tones[name]
  if (isColour(name)) return hexOf(name)
  const named = name === "color" || name === "colour" || name === "c" || name === "gradient"
  if (named && first && isColour(first)) return hexOf(first)
  return null
}
