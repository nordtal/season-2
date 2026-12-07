import { type KeyboardEvent, type ReactNode, useEffect, useId, useRef, useState } from "react"

import { Hint } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Button } from "@/components/ui/button"
import { PlusIcon, SpinnerIcon, XIcon } from "@/components/ui/icons"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

/** One selectable option of a chip combobox, with optional extra search text (such as a raw pack filename). */
export type ChipOption = { value: string; search?: string }

export type CatalogueState = "ready" | "loading" | "empty" | "unavailable"

type PopupItem = { kind: "option"; value: string } | { kind: "add"; value: string }

/**
 * Shared WAI-ARIA combobox and listbox for string lists edited as chips, supporting suggestions, icons, free entry,
 * inline validation, keyboard navigation, and catalogue loading/empty/unavailable states.
 */
export function ChipCombobox({
  id,
  label,
  values,
  disabled,
  invalid,
  mono = false,
  normalize = (text) => text.replace(/^ +| +$/g, ""),
  fold = (text) => text,
  check,
  warningOf,
  renderIcon,
  options = [],
  catalogueState = "ready",
  emptyMessage,
  unavailableMessage,
  onRetry,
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
  /** Renders chips and suggestion identifiers in monospace. */
  mono?: boolean
  normalize?: (text: string) => string
  /** The form two entries share when they count as the same entry, such as their lower case. */
  fold?: (text: string) => string
  /** Why an entry cannot be added, or null when it can. */
  check?: (entry: string) => string | null
  /** Why a chosen chip needs a look, or null when it does not. */
  warningOf?: (entry: string) => string | null
  /** Leading icon rendered inside each chip and suggestion option. */
  renderIcon?: (value: string) => ReactNode
  /** Known options offered in the listbox; already-chosen entries are excluded. */
  options?: readonly ChipOption[]
  catalogueState?: CatalogueState
  /** Shown in the listbox when the catalogue is authoritatively empty and nothing is typed. */
  emptyMessage?: string
  /** Shown with Retry when the catalogue request failed. */
  unavailableMessage?: string
  onRetry?: () => void
  /** A line under the field about the suggestions, stale export or warnings. */
  caption?: ReactNode
  onChange: (values: string[]) => void
  text?: string
  onText?: (text: string) => void
  onPending?: (problem: string | null) => void
  "aria-describedby"?: string
}) {
  const [ownText, setOwnText] = useState("")
  const draft = text ?? ownText
  const setDraft = onText ?? setOwnText
  const [open, setOpen] = useState(false)
  const [active, setActive] = useState(-1)
  const [duplicate, setDuplicate] = useState(-1)
  const [announcement, setAnnouncement] = useState("")
  const input = useRef<HTMLInputElement>(null)
  const wrapper = useRef<HTMLDivElement>(null)
  const listboxId = useId()

  const entry = normalize(draft)
  const pending = entry !== "" || draft.trim() !== ""
  if (!pending && duplicate !== -1) setDuplicate(-1)

  const held = new Set(values.map((value) => fold(normalize(value))))
  const entryDuplicate = entry !== "" && held.has(fold(entry))
  const liveProblem = entry !== "" && !entryDuplicate ? (check?.(entry) ?? null) : null
  const problem = duplicate !== -1 ? t("steward.settings-kit.duplicate-entry") : liveProblem
  const problemId = problem === null ? undefined : `${id}-problem`
  const captionId = caption === undefined ? undefined : `${id}-caption`

  const needle = draft.trim().toLowerCase()
  const filtered = options.filter((option) => {
    if (held.has(fold(normalize(option.value)))) return false
    if (needle === "") return true
    return (
      option.value.toLowerCase().includes(needle) ||
      (option.search !== undefined && option.search.toLowerCase().includes(needle))
    )
  })
  const exactMatch = entry !== "" && filtered.some((option) => fold(normalize(option.value)) === fold(entry))
  const canAddTyped = entry !== "" && !entryDuplicate && liveProblem === null && !exactMatch

  const items: PopupItem[] = [
    ...filtered.map((option): PopupItem => ({ kind: "option", value: option.value })),
    ...(canAddTyped ? [{ kind: "add" as const, value: entry }] : []),
  ]
  const clampedActive = active >= 0 && active < items.length ? active : -1
  const showPopup =
    open &&
    !disabled &&
    (items.length > 0 ||
      catalogueState === "loading" ||
      catalogueState === "unavailable" ||
      (catalogueState === "empty" && needle === "" && emptyMessage !== undefined))

  useEffect(() => {
    onPending?.(pending ? t("steward.settings-kit.unfinished-entry") : null)
  }, [pending, onPending])
  useEffect(() => () => onPending?.(null), [onPending])

  const commitValue = (raw: string) => {
    const cleaned = normalize(raw)
    if (cleaned === "") return
    const index = values.findIndex((value) => fold(normalize(value)) === fold(cleaned))
    if (index !== -1) {
      setDuplicate(index)
      input.current?.focus()
      return
    }
    if ((check?.(cleaned) ?? null) !== null) {
      input.current?.focus()
      return
    }
    onChange([...values, cleaned])
    setDraft("")
    setDuplicate(-1)
    setActive(-1)
    input.current?.focus()
  }

  const removeAt = (index: number) => {
    const removed = values[index]
    if (removed === undefined) return
    onChange(values.filter((_, at) => at !== index))
    setDuplicate(-1)
    setAnnouncement(t("steward.settings-kit.chip-removed", { name: removed }))
    input.current?.focus()
  }

  const onKeyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    if (event.nativeEvent.isComposing) return
    if (event.key === "ArrowDown") {
      event.preventDefault()
      if (!open) {
        setOpen(true)
        setActive(items.length > 0 ? 0 : -1)
      } else if (items.length > 0) {
        setActive((prev) => (prev + 1) % items.length)
      }
      return
    }
    if (event.key === "ArrowUp") {
      event.preventDefault()
      if (!open) {
        setOpen(true)
        setActive(items.length > 0 ? items.length - 1 : -1)
      } else if (items.length > 0) {
        setActive((prev) => (prev <= 0 ? items.length - 1 : prev - 1))
      }
      return
    }
    if (event.key === "Enter") {
      const chosen = clampedActive >= 0 ? items[clampedActive] : undefined
      if (chosen !== undefined) {
        event.preventDefault()
        commitValue(chosen.value)
        return
      }
      if (entry === "") return
      event.preventDefault()
      commitValue(draft)
      return
    }
    if (event.key === "Backspace" && draft === "" && values.length > 0 && !disabled) {
      event.preventDefault()
      removeAt(values.length - 1)
      return
    }
    if (event.key === "Escape") {
      if (showPopup) {
        event.preventDefault()
        setOpen(false)
        setActive(-1)
      } else {
        input.current?.blur()
      }
    }
  }

  return (
    <div
      ref={wrapper}
      className="relative min-w-0"
      onBlur={(event) => {
        if (!wrapper.current?.contains(event.relatedTarget)) {
          setOpen(false)
          setActive(-1)
        }
      }}
    >
      <div
        className={cn(
          "flex min-h-control min-w-0 flex-wrap items-center gap-1.5 rounded-md border border-input bg-control px-2 py-1.5 transition-colors focus-within:border-ring focus-within:ring-2 focus-within:ring-ring",
          (invalid || problem !== null) &&
            "border-destructive focus-within:border-destructive focus-within:ring-destructive/20 dark:focus-within:border-destructive/50 dark:focus-within:ring-destructive/40",
        )}
        onClick={() => input.current?.focus()}
      >
        {values.length > 0 ? (
          <ul role="list" aria-label={label} className="contents">
            {values.map((value, index) => {
              const warning = warningOf?.(value) ?? null
              const removeLabel = t("steward.form.remove-named", { name: value })
              return (
                <li
                  key={`${value}-${index}`}
                  className={cn(
                    "inline-flex max-w-full min-w-0 items-center gap-1.5 rounded-sm bg-muted px-2 py-0.5 text-caption text-foreground",
                    duplicate === index && "ring-1 ring-destructive",
                  )}
                >
                  {renderIcon?.(value)}
                  {warning === null ? null : (
                    <Hint tip={warning}>
                      <span className="inline-flex shrink-0">
                        <TERM_ICON.warning role="img" aria-label={warning} className="size-3 text-warning" />
                      </span>
                    </Hint>
                  )}
                  <span className={cn("min-w-0 wrap-anywhere", mono && "font-mono")}>{value}</span>
                  <Hint tip={removeLabel}>
                    <button
                      type="button"
                      disabled={disabled}
                      aria-label={removeLabel}
                      className="tap-target inline-flex size-4 shrink-0 items-center justify-center rounded-sm text-muted-foreground hover:bg-control-hover hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none disabled:pointer-events-none"
                      onClick={(event) => {
                        event.stopPropagation()
                        removeAt(index)
                      }}
                    >
                      <XIcon aria-hidden className="size-3" />
                    </button>
                  </Hint>
                </li>
              )
            })}
          </ul>
        ) : null}
        <input
          ref={input}
          id={id}
          type="text"
          role="combobox"
          aria-label={label}
          aria-autocomplete="list"
          aria-expanded={showPopup}
          aria-controls={listboxId}
          aria-activedescendant={showPopup && clampedActive >= 0 ? `${listboxId}-opt-${clampedActive}` : undefined}
          aria-invalid={invalid || problem !== null || undefined}
          aria-describedby={[describedBy, problemId, captionId].filter(Boolean).join(" ") || undefined}
          placeholder={t("steward.settings.add-entry")}
          value={draft}
          disabled={disabled}
          autoComplete="off"
          spellCheck={false}
          className="min-w-field-xs flex-1 bg-transparent text-body text-foreground placeholder:text-muted-foreground focus:outline-none max-md:text-base disabled:cursor-not-allowed disabled:opacity-50"
          onFocus={() => setOpen(true)}
          onChange={(event) => {
            setDraft(event.target.value)
            setDuplicate(-1)
            setOpen(true)
            setActive(-1)
          }}
          onKeyDown={onKeyDown}
        />
      </div>

      {showPopup ? (
        <div
          id={listboxId}
          role="listbox"
          aria-label={label}
          className="absolute z-30 mt-1 max-h-60 w-full overflow-y-auto rounded-md border border-border bg-popover p-1 text-popover-foreground shadow-md"
        >
          {catalogueState === "loading" ? (
            <div className="flex items-center gap-2 px-2 py-1.5 text-caption text-muted-foreground">
              <SpinnerIcon aria-hidden className="size-3 animate-spin" />
              <span>{t("steward.settings-kit.loading-options")}</span>
            </div>
          ) : null}
          {catalogueState === "unavailable" && unavailableMessage ? (
            <div className="flex items-center justify-between gap-2 px-2 py-1.5 text-caption text-muted-foreground">
              <span>{unavailableMessage}</span>
              {onRetry ? (
                <Button
                  type="button"
                  variant="outline"
                  size="xs"
                  onMouseDown={(event) => event.preventDefault()}
                  onClick={onRetry}
                >
                  {t("steward.worlds.retry")}
                </Button>
              ) : null}
            </div>
          ) : null}
          {catalogueState === "empty" && needle === "" && emptyMessage ? (
            <p className="px-2 py-1.5 text-caption text-muted-foreground">{emptyMessage}</p>
          ) : null}
          {items.map((item, index) => {
            const isActive = clampedActive === index
            return (
              <div
                key={`${item.kind}:${item.value}`}
                id={`${listboxId}-opt-${index}`}
                role="option"
                aria-selected={isActive}
                className={cn(
                  "flex min-h-row cursor-pointer items-center gap-2 rounded-sm px-2 py-1 text-body",
                  isActive ? "bg-control-hover text-foreground" : "hover:bg-control",
                )}
                onMouseDown={(event) => event.preventDefault()}
                onMouseEnter={() => setActive(index)}
                onClick={() => commitValue(item.value)}
              >
                {item.kind === "add" ? (
                  <>
                    <PlusIcon aria-hidden className="size-3 shrink-0 text-muted-foreground" />
                    <span>{t("steward.settings-kit.add-suggestion", { name: item.value })}</span>
                  </>
                ) : (
                  <>
                    {renderIcon?.(item.value)}
                    <span className={cn("min-w-0 truncate", mono && "font-mono")}>{item.value}</span>
                  </>
                )}
              </div>
            )
          })}
        </div>
      ) : null}

      <p role="status" aria-live="polite" className="sr-only">
        {announcement}
      </p>

      {problem === null ? null : (
        <p id={problemId} role="alert" className="mt-1 text-caption text-destructive-text">
          {problem}
        </p>
      )}
      {caption === undefined ? null : (
        <p id={captionId} className="mt-1 text-caption text-muted-foreground">
          {caption}
        </p>
      )}
    </div>
  )
}
