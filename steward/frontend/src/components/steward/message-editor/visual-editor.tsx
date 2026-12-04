import { Hint } from "@/components/steward/status"
import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from "react"
import type { ReactNode } from "react"
import { ChatTextIcon } from "@/components/ui/icons"
import { cn } from "@/lib/utils"

import type { GlyphInfo, MessageArg, TranslationBlock } from "@/lib/api"
import {
  applyStyle,
  capabilities,
  commonStyle,
  gradientAt,
  insert,
  inside,
  lengthOf,
  textRuns,
  remove,
  shadowOf,
  totalLength,
} from "@/lib/rich-text"
import type { Format, Run, Style } from "@/lib/rich-text"
import { t } from "@/lib/texts"
import { Button } from "@/components/ui/button"
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover"
import type { Fill } from "@/components/steward/message-editor/examples"
import { GlyphMenu, PlaceholderChip, rawChip, StyleButtons } from "@/components/steward/message-editor/parts"
import { BreakButton, MenuTrigger, NumberButton, Toolbar } from "@/components/steward/message-editor/tools"
import { BlockLink, Glyph, type Tones } from "@/components/steward/message-editor/preview"
import { ValueFormatChip } from "@/components/steward/message-editor/value-format-chip"
import { BlockChip } from "@/components/steward/message-editor/block-chip"
import {
  defaultBindingsFor,
  findInlineTrigger,
  formatBlockRef,
  parseBlockRef,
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
  gradientSpan,
  marksOf,
  modelOffset,
  placeCaret,
  readDom,
  surfaceStyle,
  textBeforeCaret,
  textStyle,
  type Range,
} from "@/components/steward/message-editor/visual-dom"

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
  const history = useRef<{ past: Run[][]; future: Run[][] }>({ past: [], future: [] })
  const composing = useRef(false)
  const can = capabilities(format)
  const multiline = !nested && !singleLine
  const shown = around ? runs.map((run) => ({ ...run, style: inside(around, run.style) })) : runs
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
      history.current.past.push(runs)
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
    history.current.future.push(runs)
    const at = { from: totalLength(previous), to: totalLength(previous) }
    caret.current = at
    last.current = at
    setRange(at)
    onChange(previous)
  }

  function redo() {
    const next = history.current.future.pop()
    if (!next) return
    history.current.past.push(runs)
    const at = { from: totalLength(next), to: totalLength(next) }
    caret.current = at
    last.current = at
    setRange(at)
    onChange(next)
  }

  function restyle(change: (style: Style) => Style, at: Range = last.current) {
    if (at.from === at.to) return
    commit(applyStyle(runs, at.from, at.to, change), at)
  }

  function toggle(decoration: "bold" | "italic" | "underlined", at: Range) {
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
    if (!element || !caret.current || document.activeElement !== element) return
    placeCaret(element, runs, caret.current)
    caret.current = null
  })

  // Keep the selection in model offsets, so the tool row and the menus can act on it after the focus left.
  useEffect(() => {
    const update = () => {
      const element = root.current
      const selection = document.getSelection()
      if (!element || !selection || selection.rangeCount === 0 || composing.current) return
      if (!element.contains(selection.anchorNode) || !element.contains(selection.focusNode)) return
      const a = modelOffset(element, runs, selection.anchorNode!, selection.anchorOffset)
      const b = modelOffset(element, runs, selection.focusNode!, selection.focusOffset)
      const next = { from: Math.min(a, b), to: Math.max(a, b) }
      last.current = next
      setRange((old) => (old.from === next.from && old.to === next.to ? old : next))
    }
    document.addEventListener("selectionchange", update)
    return () => document.removeEventListener("selectionchange", update)
  }, [runs])

  const insertAt = useCallback(
    (inserted: Run[], at: Range = last.current) => {
      const cleared = remove(runs, at.from, at.to)
      const length = inserted.reduce((sum, run) => sum + lengthOf(run), 0)
      commit(insert(cleared, at.from, inserted), { from: at.from + length, to: at.from + length })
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
        case "insertReplacementText":
        case "insertFromPaste":
        case "insertFromDrop": {
          const text = event.data ?? event.dataTransfer?.getData("text/plain") ?? ""
          insertAt(textRuns(text, multiline), at)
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
      caret.current = read.caret
      last.current = read.caret
      history.current.past.push(runs)
      setGeneration((value) => value + 1)
      onChange(read.runs)
    }
    const onPaste = (event: ClipboardEvent) => {
      event.preventDefault()
      const raw = event.clipboardData?.getData("text/plain") ?? ""
      const text = singleLine ? raw.replace(/\s*\n\s*/g, " ") : raw
      insertAt(textRuns(text, multiline), currentRange(element, runs) ?? last.current)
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
      if (singleLine && event.key === "Enter") {
        event.preventDefault()
        return
      }
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === "z") {
        event.preventDefault()
        if (event.shiftKey) redo()
        else undo()
      }
    }
    element.addEventListener("beforeinput", onBeforeInput)
    element.addEventListener("compositionstart", onCompositionStart)
    element.addEventListener("compositionend", onCompositionEnd)
    element.addEventListener("paste", onPaste)
    element.addEventListener("keydown", onKeyDown)
    return () => {
      element.removeEventListener("beforeinput", onBeforeInput)
      element.removeEventListener("compositionstart", onCompositionStart)
      element.removeEventListener("compositionend", onCompositionEnd)
      element.removeEventListener("paste", onPaste)
      element.removeEventListener("keydown", onKeyDown)
    }
  })

  const selected = range.from < range.to
  const shared = useMemo(() => (selected ? commonStyle(runs, range.from, range.to) : {}), [runs, range, selected])
  const canInlineFormat =
    !disabled && allArgs.some((arg) => arg.kind !== undefined && (kinds[arg.kind]?.length ?? 0) > 0)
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
              : "min-h-12 px-2.5 py-2",
            "w-full min-w-0 break-words whitespace-pre-wrap outline-none",
            "data-[empty]:before:text-muted-foreground data-[empty]:before:content-[attr(data-placeholder)]",
            nested && "rounded-md",
            canInlineFormat && "pointer-coarse:leading-10",
            format === "MINIMESSAGE" && "font-mono",
            format === "PLAIN" && "text-sm max-md:text-base",
            format === "DISCORD_MARKDOWN" && "text-[15px] leading-[1.375] max-md:text-base",
          )}
          style={surfaceStyle(format)}
        >
          {shown.map((run, index) => (
            <RunView
              key={run.kind === "raw" ? `raw:${index}:${run.source}` : index}
              index={index}
              run={run}
              runs={shown}
              format={format}
              args={allArgs}
              kinds={kinds}
              blocks={blocks}
              glyphs={glyphs}
              fill={fill}
              tones={tones}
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

function RunView({
  index,
  run,
  runs,
  format,
  args,
  kinds,
  blocks,
  glyphs,
  fill,
  tones,
  language,
  disabled,
  openChipOffset,
  onOpenChipConsumed,
  onSelect,
  onResume,
  onFormat,
  onUpdateBlock,
  onRemoveRun,
}: {
  index: number
  run: Run
  runs: Run[]
  format: Format
  args: MessageArg[]
  kinds: Record<string, string[]>
  blocks: readonly TranslationBlock[]
  glyphs: GlyphInfo[]
  fill: Fill
  tones: Tones
  language: string
  disabled?: boolean
  openChipOffset: number | null
  onOpenChipConsumed: () => void
  onSelect: (at: number) => void
  onResume: (at: number) => void
  onFormat: (index: number, at: number, kind: string, value: string | undefined) => void
  onUpdateBlock: (runAt: number, nextSource: string) => void
  onRemoveRun: (runAt: number, offsetAt: number) => void
}) {
  const minecraft = format === "MINIMESSAGE"
  const marks = marksOf(run.style, format)
  const startOf = () => runs.slice(0, index).reduce((sum, before) => sum + lengthOf(before), 0)
  switch (run.kind) {
    case "text": {
      if (minecraft && run.style.gradient) {
        const { start, total } = gradientSpan(runs, index)
        const colours = run.style.gradient
        return (
          <span data-run={index} style={{ ...textStyle(run.style, format, tones), ...marks }}>
            {Array.from(run.text).map((char, at) => {
              const colour = gradientAt(colours, total <= 1 ? 0 : (start + at) / (total - 1))
              return (
                <span key={at} style={{ color: colour, textShadow: `2px 2px 0 ${shadowOf(colour)}` }}>
                  {char}
                </span>
              )
            })}
          </span>
        )
      }
      return (
        <span data-run={index} style={{ ...textStyle(run.style, format, tones), ...marks }}>
          {run.text}
        </span>
      )
    }
    case "placeholder": {
      const arg = args.find((candidate) => candidate.name === run.name)
      const kind = arg?.kind
      const styles = kind ? kinds[kind] : undefined
      if (kind && styles?.length && !disabled) {
        const after = startOf() + 1
        return (
          <span data-run={index} contentEditable={false} style={{ ...textStyle(run.style, format, tones), ...marks }}>
            <ValueFormatChip
              name={run.name}
              kind={kind}
              value={run.s}
              styles={styles}
              fill={fill}
              onChange={(value) => onFormat(index, after, kind, value)}
              onResume={() => onResume(after)}
            />
          </span>
        )
      }
      return (
        <Hint tip={fill(run.name, run.s)}>
          <span
            data-run={index}
            contentEditable={false}
            style={{ ...textStyle(run.style, format, tones), ...marks }}
            onMouseDown={(event) => {
              event.preventDefault()
              if (!disabled) onSelect(startOf())
            }}
          >
            <PlaceholderChip name={run.s ? `${run.name} ${run.s}` : run.name} global={arg?.global} />
          </span>
        </Hint>
      )
    }
    case "glyph":
      return (
        <span data-run={index} contentEditable={false} style={marks}>
          <Glyph name={run.name} glyphs={glyphs} />
        </span>
      )
    case "break":
      return (
        <span data-run={index} contentEditable={false}>
          <span aria-hidden className="text-inline opacity-40 select-none">
            {"↵"}
          </span>
          <br />
        </span>
      )
    case "raw": {
      if (parseBlockRef(run.source)) {
        const at = startOf()
        return (
          <span data-run={index} contentEditable={false} style={{ ...textStyle(run.style, format, tones), ...marks }}>
            <BlockChip
              source={run.source}
              blocks={blocks}
              args={args}
              language={language}
              disabled={disabled}
              openInitially={openChipOffset === at}
              onOpenConsumed={onOpenChipConsumed}
              onSelect={() => onSelect(at)}
              onUpdate={(nextSource) => onUpdateBlock(index, nextSource)}
              onRemove={() => onRemoveRun(index, at)}
            />
          </span>
        )
      }
      const chip = rawChip(run.source)
      return (
        <span
          data-run={index}
          contentEditable={false}
          className={chip ? undefined : "rounded-sm bg-muted px-1 font-mono text-inline text-muted-foreground"}
          style={chip ? { ...textStyle(run.style, format, tones), ...marks } : { textShadow: "none" }}
        >
          {chip ?? <BlockLink block={BLOCK_REFERENCE.exec(run.source)?.[1]}>{run.source}</BlockLink>}
        </span>
      )
    }
    default: {
      const exhaustive: never = run
      throw new Error(`unreachable run kind: ${JSON.stringify(exhaustive)}`)
    }
  }
}

/** The key a building block reference names. */
const BLOCK_REFERENCE = /^\{@([^\s,}]+)/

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
            size="sm"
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
              size="sm"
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
