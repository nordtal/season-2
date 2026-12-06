import { type ReactNode, useEffect, useRef, useState } from "react"

import { Hint } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Button } from "@/components/ui/button"
import { PlusIcon, XIcon } from "@/components/ui/icons"
import { Input } from "@/components/ui/input"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

/** Edits a list of strings with wrapping chips and a named input. */
export function StringListInput({
  id,
  label,
  values,
  disabled,
  invalid,
  normalize = (text) => text.replace(/^ +| +$/g, ""),
  fold = (text) => text,
  check,
  warningOf,
  suggestions = [],
  caption,
  onChange,
  text,
  onText,
  onPending,
  "aria-describedby": describedBy,
}: {
  id: string
  label: string
  values: string[]
  disabled: boolean
  invalid: boolean
  normalize?: (text: string) => string
  /** The form two entries share when they count as the same entry, such as their lower case. */
  fold?: (text: string) => string
  /** Why an entry cannot be added, or null when it can. */
  check?: (entry: string) => string | null
  /** Why an entry already in the list needs a look, or null when it does not. */
  warningOf?: (entry: string) => string | null
  /** Entries to add with one press; the ones already in the list are left out. */
  suggestions?: readonly string[]
  /** A line under the field about where the suggestions and warnings come from. */
  caption?: ReactNode
  onChange: (values: string[]) => void
  /** The entry typed but not yet added, when the caller keeps it beyond this input's life. */
  text?: string
  onText?: (text: string) => void
  /** Reports text typed but not yet added, so the form can refuse to save past it. */
  onPending?: (problem: string | null) => void
  "aria-describedby"?: string
}) {
  const [ownText, setOwnText] = useState("")
  const draft = text ?? ownText
  const setDraft = onText ?? setOwnText
  const [duplicate, setDuplicate] = useState(-1)
  const [empty, setEmpty] = useState(false)
  const [refused, setRefused] = useState<string | null>(null)
  const input = useRef<HTMLInputElement>(null)
  const list = useRef<HTMLUListElement>(null)
  const entry = normalize(draft)
  const pending = entry !== "" || draft.trim() !== ""
  // A caller that clears the text, such as Discard, also clears the problem that text raised.
  if (!pending && (duplicate !== -1 || empty || refused !== null)) {
    setDuplicate(-1)
    setEmpty(false)
    setRefused(null)
  }
  const problem =
    duplicate !== -1
      ? t("steward.settings-kit.duplicate-entry")
      : empty
        ? t("steward.settings-kit.empty-entry")
        : refused
  const problemId = problem === null ? undefined : `${id}-problem`
  const captionId = caption === undefined ? undefined : `${id}-caption`
  const held = new Set(values.map((value) => fold(normalize(value))))
  const offered = suggestions.filter((suggestion) => !held.has(fold(normalize(suggestion))))
  useEffect(() => {
    onPending?.(pending ? t("steward.settings-kit.unfinished-entry") : null)
  }, [pending, onPending])
  useEffect(() => () => onPending?.(null), [onPending])
  // Removal keys every later chip anew, so focus moves to the next removal only once the list has rendered.
  const refocus = useRef<number | null>(null)
  useEffect(() => {
    const at = refocus.current
    if (at === null) return
    refocus.current = null
    const removals = list.current?.querySelectorAll<HTMLButtonElement>("li button") ?? []
    const next = removals[Math.min(at, removals.length - 1)]
    if (next) next.focus()
    else input.current?.focus()
  })
  const commit = () => {
    if (entry === "") {
      setEmpty(draft.trim() !== "")
      input.current?.focus()
      return
    }
    const index = values.findIndex((value) => fold(normalize(value)) === fold(entry))
    const refusal = index === -1 ? (check?.(entry) ?? null) : null
    if (index === -1 && refusal === null) {
      onChange([...values, entry])
      setDraft("")
    }
    setDuplicate(index)
    setRefused(refusal)
    input.current?.focus()
  }

  return (
    <div className="min-w-0">
      <div className="flex min-w-0 flex-wrap items-center gap-1.5 rounded-lg border border-input bg-control p-1.5">
        {values.length > 0 ? (
          <ul ref={list} role="list" aria-label={label} className="contents">
            {values.map((value, index) => {
              const warning = warningOf?.(value) ?? null
              return (
                <li
                  key={`${value}-${index}`}
                  className={cn(
                    "inline-flex max-w-full min-w-0 items-center gap-1 rounded-md border border-border py-0.5 pr-1 pl-2 text-sm",
                    warning !== null && "border-warning",
                    duplicate === index && "border-destructive",
                  )}
                >
                  {warning === null ? null : (
                    <Hint tip={warning}>
                      <span className="inline-flex shrink-0">
                        <TERM_ICON.warning role="img" aria-label={warning} className="size-3.5 text-warning" />
                      </span>
                    </Hint>
                  )}
                  <span className="min-w-0 wrap-anywhere">{value}</span>
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon-sm"
                    disabled={disabled}
                    aria-label={t("steward.form.remove-named", { name: value })}
                    onClick={() => {
                      refocus.current = index
                      onChange(values.filter((_, at) => at !== index))
                      setDuplicate(-1)
                    }}
                  >
                    <XIcon aria-hidden />
                  </Button>
                </li>
              )
            })}
          </ul>
        ) : null}
        <div className="flex min-w-field-sm flex-1 items-center gap-1.5">
          <Input
            ref={input}
            id={id}
            placeholder={t("steward.settings.add-entry")}
            value={draft}
            disabled={disabled}
            autoComplete="off"
            spellCheck={false}
            aria-invalid={invalid || problem !== null}
            aria-describedby={[describedBy, problemId, captionId].filter(Boolean).join(" ") || undefined}
            className="flex-1 border-transparent"
            onChange={(event) => {
              setDraft(event.target.value)
              setDuplicate(-1)
              setEmpty(false)
              setRefused(null)
            }}
            onKeyDown={(event) => {
              if (event.key === "Enter" && !event.nativeEvent.isComposing) {
                event.preventDefault()
                commit()
              }
            }}
          />
          <Button type="button" variant="ghost" size="sm" disabled={disabled || !pending} onClick={commit}>
            <PlusIcon aria-hidden />
            {t("steward.settings.add")}
          </Button>
        </div>
      </div>
      {problem === null ? null : (
        <p id={problemId} role="alert" className="mt-1 text-caption text-destructive">
          {problem}
        </p>
      )}
      {offered.length === 0 ? null : (
        <div className="mt-1.5 flex flex-wrap items-center gap-1.5">
          <span className="text-caption text-muted-foreground">{t("steward.settings-kit.suggestions")}</span>
          {offered.map((suggestion) => (
            <Button
              key={suggestion}
              type="button"
              variant="outline"
              size="xs"
              disabled={disabled}
              aria-label={t("steward.settings-kit.add-suggestion", { name: suggestion })}
              onClick={() => {
                onChange([...values, normalize(suggestion)])
                input.current?.focus()
              }}
            >
              <PlusIcon aria-hidden />
              {suggestion}
            </Button>
          ))}
        </div>
      )}
      {caption === undefined ? null : (
        <p id={captionId} className="mt-1 text-caption text-muted-foreground">
          {caption}
        </p>
      )}
    </div>
  )
}
