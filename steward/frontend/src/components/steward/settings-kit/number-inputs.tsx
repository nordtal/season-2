import { useEffect, useId, useRef, useState } from "react"

import { Input } from "@/components/ui/input"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

const WHOLE = /^[+-]?\d+$/
const NUMBER = /^[+-]?(\d+\.?\d*|\.\d+)$/
const EUROS = /^\d+([.,]\d{1,2})?$/

/** Formats integer cents as decimal euros with two fraction digits (e.g. `500` becomes `"5.00"`). */
function formatEurosInput(cents: number): string {
  return (cents / 100).toFixed(2)
}

/** Parses decimal euros (`.` or `,` separator, up to 2 decimals) into integer cents, or null when invalid. */
function parseEurosToCents(text: string): number | null {
  const trimmed = text.trim()
  if (!EUROS.test(trimmed)) return null
  const normalized = trimmed.replace(",", ".")
  const parsed = Number(normalized)
  if (!Number.isFinite(parsed)) return null
  return Math.round(parsed * 100)
}

/** The reason a typed text is no number of the field's type, or null when it is one. */
function numberProblem(text: string, whole: boolean): string | null {
  const fits = whole ? WHOLE.test(text.trim()) : NUMBER.test(text.trim())
  return fits ? null : t("steward.settings.not-of-type", { expected: whole ? "integer" : "decimal" })
}

/**
 * A number input that keeps what is typed and reports a number only while the text is one, so a half-typed value
 * never reaches the draft.
 */
export function NumberBox({
  id,
  value,
  whole,
  unit,
  disabled,
  className,
  draftText,
  onDraftText,
  onChange,
  onProblem,
  ...props
}: {
  id?: string
  value: number
  whole: boolean
  unit?: string
  disabled?: boolean
  className?: string
  /** Optional unfinished text held by an owning draft across remounts and selection switches. */
  draftText?: string
  /** Called with unfinished text and its problem when invalid, or `(null, null)` once valid. */
  onDraftText?: (text: string | null, problem: string | null) => void
  onChange: (value: number) => void
  onProblem?: (problem: string | null) => void
  "aria-label"?: string
  "aria-invalid"?: boolean
  "aria-describedby"?: string
}) {
  const persisted = onDraftText !== undefined
  const generatedUnitId = useId()
  const [text, setText] = useState(draftText ?? String(value))
  const [held, setHeld] = useState(value)
  const [forId, setForId] = useState(id)
  const [wasInvalid, setWasInvalid] = useState(false)
  const problemFor = useRef<{ id: string | undefined; clear: () => void } | null>(null)
  const invalid = props["aria-invalid"] === true
  const shown = persisted ? (draftText ?? String(value)) : text
  // Switching to another record, a value set from outside or a Discard replaces what was typed.
  if (!persisted) {
    if (forId !== id) {
      setForId(id)
      setHeld(value)
      setText(String(value))
      setWasInvalid(false)
    } else if (held !== value) {
      setHeld(value)
      if (numberProblem(text, whole) !== null || Number(text) !== value) setText(String(value))
    } else if (wasInvalid && !invalid && numberProblem(text, whole) !== null) {
      setWasInvalid(false)
      setText(String(value))
    }
    if (invalid && !wasInvalid) setWasInvalid(true)
    else if (!invalid && wasInvalid) setWasInvalid(false)
  }
  // A field that leaves the page or switches to another record clears the problem it reported for its prior id.
  useEffect(() => {
    if (persisted) return undefined
    if (problemFor.current !== null && problemFor.current.id !== id) {
      problemFor.current.clear()
      problemFor.current = null
    }
    return () => {
      const prior = problemFor.current
      if (prior !== null && prior.id === id) {
        prior.clear()
        problemFor.current = null
      }
    }
  }, [id, persisted])
  useEffect(() => {
    if (persisted) return
    if (numberProblem(text, whole) === null && problemFor.current !== null) {
      problemFor.current.clear()
      problemFor.current = null
    }
  }, [text, whole, persisted])
  const localProblem = numberProblem(shown, whole)
  const unitId = unit === undefined ? undefined : id ? `${id}-unit` : generatedUnitId
  const describedBy = [props["aria-describedby"], unitId].filter(Boolean).join(" ") || undefined
  const input = (
    <Input
      {...props}
      id={id}
      inputMode={whole ? "numeric" : "decimal"}
      autoComplete="off"
      value={shown}
      disabled={disabled}
      aria-invalid={invalid || localProblem !== null || undefined}
      aria-describedby={describedBy}
      className={cn("tnum", unit !== undefined && "pr-16", className)}
      onChange={(event) => {
        const next = event.target.value
        const problem = numberProblem(next, whole)
        if (persisted) {
          if (problem === null) {
            onDraftText(null, null)
            onChange(Number(next))
          } else {
            onDraftText(next, problem)
          }
          return
        }
        setText(next)
        onProblem?.(problem)
        problemFor.current = problem === null ? null : { id, clear: () => onProblem?.(null) }
        if (problem === null) {
          setHeld(Number(next))
          onChange(Number(next))
        }
      }}
    />
  )
  if (unit === undefined) return input
  return (
    <div className="relative w-full">
      {input}
      <span
        id={unitId}
        className="pointer-events-none absolute inset-y-0 right-2.5 flex items-center text-caption text-muted-foreground"
      >
        {unit}
      </span>
    </div>
  )
}

/**
 * A decimal Euro input that stores integer cents (e.g. `"5.00"` becomes `500`), keeping what is typed while editing
 * and reporting a problem when the text is not a valid euro amount.
 */
export function CurrencyInput({
  id,
  value,
  unit,
  disabled,
  className,
  onChange,
  onProblem,
  ...props
}: {
  id?: string
  value: number
  unit?: string
  disabled?: boolean
  className?: string
  onChange: (cents: number) => void
  onProblem?: (problem: string | null) => void
  "aria-label"?: string
  "aria-invalid"?: boolean
  "aria-describedby"?: string
}) {
  const [text, setText] = useState(formatEurosInput(value))
  const [held, setHeld] = useState(value)
  const [forId, setForId] = useState(id)
  const [wasInvalid, setWasInvalid] = useState(false)
  const problemFor = useRef<{ id: string | undefined; clear: () => void } | null>(null)
  const invalid = props["aria-invalid"] === true
  if (forId !== id) {
    setForId(id)
    setHeld(value)
    setText(formatEurosInput(value))
    setWasInvalid(false)
  } else if (held !== value) {
    setHeld(value)
    const parsed = parseEurosToCents(text)
    if (parsed === null || parsed !== value) setText(formatEurosInput(value))
  } else if (wasInvalid && !invalid && parseEurosToCents(text) === null) {
    setWasInvalid(false)
    setText(formatEurosInput(value))
  }
  if (invalid && !wasInvalid) setWasInvalid(true)
  else if (!invalid && wasInvalid) setWasInvalid(false)
  useEffect(() => {
    if (problemFor.current !== null && problemFor.current.id !== id) {
      problemFor.current.clear()
      problemFor.current = null
    }
    return () => {
      const prior = problemFor.current
      if (prior !== null && prior.id === id) {
        prior.clear()
        problemFor.current = null
      }
    }
  }, [id])
  useEffect(() => {
    if (parseEurosToCents(text) !== null && problemFor.current !== null) {
      problemFor.current.clear()
      problemFor.current = null
    }
  }, [text])
  const localInvalid = parseEurosToCents(text) === null
  const input = (
    <Input
      {...props}
      id={id}
      inputMode="decimal"
      autoComplete="off"
      value={text}
      disabled={disabled}
      aria-invalid={invalid || localInvalid || undefined}
      className={cn("tnum", unit !== undefined && "pr-8", className)}
      onChange={(event) => {
        const next = event.target.value
        setText(next)
        const cents = parseEurosToCents(next)
        const problem = cents === null ? t("steward.settings.invalid-euros") : null
        onProblem?.(problem)
        problemFor.current = problem === null ? null : { id, clear: () => onProblem?.(null) }
        if (cents !== null) {
          setHeld(cents)
          onChange(cents)
        }
      }}
    />
  )
  if (unit === undefined) return input
  return (
    <div className="relative w-full">
      {input}
      <span
        aria-hidden
        className="pointer-events-none absolute inset-y-0 right-2.5 flex items-center text-caption text-muted-foreground"
      >
        {unit}
      </span>
    </div>
  )
}
