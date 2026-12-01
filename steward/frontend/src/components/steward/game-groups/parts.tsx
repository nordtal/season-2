import { Hint, Tip } from "@/components/steward/status"
import { PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useState, type ReactNode } from "react"

import type { ConfigEntry, ConfigReference } from "@/lib/api"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { ReferencePicker } from "@/components/steward/reference-picker"
import { type Term, TERM_ICON } from "@/components/steward/term-icons"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { InputGroup, InputGroupAddon, InputGroupInput } from "@/components/ui/input-group"
import { cn } from "@/lib/utils"
import { t } from "@/lib/texts"

const WHOLE = /^[+-]?\d+$/
const NUMBER = /^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/

function numberProblem(entry: ConfigEntry, value: string): string | null {
  const text = value.trim()
  if (entry.type === "INTEGER") {
    const fits = WHOLE.test(text) && BigInt(text) >= -(2n ** 63n) && BigInt(text) < 2n ** 63n
    return fits ? null : t("steward.settings.not-of-type", { expected: "integer" })
  }
  if (entry.type === "DECIMAL") {
    return NUMBER.test(text) ? null : t("steward.settings.not-of-type", { expected: "decimal" })
  }
  return null
}

export function Pill({ tip, className, children }: { tip?: string; className?: string; children: ReactNode }) {
  const pill = (
    <span
      className={cn(
        "inline-flex h-6 max-w-full min-w-0 shrink-0 items-center gap-1 rounded-full border border-border bg-control px-2 text-xs text-foreground/80 tabular-nums",
        className,
      )}
    >
      {children}
    </span>
  )
  return tip ? <Tip content={tip}>{pill}</Tip> : pill
}

/** What a number field lets be typed: a sign and digits, and one point where the field takes a decimal. */
const TYPING = { INTEGER: /^[+-]?\d*$/, DECIMAL: /^[+-]?\d*\.?\d*$/ } as const

/**
 * `entry` is the schema's entry for the value: a character its type cannot hold is not taken, and a value it cannot
 * take yet (empty, or a lone sign) is marked with the reason. `unsaved` marks a default the stored list lacks.
 */
export function NumberInput({
  id,
  label,
  value,
  entry,
  unsaved,
  term,
  disabled,
  readOnly,
  className,
  onChange,
}: {
  id?: string
  label: string
  value: string
  entry?: ConfigEntry
  unsaved?: boolean
  term?: Term
  disabled: boolean
  readOnly?: boolean
  className?: string
  onChange?: (value: string) => void
}) {
  const Mark = term === undefined ? undefined : TERM_ICON[term]
  const typing = entry?.type === "INTEGER" || entry?.type === "DECIMAL" ? TYPING[entry.type] : undefined
  const problem = entry === undefined || readOnly ? null : numberProblem(entry, value)
  return (
    <InputGroup className={cn("w-24 shrink-0", className)}>
      {Mark ? (
        <InputGroupAddon>
          <Mark aria-hidden />
        </InputGroupAddon>
      ) : null}
      <Hint tip={problem ?? (unsaved ? t("steward.settings.not-saved") : undefined)}>
        <InputGroupInput
          id={id}
          aria-label={label}
          inputMode={entry?.type === "DECIMAL" ? "decimal" : "numeric"}
          value={value}
          disabled={disabled}
          readOnly={readOnly}
          aria-invalid={problem !== null}
          aria-description={problem ?? (unsaved ? t("steward.settings.not-saved") : undefined)}
          className={cn("text-right font-mono tabular-nums", unsaved && "text-muted-foreground italic")}
          onChange={(event) => {
            if (typing === undefined || typing.test(event.target.value)) onChange?.(event.target.value)
          }}
        />
      </Hint>
    </InputGroup>
  )
}

export function RemoveButton({ name, disabled, onRemove }: { name: string; disabled: boolean; onRemove: () => void }) {
  return (
    <AskThenAct
      trigger={
        <Button
          type="button"
          variant="ghost"
          size="icon-sm"
          aria-label={t("steward.settings.remove", { what: name })}
          disabled={disabled}
        >
          <TrashIcon aria-hidden />
        </Button>
      }
      title={t("steward.game.remove-ask", { name })}
      cancel={t("steward.game.keep")}
      action={t("steward.game.remove-it")}
      destructive
      act={onRemove}
    />
  )
}

/**
 * Picks one game value. `face` is what the button shows; without a catalogue the value is typed.
 * `action` sits beside the picker's search.
 */
export function GamePicker({
  id,
  label,
  reference,
  value,
  disabled,
  face,
  className,
  action,
  onPick,
}: {
  id: string
  label: string
  reference: ConfigReference
  value: string
  disabled: boolean
  face: ReactNode
  className?: string
  action?: ReactNode
  onPick: (value: string) => void
}) {
  return (
    <ReferencePicker
      id={id}
      label={label}
      reference={reference}
      values={value === "" ? [] : [value]}
      multi={false}
      disabled={disabled}
      face={face}
      className={className}
      action={action}
      typed={
        <Input
          id={id}
          aria-label={label}
          value={value}
          disabled={disabled}
          className="font-mono"
          onChange={(event) => onPick(event.target.value)}
        />
      }
      onChange={(values) => {
        if (values[0] !== undefined) onPick(values[0])
      }}
    />
  )
}

/** The button that adds one picked value as a new entry. Without a catalogue, it commits on Enter or Add. */
export function AddPicker({
  id,
  label,
  reference,
  disabled,
  action,
  onPick,
}: {
  id: string
  label: string
  reference: ConfigReference
  disabled: boolean
  action?: ReactNode
  onPick: (value: string) => void
}) {
  const [draft, setDraft] = useState("")
  const excluded = new Set(reference.except ?? [])
  const trimmed = draft.trim()
  const blocked = trimmed === "" || excluded.has(trimmed)
  const commit = () => {
    if (blocked) return
    onPick(trimmed)
    setDraft("")
  }
  return (
    <ReferencePicker
      id={id}
      label={label}
      reference={reference}
      values={[]}
      multi={false}
      disabled={disabled}
      compact
      className="h-8 min-h-8 w-auto shrink-0"
      action={action}
      face={
        <>
          <PlusIcon aria-hidden />
          {label}
        </>
      }
      typed={
        <div className="flex min-w-0 items-center gap-1.5">
          <Input
            id={id}
            aria-label={label}
            placeholder={label}
            value={draft}
            disabled={disabled}
            className="h-8 w-40 min-w-0 text-sm"
            onChange={(event) => setDraft(event.target.value)}
            onKeyDown={(event) => {
              if (event.key === "Enter") {
                event.preventDefault()
                commit()
              }
            }}
          />
          <Button
            type="button"
            variant="outline"
            size="sm"
            className="h-8 shrink-0"
            disabled={disabled || blocked}
            onClick={commit}
          >
            <PlusIcon aria-hidden />
            {t("steward.settings.add")}
          </Button>
        </div>
      }
      onChange={(values) => {
        if (values[0] !== undefined && !excluded.has(values[0])) onPick(values[0])
      }}
    />
  )
}

export function Heading({ children, actions }: { children: ReactNode; actions?: ReactNode }) {
  return (
    <div className="flex min-h-8 flex-wrap items-center gap-2">
      <h3 className="mr-auto text-sm font-medium">{children}</h3>
      {actions}
    </div>
  )
}
