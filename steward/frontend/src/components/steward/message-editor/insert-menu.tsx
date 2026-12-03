import { useEffect, useLayoutEffect, useMemo, useRef, useState, type KeyboardEvent } from "react"
import {
  ArrowLeftIcon,
  BracketsCurlyIcon,
  CaretDownIcon,
  CaretRightIcon,
  CheckIcon,
  GearIcon,
} from "@/components/ui/icons"

import type { MessageArg, TranslationBlock } from "@/lib/api"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover"
import { Hint } from "@/components/steward/status"
import type { Fill } from "@/components/steward/message-editor/examples"
import { PlaceholderChip } from "@/components/steward/message-editor/parts"
import { MenuTrigger } from "@/components/steward/message-editor/tools"
import { BlockBindingFields, BlockPreviewPair } from "@/components/steward/message-editor/block-chip"
import {
  defaultBindingsFor,
  formatBlockRef,
  hasConfigurableParameters,
  matchesArg,
  matchesBlock,
  resolveBlockPreview,
  type InlineTrigger,
} from "@/components/steward/message-editor/block-utils"

/** What the Insert popover or inline completion inserts into the editor. */
export type InsertPayload =
  | { kind: "placeholder"; arg: MessageArg; style?: string }
  | { kind: "block"; key: string; source: string; configure?: boolean }

type FlatItem =
  | { id: string; kind: "placeholder"; arg: MessageArg; style?: string }
  | { id: string; kind: "block"; block: TranslationBlock; configure: boolean }

/**
 * Structured four-section Insert popover: local placeholders (with placed/unused state, kind, style and live example),
 * building blocks (@terms.*, @values.*, @snippets.* with EN/DE preview and binding controls), slot labels, and collapsed globals.
 */
export function InsertMenu({
  args,
  slotLabels = [],
  blocks,
  used,
  fill,
  kinds,
  disabled,
  onInsert,
}: {
  args: readonly MessageArg[]
  slotLabels?: readonly MessageArg[]
  blocks: readonly TranslationBlock[]
  used: ReadonlySet<string>
  fill: Fill
  kinds: Record<string, string[]>
  disabled?: boolean
  onInsert: (payload: InsertPayload) => void
}) {
  const [open, setOpen] = useState(false)
  const [query, setQuery] = useState("")
  const [globalsOpen, setGlobalsOpen] = useState(false)
  const [activeIndex, setActiveIndex] = useState(0)
  const [configuring, setConfiguring] = useState<{
    block: TranslationBlock
    bindings: Record<string, string>
  } | null>(null)
  const searchRef = useRef<HTMLInputElement>(null)

  const localArgs = useMemo(() => args.filter((arg) => !arg.action && !arg.global), [args])
  const globalArgs = useMemo(() => args.filter((arg) => !arg.action && arg.global), [args])
  const allArgs = useMemo(() => [...args, ...slotLabels], [args, slotLabels])

  const filteredLocal = useMemo(
    () => localArgs.filter((arg) => matchesArg(arg, fill(arg.name), query)),
    [localArgs, fill, query],
  )
  const filteredBlocks = useMemo(() => blocks.filter((block) => matchesBlock(block, query)), [blocks, query])
  const filteredSlots = useMemo(
    () => slotLabels.filter((arg) => matchesArg(arg, fill(arg.name), query)),
    [slotLabels, fill, query],
  )
  const filteredGlobals = useMemo(
    () => globalArgs.filter((arg) => matchesArg(arg, fill(arg.name), query)),
    [globalArgs, fill, query],
  )

  const showGlobals = globalsOpen || (query.trim() !== "" && filteredGlobals.length > 0)

  const flatItems = useMemo<FlatItem[]>(() => {
    const items: FlatItem[] = []
    for (const arg of filteredLocal) items.push({ id: `local:${arg.name}`, kind: "placeholder", arg })
    for (const block of filteredBlocks) {
      items.push({
        id: `block:${block.key}`,
        kind: "block",
        block,
        configure: block.parameters.some((p) => p.name !== "capital" && p.name !== "case"),
      })
    }
    for (const arg of filteredSlots) items.push({ id: `slot:${arg.name}`, kind: "placeholder", arg })
    if (showGlobals) {
      for (const arg of filteredGlobals) items.push({ id: `global:${arg.name}`, kind: "placeholder", arg })
    }
    return items
  }, [filteredLocal, filteredBlocks, filteredSlots, filteredGlobals, showGlobals])

  const clampedIndex = flatItems.length === 0 ? 0 : Math.min(activeIndex, flatItems.length - 1)
  const hasAnything = localArgs.length > 0 || blocks.length > 0 || slotLabels.length > 0 || globalArgs.length > 0

  useEffect(() => {
    if (open && !configuring) {
      requestAnimationFrame(() => searchRef.current?.focus())
    }
  }, [open, configuring])

  const closeAndReset = () => {
    setOpen(false)
    setQuery("")
    setConfiguring(null)
    setActiveIndex(0)
  }

  const pickPlaceholder = (arg: MessageArg, style?: string) => {
    onInsert({ kind: "placeholder", arg, style })
    closeAndReset()
  }

  const pickBlock = (block: TranslationBlock, forceConfigure = false) => {
    const needsConfig = forceConfigure || block.parameters.some((p) => p.name !== "capital" && p.name !== "case")
    if (needsConfig) {
      setConfiguring({ block, bindings: defaultBindingsFor(block, allArgs) })
      return
    }
    onInsert({ kind: "block", key: block.key, source: formatBlockRef(block.key, {}) })
    closeAndReset()
  }

  const confirmBlock = () => {
    if (!configuring) return
    onInsert({
      kind: "block",
      key: configuring.block.key,
      source: formatBlockRef(configuring.block.key, configuring.bindings),
    })
    closeAndReset()
  }

  const handleSearchKeyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    if (event.key === "ArrowDown") {
      event.preventDefault()
      if (flatItems.length > 0) setActiveIndex((clampedIndex + 1) % flatItems.length)
    } else if (event.key === "ArrowUp") {
      event.preventDefault()
      if (flatItems.length > 0) setActiveIndex((clampedIndex - 1 + flatItems.length) % flatItems.length)
    } else if (event.key === "Enter") {
      const current = flatItems[clampedIndex]
      if (!current) return
      event.preventDefault()
      if (current.kind === "placeholder") pickPlaceholder(current.arg, current.style)
      else pickBlock(current.block, current.configure)
    } else if (event.key === "Escape") {
      event.preventDefault()
      closeAndReset()
    }
  }

  const indexOf = (id: string) => flatItems.findIndex((item) => item.id === id)

  return (
    <Popover
      open={open}
      onOpenChange={(next) => {
        if (!next) {
          closeAndReset()
        } else {
          setQuery("")
          setConfiguring(null)
          setActiveIndex(0)
          setOpen(true)
        }
      }}
    >
      <PopoverTrigger asChild>
        <MenuTrigger label={t("steward.message-editor.insert")} disabled={disabled || !hasAnything}>
          <BracketsCurlyIcon aria-hidden />
        </MenuTrigger>
      </PopoverTrigger>
      <PopoverContent
        align="start"
        collisionPadding={8}
        className="flex max-h-[min(var(--spacing-insert-menu),var(--radix-popover-content-available-height))] w-96 max-w-[calc(100vw-(--spacing(4)))] flex-col overflow-hidden p-0"
      >
        {configuring ? (
          <div className="flex flex-col gap-3 p-3">
            <div className="flex items-center gap-2">
              <Button
                type="button"
                variant="ghost"
                size="icon-xs"
                aria-label={t("steward.message-editor.back")}
                onClick={() => setConfiguring(null)}
              >
                <ArrowLeftIcon aria-hidden />
              </Button>
              <div className="flex min-w-0 flex-1 flex-col">
                <span className="truncate text-label font-medium text-foreground">{configuring.block.name}</span>
                <span className="truncate font-mono text-caption text-muted-foreground">
                  {`@${configuring.block.key}`}
                </span>
              </div>
            </div>
            <BlockBindingFields
              block={configuring.block}
              bindings={configuring.bindings}
              onChange={(bindings) => setConfiguring({ ...configuring, bindings })}
              args={allArgs}
            />
            <div className="flex items-center justify-end gap-2">
              <Button type="button" size="sm" variant="ghost" onClick={() => setConfiguring(null)}>
                {t("steward.message-editor.back")}
              </Button>
              <Button type="button" size="sm" onClick={confirmBlock}>
                {t("steward.message-editor.insert-block")}
              </Button>
            </div>
          </div>
        ) : (
          <>
            <div className="border-b border-border p-2">
              <Input
                ref={searchRef}
                aria-label={t("steward.message-editor.search-insert")}
                placeholder={t("steward.message-editor.search-insert")}
                value={query}
                spellCheck={false}
                className="h-8 text-sm max-md:text-base"
                onChange={(event) => {
                  setQuery(event.target.value)
                  setActiveIndex(0)
                }}
                onKeyDown={handleSearchKeyDown}
              />
            </div>
            <div role="listbox" aria-label={t("steward.message-editor.insert")} className="flex-1 overflow-y-auto p-1">
              {filteredLocal.length > 0 ? <SectionHeading label={t("steward.message-editor.section-local")} /> : null}
              {filteredLocal.map((arg) => {
                const idx = indexOf(`local:${arg.name}`)
                const styles = arg.kind ? (kinds[arg.kind] ?? []) : []
                return (
                  <PlaceholderRow
                    key={arg.name}
                    arg={arg}
                    example={fill(arg.name)}
                    placed={used.has(arg.name)}
                    styles={styles}
                    active={idx === clampedIndex}
                    onHover={() => setActiveIndex(idx)}
                    onPick={(style) => pickPlaceholder(arg, style)}
                  />
                )
              })}

              {filteredBlocks.length > 0 ? <SectionHeading label={t("steward.message-editor.section-blocks")} /> : null}
              {filteredBlocks.map((block) => {
                const idx = indexOf(`block:${block.key}`)
                return (
                  <BlockRow
                    key={block.key}
                    block={block}
                    active={idx === clampedIndex}
                    onHover={() => setActiveIndex(idx)}
                    onPick={() => pickBlock(block, false)}
                    onConfigure={() => pickBlock(block, true)}
                  />
                )
              })}

              {filteredSlots.length > 0 ? <SectionHeading label={t("steward.message-editor.section-slots")} /> : null}
              {filteredSlots.map((arg) => {
                const idx = indexOf(`slot:${arg.name}`)
                return (
                  <PlaceholderRow
                    key={arg.name}
                    arg={arg}
                    example={fill(arg.name)}
                    placed={used.has(arg.name)}
                    styles={[]}
                    active={idx === clampedIndex}
                    onHover={() => setActiveIndex(idx)}
                    onPick={() => pickPlaceholder(arg)}
                  />
                )
              })}

              {filteredGlobals.length > 0 ? (
                <div className="mt-1 border-t border-border pt-1">
                  <button
                    type="button"
                    aria-expanded={showGlobals}
                    onMouseDown={(event) => event.preventDefault()}
                    onClick={() => setGlobalsOpen((value) => !value)}
                    className="flex min-h-control w-full items-center gap-1.5 rounded-md px-2 text-left text-caption font-medium text-muted-foreground hover:bg-control"
                  >
                    {showGlobals ? (
                      <CaretDownIcon aria-hidden className="size-3.5 shrink-0" />
                    ) : (
                      <CaretRightIcon aria-hidden className="size-3.5 shrink-0" />
                    )}
                    <span>{t("steward.message-editor.section-globals")}</span>
                    <span className="ml-auto tabular-nums">{filteredGlobals.length}</span>
                  </button>
                  {showGlobals
                    ? filteredGlobals.map((arg) => {
                        const idx = indexOf(`global:${arg.name}`)
                        const styles = arg.kind ? (kinds[arg.kind] ?? []) : []
                        return (
                          <PlaceholderRow
                            key={arg.name}
                            arg={arg}
                            example={fill(arg.name)}
                            placed={used.has(arg.name)}
                            styles={styles}
                            active={idx === clampedIndex}
                            onHover={() => setActiveIndex(idx)}
                            onPick={(style) => pickPlaceholder(arg, style)}
                          />
                        )
                      })
                    : null}
                </div>
              ) : null}

              {flatItems.length === 0 && filteredGlobals.length === 0 ? (
                <p className="px-2 py-4 text-center text-caption text-muted-foreground">
                  {t("steward.message-editor.no-matches")}
                </p>
              ) : null}
            </div>
          </>
        )}
      </PopoverContent>
    </Popover>
  )
}

function SectionHeading({ label }: { label: string }) {
  return <div className="px-2 pt-2 pb-1 text-caption font-medium text-muted-foreground first:pt-1">{label}</div>
}

function PlaceholderRow({
  arg,
  example,
  placed,
  styles,
  active,
  onHover,
  onPick,
}: {
  arg: MessageArg
  example: string
  placed: boolean
  styles: readonly string[]
  active: boolean
  onHover: () => void
  onPick: (style?: string) => void
}) {
  return (
    <div
      role="option"
      aria-selected={active}
      onMouseEnter={onHover}
      className={cn("flex flex-col gap-1 rounded-md px-2 py-1.5", active && "bg-control")}
    >
      <button
        type="button"
        onMouseDown={(event) => event.preventDefault()}
        onClick={() => onPick()}
        className="flex min-w-0 items-center justify-between gap-2 text-left"
      >
        <span className="flex min-w-0 items-center gap-1.5">
          <PlaceholderChip name={arg.name} global={arg.global} />
          {arg.kind ? <span className="shrink-0 text-badge text-muted-foreground">{arg.kind}</span> : null}
        </span>
        <span className="flex shrink-0 items-center gap-1.5 text-caption text-muted-foreground">
          {placed ? (
            <span className="inline-flex items-center gap-0.5 text-badge text-muted-foreground">
              <CheckIcon aria-hidden className="size-3" />
              {t("steward.message-editor.placed")}
            </span>
          ) : (
            <span className="text-badge text-muted-foreground">{t("steward.message-editor.unused")}</span>
          )}
        </span>
      </button>
      {example ? <span className="truncate pl-0.5 text-caption text-muted-foreground">{example}</span> : null}
      {styles.length > 0 ? (
        <div className="flex flex-wrap gap-1 pt-0.5">
          {styles.map((style) => (
            <button
              key={style}
              type="button"
              onMouseDown={(event) => event.preventDefault()}
              onClick={(event) => {
                event.stopPropagation()
                onPick(style)
              }}
              className="rounded-sm border border-border bg-background px-1.5 py-0.5 font-mono text-badge text-muted-foreground hover:bg-control-hover hover:text-foreground"
            >
              {style}
            </button>
          ))}
        </div>
      ) : null}
    </div>
  )
}

function BlockRow({
  block,
  active,
  onHover,
  onPick,
  onConfigure,
}: {
  block: TranslationBlock
  active: boolean
  onHover: () => void
  onPick: () => void
  onConfigure: () => void
}) {
  const configurable = hasConfigurableParameters(block)
  return (
    <div
      role="option"
      aria-selected={active}
      onMouseEnter={onHover}
      className={cn("flex items-start gap-1 rounded-md px-2 py-1.5", active && "bg-control")}
    >
      <button
        type="button"
        onMouseDown={(event) => event.preventDefault()}
        onClick={onPick}
        className="flex min-w-0 flex-1 flex-col gap-1 text-left"
      >
        <span className="flex min-w-0 items-center gap-1.5">
          <span className="truncate font-mono text-caption text-primary-text">{`@${block.key}`}</span>
        </span>
        <BlockPreviewPair block={block} />
      </button>
      {configurable ? (
        <Hint tip={t("steward.message-editor.configure-block")}>
          <Button
            type="button"
            variant="ghost"
            size="icon-xs"
            aria-label={`${t("steward.message-editor.configure-block")} @${block.key}`}
            onMouseDown={(event) => event.preventDefault()}
            onClick={(event) => {
              event.stopPropagation()
              onConfigure()
            }}
          >
            <GearIcon aria-hidden />
          </Button>
        </Hint>
      ) : null}
    </div>
  )
}

/** One candidate row in the inline `{` / `@` completion popup. */
export type CompletionCandidate =
  | { id: string; kind: "placeholder"; arg: MessageArg; example: string; placed: boolean }
  | { id: string; kind: "block"; block: TranslationBlock; preview: string }

const MAX_COMPLETIONS = 10

/** Computes the ranked inline completion candidates for an active `{` or `@` trigger. */
export function completionCandidates(
  trigger: InlineTrigger,
  args: readonly MessageArg[],
  slotLabels: readonly MessageArg[],
  blocks: readonly TranslationBlock[],
  used: ReadonlySet<string>,
  fill: Fill,
  language: string,
): CompletionCandidate[] {
  const blocksOnly = trigger.trigger === "@" || trigger.query.startsWith("@")
  const out: CompletionCandidate[] = []

  if (!blocksOnly) {
    const local = args.filter((arg) => !arg.action && !arg.global)
    for (const arg of local) {
      const example = fill(arg.name)
      if (matchesArg(arg, example, trigger.query)) {
        out.push({ id: `local:${arg.name}`, kind: "placeholder", arg, example, placed: used.has(arg.name) })
      }
    }
    for (const arg of slotLabels) {
      const example = fill(arg.name)
      if (matchesArg(arg, example, trigger.query)) {
        out.push({ id: `slot:${arg.name}`, kind: "placeholder", arg, example, placed: used.has(arg.name) })
      }
    }
  }

  for (const block of blocks) {
    if (matchesBlock(block, trigger.query)) {
      out.push({
        id: `block:${block.key}`,
        kind: "block",
        block,
        preview: resolveBlockPreview(block, {}, language),
      })
    }
  }

  if (!blocksOnly) {
    const globals = args.filter((arg) => !arg.action && arg.global)
    for (const arg of globals) {
      const example = fill(arg.name)
      if (matchesArg(arg, example, trigger.query)) {
        out.push({ id: `global:${arg.name}`, kind: "placeholder", arg, example, placed: used.has(arg.name) })
      }
    }
  }

  return out.slice(0, MAX_COMPLETIONS)
}

/** Floating inline completion listbox opened while typing `{` or `@` inside an editor. */
export function InlineCompletion({
  candidates,
  activeIndex,
  onHover,
  onSelect,
}: {
  candidates: readonly CompletionCandidate[]
  activeIndex: number
  onHover: (index: number) => void
  onSelect: (candidate: CompletionCandidate) => void
}) {
  const ref = useRef<HTMLDivElement>(null)
  const [alignEnd, setAlignEnd] = useState(false)

  useLayoutEffect(() => {
    const element = ref.current
    if (!element || candidates.length === 0) return
    const parentRect = element.parentElement?.getBoundingClientRect()
    if (!parentRect) return
    const popupWidth = element.offsetWidth || 320
    const overflowsRight = parentRect.left + popupWidth > window.innerWidth - 16
    const fitsFromRight = parentRect.right - popupWidth >= 16
    setAlignEnd(overflowsRight && fitsFromRight)
  }, [candidates.length])

  if (candidates.length === 0) return null
  return (
    <div
      ref={ref}
      role="listbox"
      aria-label={t("steward.message-editor.insert")}
      className={cn(
        "absolute top-full z-30 mt-1 max-h-64 w-80 min-w-72 max-w-[calc(100vw-(--spacing(8)))] overflow-y-auto rounded-md border border-border bg-popover p-1 shadow-md",
        alignEnd ? "right-0" : "left-0",
      )}
    >
      {candidates.map((candidate, index) => {
        const active = index === activeIndex
        if (candidate.kind === "placeholder") {
          return (
            <button
              key={candidate.id}
              type="button"
              role="option"
              aria-selected={active}
              onMouseDown={(event) => event.preventDefault()}
              onMouseEnter={() => onHover(index)}
              onClick={() => onSelect(candidate)}
              className={cn(
                "flex min-h-control w-full min-w-0 items-center justify-between gap-2 rounded-md px-2 text-left",
                active && "bg-control",
              )}
            >
              <span className="flex min-w-0 items-center gap-1.5">
                <PlaceholderChip name={candidate.arg.name} global={candidate.arg.global} />
                {candidate.arg.kind ? (
                  <span className="shrink-0 text-badge text-muted-foreground">{candidate.arg.kind}</span>
                ) : null}
              </span>
              <span className="truncate text-caption text-muted-foreground">{candidate.example}</span>
            </button>
          )
        }
        return (
          <button
            key={candidate.id}
            type="button"
            role="option"
            aria-selected={active}
            onMouseDown={(event) => event.preventDefault()}
            onMouseEnter={() => onHover(index)}
            onClick={() => onSelect(candidate)}
            className={cn(
              "flex min-h-control w-full min-w-0 items-center justify-between gap-2 rounded-md px-2 text-left",
              active && "bg-control",
            )}
          >
            <span className="flex min-w-0 items-center gap-1.5">
              <span className="truncate font-mono text-caption text-primary-text">{`@${candidate.block.key}`}</span>
            </span>
            <span className="truncate text-caption text-muted-foreground">{candidate.preview}</span>
          </button>
        )
      })}
    </div>
  )
}
