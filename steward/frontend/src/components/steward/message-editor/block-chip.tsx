import { use, useState } from "react"
import { ArrowSquareOutIcon } from "@/components/ui/icons"

import type { BlockParameter, MessageArg, TranslationBlock } from "@/lib/api"
import { languageName } from "@/lib/language-names"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { Hint } from "@/components/steward/status"
import { OpenBlock } from "@/components/steward/message-editor/preview"
import {
  compatibleArgs,
  formatBlockRef,
  parseBlockRef,
  resolveBlockPreview,
} from "@/components/steward/message-editor/block-utils"

const LITERAL_SENTINEL = "__literal__"
const DEFAULT_SENTINEL = "__default__"

/** Shared parameter-binding controls for a building block, used both in the Insert popover and on block chips. */
export function BlockBindingFields({
  block,
  bindings,
  onChange,
  args,
}: {
  block: TranslationBlock
  bindings: Record<string, string>
  onChange: (next: Record<string, string>) => void
  args: readonly MessageArg[]
}) {
  const showCapital =
    (block.bundle === "terms" || block.bundle === "values") && !block.parameters.some((p) => p.name === "capital")
  const extraKeys = Object.keys(bindings).filter(
    (key) => key !== "capital" && !block.parameters.some((param) => param.name === key),
  )

  const setBinding = (name: string, value: string | undefined) => {
    const next = { ...bindings }
    if (!value) delete next[name]
    else next[name] = value
    onChange(next)
  }

  return (
    <div className="flex flex-col gap-2">
      <BlockPreviewPair block={block} bindings={bindings} />
      {block.parameters.map((param) => (
        <ParameterControl
          key={param.name}
          param={param}
          value={bindings[param.name] ?? ""}
          args={args}
          onChange={(value) => setBinding(param.name, value)}
        />
      ))}
      {extraKeys.map((key) => (
        <div key={key} className="flex flex-col gap-1">
          <span className="font-mono text-caption text-muted-foreground">{key}</span>
          <Input
            aria-label={key}
            value={bindings[key] ?? ""}
            spellCheck={false}
            className="h-8 font-mono text-caption max-md:text-base"
            onChange={(event) => setBinding(key, event.target.value)}
          />
        </div>
      ))}
      {showCapital ? (
        <label className="flex min-h-control cursor-pointer items-center gap-2 text-body text-foreground">
          <input
            type="checkbox"
            checked={bindings.capital === "first"}
            onChange={(event) => setBinding("capital", event.target.checked ? "first" : undefined)}
            className="size-4 accent-primary"
          />
          <span>{t("steward.message-editor.capital-first")}</span>
        </label>
      ) : null}
    </div>
  )
}

function ParameterControl({
  param,
  value,
  args,
  onChange,
}: {
  param: BlockParameter
  value: string
  args: readonly MessageArg[]
  onChange: (value: string | undefined) => void
}) {
  const choices = param.choices ?? []
  const candidates = compatibleArgs(param, args)
  const optionValues = new Set([...choices, ...candidates.map((arg) => arg.name)])
  const isLiteral = value !== "" && !optionValues.has(value)
  const selectValue = value === "" ? DEFAULT_SENTINEL : isLiteral ? LITERAL_SENTINEL : value

  return (
    <div className="flex flex-col gap-1">
      <div className="flex items-center justify-between gap-2">
        <span className="font-mono text-caption text-foreground">{param.name}</span>
        <span className="text-caption text-muted-foreground">{param.kind}</span>
      </div>
      <Select
        value={selectValue}
        onValueChange={(next) => {
          if (next === DEFAULT_SENTINEL) onChange(undefined)
          else if (next === LITERAL_SENTINEL) onChange(param.example || "1")
          else onChange(next)
        }}
      >
        <SelectTrigger aria-label={param.name} className="w-full font-mono text-caption">
          <SelectValue />
        </SelectTrigger>
        <SelectContent>
          <SelectItem value={DEFAULT_SENTINEL} className="text-caption text-muted-foreground">
            {t("steward.message-editor.default-style")}
          </SelectItem>
          {choices.map((choiceValue) => (
            <SelectItem key={`choice:${choiceValue}`} value={choiceValue} className="font-mono text-caption">
              {choiceValue}
            </SelectItem>
          ))}
          {candidates.map((arg) => (
            <SelectItem key={`arg:${arg.name}`} value={arg.name} className="font-mono text-caption">
              {`{${arg.name}}`}
            </SelectItem>
          ))}
          {param.kind === "number" || choices.length === 0 ? (
            <SelectItem value={LITERAL_SENTINEL} className="text-caption">
              {t("steward.message-editor.custom-value")}
            </SelectItem>
          ) : null}
        </SelectContent>
      </Select>
      {isLiteral ? (
        <Input
          aria-label={`${param.name} ${t("steward.message-editor.custom-value")}`}
          value={value}
          inputMode={param.kind === "number" ? "decimal" : undefined}
          spellCheck={false}
          className="h-8 font-mono text-caption max-md:text-base"
          onChange={(event) => onChange(event.target.value)}
        />
      ) : null}
    </div>
  )
}

/** Shows the live EN and DE rendered examples of a building block. */
export function BlockPreviewPair({
  block,
  bindings = {},
}: {
  block: TranslationBlock
  bindings?: Record<string, string>
}) {
  const en = resolveBlockPreview(block, bindings, "en")
  const de = resolveBlockPreview(block, bindings, "de")
  return (
    <div className="flex flex-col gap-0.5 rounded-md border border-border bg-background px-2 py-1.5 text-caption">
      {en ? (
        <div className="flex min-w-0 items-baseline gap-2">
          <span className="shrink-0 text-badge text-muted-foreground">EN</span>
          <span className="min-w-0 truncate text-foreground">{en}</span>
        </div>
      ) : null}
      {de ? (
        <div className="flex min-w-0 items-baseline gap-2">
          <span className="shrink-0 text-badge text-muted-foreground">DE</span>
          <span className="min-w-0 truncate text-muted-foreground">{de}</span>
        </div>
      ) : null}
    </div>
  )
}

/**
 * Interactive visual chip for a `{@...}` building-block reference inside `VisualEditor`.
 * Clicking opens a binding popover to edit parameters, remove the chip or open the block definition.
 */
export function BlockChip({
  source,
  blocks,
  args,
  language,
  disabled,
  selected,
  openInitially,
  onOpenConsumed,
  onSelect,
  onUpdate,
  onRemove,
}: {
  source: string
  blocks: readonly TranslationBlock[]
  args: readonly MessageArg[]
  language: string
  disabled?: boolean
  selected?: boolean
  openInitially?: boolean
  onOpenConsumed?: () => void
  onSelect: () => void
  onUpdate: (nextSource: string) => void
  onRemove: () => void
}) {
  const parsed = parseBlockRef(source)
  const block = parsed ? blocks.find((candidate) => candidate.key === parsed.key) : undefined
  const [open, setOpen] = useState(false)
  const [draft, setDraft] = useState<Record<string, string>>(() => parsed?.bindings ?? {})
  const opener = use(OpenBlock)
  const openBlock = parsed ? opener(parsed.key) : undefined
  const isOpen = open || Boolean(openInitially)

  if (!parsed) return null

  const preview = resolveBlockPreview(block, parsed.bindings, language)
  const bindingSummary = Object.entries(parsed.bindings)
    .map(([k, v]) => `${k}=${v}`)
    .join(", ")
  const tip = [
    `@${parsed.key}${bindingSummary ? ` (${bindingSummary})` : ""}`,
    block?.examples.en ? `${languageName("en")}: ${resolveBlockPreview(block, parsed.bindings, "en")}` : null,
    block?.examples.de ? `${languageName("de")}: ${resolveBlockPreview(block, parsed.bindings, "de")}` : null,
  ]
    .filter(Boolean)
    .join("\n")

  const closePopover = () => {
    if (openInitially) onOpenConsumed?.()
    setOpen(false)
  }

  const handleOpenChange = (next: boolean) => {
    if (next) {
      setDraft({ ...parsed.bindings })
      setOpen(true)
    } else {
      closePopover()
    }
  }

  return (
    <Popover open={isOpen} onOpenChange={handleOpenChange}>
      <Hint tip={tip}>
        <PopoverTrigger asChild>
          <button
            type="button"
            disabled={disabled}
            data-chip-selected={selected || undefined}
            onMouseDown={(event) => {
              event.preventDefault()
              onSelect()
            }}
            onClick={(event) => {
              event.stopPropagation()
              setDraft({ ...parsed.bindings })
              setOpen(true)
            }}
            className={cn(
              "mx-px inline-flex max-w-full min-w-0 cursor-pointer items-center gap-1 overflow-hidden rounded-full border border-input bg-control px-1.5 align-baseline text-badge whitespace-nowrap text-foreground transition-colors hover:bg-control-hover",
              "focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none",
              selected && "border-primary bg-primary/25 ring-2 ring-primary/50",
            )}
            style={{ textShadow: "none" }}
          >
            <span aria-hidden className="shrink-0 text-primary-text">
              @
            </span>
            <span className="max-w-40 min-w-0 truncate font-sans">{preview || parsed.key}</span>
            {bindingSummary ? (
              <span className="max-w-24 min-w-0 truncate font-mono text-muted-foreground">{bindingSummary}</span>
            ) : null}
          </button>
        </PopoverTrigger>
      </Hint>
      <PopoverContent align="start" className="flex w-80 flex-col gap-3 p-3">
        <div className="flex items-start justify-between gap-2">
          <div className="flex min-w-0 flex-col gap-0.5">
            <span className="truncate text-body font-medium text-foreground">{block?.name ?? parsed.key}</span>
            <span className="truncate font-mono text-caption text-muted-foreground">{`@${parsed.key}`}</span>
          </div>
          {openBlock ? (
            <Hint tip={t("steward.texts.open-block")}>
              <Button
                type="button"
                variant="ghost"
                size="icon-xs"
                aria-label={t("steward.texts.open-block")}
                onClick={() => {
                  closePopover()
                  openBlock()
                }}
              >
                <ArrowSquareOutIcon aria-hidden />
              </Button>
            </Hint>
          ) : null}
        </div>
        {block ? (
          <BlockBindingFields block={block} bindings={draft} onChange={setDraft} args={args} />
        ) : (
          <div className="flex flex-col gap-1">
            {Object.entries(draft).map(([key, value]) => (
              <div key={key} className="flex items-center gap-2">
                <span className="font-mono text-caption text-muted-foreground">{key}</span>
                <Input
                  aria-label={key}
                  value={value}
                  spellCheck={false}
                  className="h-8 flex-1 font-mono text-caption max-md:text-base"
                  onChange={(event) => setDraft({ ...draft, [key]: event.target.value })}
                />
              </div>
            ))}
          </div>
        )}
        <div className="flex items-center gap-2">
          <Button
            type="button"
            className="flex-1"
            onClick={() => {
              onUpdate(formatBlockRef(parsed.key, draft))
              closePopover()
            }}
          >
            {t("steward.message-editor.apply")}
          </Button>
          <Button
            type="button"
            variant="outline"
            onClick={() => {
              closePopover()
              onRemove()
            }}
          >
            {t("steward.message-editor.remove")}
          </Button>
        </div>
      </PopoverContent>
    </Popover>
  )
}
