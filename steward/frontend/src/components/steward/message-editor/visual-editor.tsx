import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from "react"
import type { ReactNode } from "react"
import { ChatTextIcon } from "@/components/ui/icons"
import { cn } from "@/lib/utils"

import type { GlyphInfo, MessageArg, TranslationBlock } from "@/lib/api"
import {
  applyStyle,
  capabilities,
  commonStyle,
  insert,
  inside,
  lengthOf,
  textRuns,
  remove,
  totalLength,
} from "@/lib/rich-text"
import type { Format, Run, Style } from "@/lib/rich-text"
import { t } from "@/lib/texts"
import { Button } from "@/components/ui/button"
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover"
import type { Fill } from "@/components/steward/message-editor/examples"
import { GlyphMenu, StyleButtons } from "@/components/steward/message-editor/parts"
import { BreakButton, MenuTrigger, NumberButton, Toolbar } from "@/components/steward/message-editor/tools"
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

import {
  backward,
  currentRange,
  forward,
  placeCaret,
  readDom,
  RUNS_MIME,
  runsFromClipboard,
  serializeClipboard,
  textBeforeCaret,
  type Range,
} from "@/components/steward/message-editor/visual-dom"
import { RunView } from "@/components/steward/message-editor/visual-runs"

export type VisualEditorProps = {
  runs: Run[]
  onChange: (runs: Run[]) => void
  format: Format
  args: MessageArg[]
  slotLabels?: MessageArg[]
  blocks?: TranslationBlock[]
  glyphs: GlyphInfo[]
  fill: Fill
  tones: Tones
  kinds: Record<string, string[]>
  label: string
  language?: string
  /** A hover's own text, which has no hover, click or action inside it. */
  nested?: boolean
  pound?: string
  /**
   * In a plural's case: the style around the plural. It is drawn under each run's own style and never written.
   */
  around?: Style
  disabled?: boolean
  compact?: boolean
  singleLine?: boolean
  focusField?: string
  onFocus?: () => void
  onQuickNext?: () => void
  /** Controls drawn at the end of the tool row. */
  trailing?: ReactNode
}

/**
 * The runs are the state. Each `beforeinput` edit is applied to them, and only a composition is read back. The tool row stays in view on a phone, scrolling sideways and not following the selection.
 */
export function VisualEditor({
  runs,
  onChange,
  format,
  args,
  slotLabels = [],
  blocks = [],
  glyphs,
  fill,
  tones,
  kinds,
  label,
  language = "en",
  nested,
  pound,
  around,
  disabled,
  compact,
  singleLine,
  focusField,
  onFocus,
  onQuickNext,
  trailing,
}: VisualEditorProps) {
  const root = useRef<HTMLDivElement>(null)
  const [generation, setGeneration] = useState(0)
  const [range, setRange] = useState<Range>({ from: totalLength(runs), to: totalLength(runs) })
  const [focused, setFocused] = useState(false)
  const [dismissedAt, setDismissedAt] = useState<number | null>(null)
  const [completionIndex, setCompletionIndex] = useState(0)
  const [openChipOffset, setOpenChipOffset] = useState<number | null>(null)
  const last = useRef<Range>(range)
  const caret = useRef<Range | null>(null)
  const refocus = useRef(false)
  const history = useRef<{ past: { runs: Run[]; range: Range }[]; future: { runs: Run[]; range: Range }[] }>({
    past: [],
    future: [],
  })
  const composing = useRef(false)
  const can = capabilities(format)
  const multiline = !nested && !singleLine
  const toneTags = useMemo(() => Object.keys(tones), [tones])
  const shown = around ? runs.map((run) => ({ ...run, style: inside(around, run.style) })) : runs
  const offsets = useMemo(() => {
    const starts: number[] = []
    let at = 0
    for (const run of shown) {
      starts.push(at)
      at += lengthOf(run)
    }
    return starts
  }, [shown])
  const allArgs = useMemo(() => [...args, ...slotLabels], [args, slotLabels])
  const used = useMemo(() => usedPlaceholders(runs, ""), [runs])

  const inlineTrigger = useMemo(() => {
    if (disabled || !focused || range.from !== range.to || dismissedAt === range.from) return null
    return findInlineTrigger(textBeforeCaret(runs, range.from))
  }, [disabled, focused, range, dismissedAt, runs])

  const candidates = useMemo(
    () => (inlineTrigger ? completionCandidates(inlineTrigger, args, slotLabels, blocks, used, fill, language) : []),
    [inlineTrigger, args, slotLabels, blocks, used, fill, language],
  )
  const activeCompletion = candidates.length === 0 ? 0 : Math.min(completionIndex, candidates.length - 1)

  const commit = useCallback(
    (next: Run[], at: Range) => {
      history.current.past.push({ runs, range: last.current })
      history.current.future = []
      caret.current = at
      last.current = at
      setRange(at)
      onChange(next)
    },
    [runs, onChange],
  )

  function undo() {
    const previous = history.current.past.pop()
    if (!previous) return
    history.current.future.push({ runs, range: last.current })
    caret.current = previous.range
    last.current = previous.range
    setRange(previous.range)
    onChange(previous.runs)
  }

  function redo() {
    const next = history.current.future.pop()
    if (!next) return
    history.current.past.push({ runs, range: last.current })
    caret.current = next.range
    last.current = next.range
    setRange(next.range)
    onChange(next.runs)
  }

  function restyle(change: (style: Style) => Style, at: Range = last.current) {
    if (at.from === at.to) return
    commit(applyStyle(runs, at.from, at.to, change), at)
  }

  function toggle(decoration: "bold" | "italic" | "underlined", at: Range) {
    if (!can.decorations.includes(decoration)) return
    const on = commonStyle(runs, at.from, at.to)[decoration] === true
    restyle((style) => ({ ...style, [decoration]: on ? undefined : true }), at)
  }

  function select(at: Range) {
    caret.current = at
    last.current = at
    setRange(at)
    root.current?.focus()
    const element = root.current
    if (element) placeCaret(element, runs, at)
  }

  useLayoutEffect(() => {
    const element = root.current
    if (!element) return
    if (refocus.current) {
      refocus.current = false
      element.focus()
    }
    if (!caret.current || document.activeElement !== element) return
    placeCaret(element, runs, caret.current)
    caret.current = null
  })

  // Keep the selection in model offsets, so the tool row and the menus can act on it after the focus left.
  useEffect(() => {
    const update = () => {
      const element = root.current
      if (!element || composing.current) return
      const next = currentRange(element, runs)
      if (!next) return
      last.current = next
      setRange((old) => (old.from === next.from && old.to === next.to ? old : next))
    }
    document.addEventListener("selectionchange", update)
    return () => document.removeEventListener("selectionchange", update)
  }, [runs])

  const insertAt = useCallback(
    (inserted: Run[], at: Range = last.current, inherit = true) => {
      const cleared = remove(runs, at.from, at.to)
      const length = inserted.reduce((sum, run) => sum + lengthOf(run), 0)
      commit(insert(cleared, at.from, inserted, inherit), { from: at.from + length, to: at.from + length })
      setDismissedAt(null)
      setCompletionIndex(0)
      root.current?.focus()
    },
    [runs, commit],
  )

  const handleInsert = useCallback(
    (payload: InsertPayload) => {
      if (payload.kind === "block") {
        insertAt([{ kind: "raw", source: payload.source, style: {} }])
        return
      }
      insertAt([
        {
          kind: "placeholder",
          name: payload.arg.name,
          k: payload.style ? payload.arg.kind : undefined,
          s: payload.style,
          style: {},
        },
      ])
    },
    [insertAt],
  )

  const acceptCandidate = useCallback(
    (candidate: CompletionCandidate) => {
      if (!inlineTrigger) return
      const at = { from: inlineTrigger.start, to: range.from }
      if (candidate.kind === "placeholder") {
        insertAt([{ kind: "placeholder", name: candidate.arg.name, style: {} }], at)
        return
      }
      const defaults = defaultBindingsFor(candidate.block, allArgs)
      const source = formatBlockRef(candidate.block.key, defaults)
      const hasRequiredParams = candidate.block.parameters.some((p) => p.name !== "capital" && p.name !== "case")
      if (hasRequiredParams) setOpenChipOffset(at.from)
      insertAt([{ kind: "raw", source, style: {} }], at)
    },
    [inlineTrigger, range.from, allArgs, insertAt],
  )

  useEffect(() => {
    const element = root.current
    if (!element) return undefined
    const onBeforeInput = (event: InputEvent) => {
      if (event.inputType === "insertCompositionText") return
      event.preventDefault()
      const at = currentRange(element, runs) ?? last.current
      const collapsed = at.from === at.to
      switch (event.inputType) {
        case "insertText":
        case "insertReplacementText": {
          const text = event.data ?? event.dataTransfer?.getData("text/plain") ?? ""
          insertAt(textRuns(text, multiline), at)
          return
        }
        case "insertFromPaste":
        case "insertFromDrop": {
          const inserted = runsFromClipboard(
            event.dataTransfer,
            format,
            toneTags,
            multiline,
            pound ?? null,
            event.data ?? undefined,
            Boolean(nested),
          )
          if (inserted.length > 0 || at.from < at.to) insertAt(inserted, at, false)
          return
        }
        case "insertParagraph":
        case "insertLineBreak":
          if (multiline) insertAt([{ kind: "break", style: {} }], at)
          return
        case "deleteContentBackward":
        case "deleteWordBackward":
        case "deleteSoftLineBackward":
        case "deleteHardLineBackward": {
          const from = collapsed ? backward(runs, at.from, event.inputType) : at.from
          commit(remove(runs, from, at.to), { from, to: from })
          return
        }
        case "deleteContentForward":
        case "deleteWordForward": {
          const to = collapsed ? forward(runs, at.to, event.inputType) : at.to
          commit(remove(runs, at.from, to), { from: at.from, to: at.from })
          return
        }
        case "deleteByCut":
        case "deleteContent":
          commit(remove(runs, at.from, at.to), { from: at.from, to: at.from })
          return
        case "historyUndo":
          undo()
          return
        case "historyRedo":
          redo()
          return
        case "formatBold":
          toggle("bold", at)
          return
        case "formatItalic":
          toggle("italic", at)
          return
        case "formatUnderline":
          toggle("underlined", at)
          return
      }
    }
    const onCompositionStart = () => {
      composing.current = true
    }
    const onCompositionEnd = () => {
      composing.current = false
      const read = readDom(element, runs)
      history.current.past.push({ runs, range: last.current })
      history.current.future = []
      caret.current = read.caret
      last.current = read.caret
      setRange(read.caret)
      refocus.current = true
      setGeneration((value) => value + 1)
      onChange(read.runs)
    }
    const onCopy = (event: ClipboardEvent) => {
      const at = currentRange(element, runs) ?? last.current
      const data = serializeClipboard(runs, at, format, pound ?? null)
      if (!data) return
      event.preventDefault()
      event.clipboardData?.setData("text/plain", data.text)
      event.clipboardData?.setData(RUNS_MIME, data.payload)
    }
    const onCut = (event: ClipboardEvent) => {
      const at = currentRange(element, runs) ?? last.current
      const data = serializeClipboard(runs, at, format, pound ?? null)
      if (!data) return
      event.preventDefault()
      event.clipboardData?.setData("text/plain", data.text)
      event.clipboardData?.setData(RUNS_MIME, data.payload)
      if (!disabled) commit(remove(runs, at.from, at.to), { from: at.from, to: at.from })
    }
    const onPaste = (event: ClipboardEvent) => {
      event.preventDefault()
      if (disabled) return
      const at = currentRange(element, runs) ?? last.current
      const inserted = runsFromClipboard(
        event.clipboardData,
        format,
        toneTags,
        multiline,
        pound ?? null,
        undefined,
        Boolean(nested),
      )
      if (inserted.length > 0 || at.from < at.to) insertAt(inserted, at, false)
    }
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.target !== element) return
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
          setDismissedAt(range.from)
          return
        }
      }
      if ((event.ctrlKey || event.metaKey) && event.key === "Enter" && onQuickNext) {
        event.preventDefault()
        onQuickNext()
        return
      }
      if (!multiline && event.key === "Enter") {
        event.preventDefault()
        return
      }
      if (event.ctrlKey || event.metaKey) {
        const key = event.key.toLowerCase()
        if (key === "z") {
          event.preventDefault()
          if (event.shiftKey) redo()
          else undo()
          return
        }
        if (key === "y" && !event.shiftKey) {
          event.preventDefault()
          redo()
          return
        }
        const at = currentRange(element, runs) ?? last.current
        if (key === "b" && can.decorations.includes("bold")) {
          event.preventDefault()
          toggle("bold", at)
        } else if (key === "i" && can.decorations.includes("italic")) {
          event.preventDefault()
          toggle("italic", at)
        } else if (key === "u" && can.decorations.includes("underlined")) {
          event.preventDefault()
          toggle("underlined", at)
        }
      }
    }
    element.addEventListener("beforeinput", onBeforeInput)
    element.addEventListener("compositionstart", onCompositionStart)
    element.addEventListener("compositionend", onCompositionEnd)
    element.addEventListener("copy", onCopy)
    element.addEventListener("cut", onCut)
    element.addEventListener("paste", onPaste)
    element.addEventListener("keydown", onKeyDown)
    return () => {
      element.removeEventListener("beforeinput", onBeforeInput)
      element.removeEventListener("compositionstart", onCompositionStart)
      element.removeEventListener("compositionend", onCompositionEnd)
      element.removeEventListener("copy", onCopy)
      element.removeEventListener("cut", onCut)
      element.removeEventListener("paste", onPaste)
      element.removeEventListener("keydown", onKeyDown)
    }
  })

  const selected = range.from < range.to
  const shared = useMemo(() => (selected ? commonStyle(runs, range.from, range.to) : {}), [runs, range, selected])
  const empty = runs.length === 0

  return (
    <div className="flex min-w-0 flex-col">
      <Toolbar label={label} nested={nested} end={trailing}>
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
          <GlyphMenu
            glyphs={glyphs}
            disabled={disabled}
            onPick={(name) => insertAt([{ kind: "glyph", name, style: {} }])}
          />
        ) : null}
        {pound === undefined ? null : (
          <NumberButton disabled={disabled} onPress={() => insertAt([{ kind: "raw", source: "#", style: {} }])} />
        )}
        {multiline ? (
          <BreakButton disabled={disabled} onPress={() => insertAt([{ kind: "break", style: {} }])} />
        ) : null}
        <StyleButtons
          format={format}
          style={shared}
          tones={tones}
          args={allArgs}
          fill={fill}
          nested={nested}
          disabled={!selected || disabled}
          onStyle={(change) => restyle(change, range)}
          hover={
            <HoverMenu
              hover={shared.hover ?? []}
              disabled={!selected || disabled}
              onChange={(hover) =>
                restyle((style) => ({ ...style, hover: hover.length > 0 ? hover : undefined }), range)
              }
              args={args}
              slotLabels={slotLabels}
              blocks={blocks}
              glyphs={glyphs}
              fill={fill}
              tones={tones}
              kinds={kinds}
              language={language}
            />
          }
        />
      </Toolbar>
      <div className="relative min-w-0">
        <div
          key={generation}
          ref={root}
          role="textbox"
          lang={language}
          aria-label={label}
          aria-multiline={multiline}
          contentEditable={!disabled}
          aria-disabled={disabled || undefined}
          suppressContentEditableWarning
          spellCheck={false}
          data-slot="input-group-control"
          data-focus-field={focusField}
          data-empty={empty || undefined}
          data-placeholder={t("steward.message-editor.empty")}
          onFocus={() => {
            setFocused(true)
            onFocus?.()
          }}
          onBlur={() => setFocused(false)}
          className={cn(
            compact
              ? singleLine
                ? "min-h-8 px-2 py-1"
                : "min-h-10 max-h-36 overflow-y-auto px-2 py-1"
              : singleLine
                ? "min-h-8 px-2.5 py-1.5"
                : "min-h-12 px-2.5 py-2",
            "w-full min-w-0 rounded-b-md bg-control text-body text-foreground break-words whitespace-pre-wrap outline-none max-md:text-base",
            "data-[empty]:before:text-muted-foreground data-[empty]:before:content-[attr(data-placeholder)]",
            nested && "rounded-md",
          )}
        >
          {shown.map((run, index) => (
            <RunView
              key={run.kind === "raw" ? `raw:${index}:${run.source}` : index}
              index={index}
              offset={offsets[index] ?? 0}
              selected={
                focused &&
                range.from < range.to &&
                range.from <= (offsets[index] ?? 0) &&
                range.to >= (offsets[index] ?? 0) + lengthOf(run)
              }
              run={run}
              format={format}
              args={allArgs}
              kinds={kinds}
              blocks={blocks}
              glyphs={glyphs}
              fill={fill}
              language={language}
              disabled={disabled}
              openChipOffset={openChipOffset}
              onOpenChipConsumed={() => setOpenChipOffset(null)}
              onSelect={(at) => select({ from: at, to: at + 1 })}
              onResume={(at) => select({ from: at, to: at })}
              onFormat={(runAt, offsetAt, kind, value) => {
                const original = runs[runAt]
                if (original.kind !== "placeholder") return
                commit(runs.with(runAt, { ...original, k: value === undefined ? undefined : kind, s: value }), {
                  from: offsetAt,
                  to: offsetAt,
                })
                root.current?.focus()
              }}
              onUpdateBlock={(runAt, nextSource) => {
                const next = runs.with(runAt, { ...runs[runAt], kind: "raw", source: nextSource })
                commit(next, last.current)
              }}
              onRemoveRun={(runAt, offsetAt) => {
                commit(runs.toSpliced(runAt, 1), { from: offsetAt, to: offsetAt })
              }}
            />
          ))}
          {runs[runs.length - 1]?.kind === "break" ? <br /> : null}
        </div>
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

function HoverMenu({
  hover,
  onChange,
  disabled,
  args,
  slotLabels,
  blocks,
  glyphs,
  fill,
  tones,
  kinds,
  language,
}: {
  hover: Run[]
  onChange: (hover: Run[]) => void
  disabled?: boolean
  args: MessageArg[]
  slotLabels: MessageArg[]
  blocks: readonly TranslationBlock[]
  glyphs: GlyphInfo[]
  fill: Fill
  tones: Tones
  kinds: Record<string, string[]>
  language: string
}) {
  const [draft, setDraft] = useState<Run[]>(hover)
  const [open, setOpen] = useState(false)
  const label = t("steward.message-editor.hover")
  return (
    <Popover
      open={open}
      onOpenChange={(next) => {
        if (next) setDraft(hover)
        setOpen(next)
      }}
    >
      <PopoverTrigger asChild>
        <MenuTrigger label={label} pressed={hover.length > 0} disabled={disabled}>
          <ChatTextIcon aria-hidden />
        </MenuTrigger>
      </PopoverTrigger>
      <PopoverContent align="start" className="flex w-88 flex-col gap-2">
        <VisualEditor
          runs={draft}
          onChange={setDraft}
          format="MINIMESSAGE"
          args={args}
          slotLabels={slotLabels}
          blocks={[...blocks]}
          glyphs={glyphs}
          fill={fill}
          tones={tones}
          kinds={kinds}
          label={label}
          language={language}
          nested
        />
        <div className="flex gap-2">
          <Button
            type="button"
            className="flex-1"
            onClick={() => {
              onChange(draft)
              setOpen(false)
            }}
          >
            {t("steward.message-editor.apply")}
          </Button>
          {hover.length > 0 ? (
            <Button
              type="button"
              variant="outline"
              onClick={() => {
                onChange([])
                setOpen(false)
              }}
            >
              {t("steward.message-editor.remove")}
            </Button>
          ) : null}
        </div>
      </PopoverContent>
    </Popover>
  )
}
