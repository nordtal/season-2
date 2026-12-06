import { use, useCallback, useEffect, useId, useRef, useState, type ReactNode } from "react"

import { ColourControl } from "@/components/steward/colour-control"
import { Field, type FieldWidth } from "@/components/steward/field"
import { ReferencePicker } from "@/components/steward/reference-picker"
import { ChipCombobox } from "@/components/steward/settings-kit/chip-combobox"
import { StringListInput } from "@/components/steward/settings-kit/string-list-input"
import { RestartHoistedContext } from "@/components/steward/settings-kit/restart-context"
import { SettingActions, settingStatus } from "@/components/steward/settings-kit/setting-cell"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { Switch } from "@/components/ui/switch"
import {
  entryFile,
  fieldId,
  isJson,
  sameJson,
  type GroupId,
  type PathsOf,
  type SettingNode,
} from "@/lib/setting-groups"
import { setDraftValue, useDraft } from "@/lib/drafts"
import type { Json } from "@/lib/setting-rules"
import type { SettingGroupState } from "@/lib/use-setting-group"
import { choice, t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import { recognizedWeekdays } from "@/lib/weekdays"

const WHOLE = /^[+-]?\d+$/
const NUMBER = /^[+-]?(\d+\.?\d*|\.\d+)$/
const EUROS = /^\d+([.,]\d{1,2})?$/
const HH_MM = /^([01]\d|2[0-3]):[0-5]\d$/
const HEX_COLOUR = /^#[0-9a-f]{6}$/i

/** Returns an error message when `value` is neither blank nor strict 24-hour `HH:mm`. */
export function timeOfDayProblem(value: string): string | null {
  const trimmed = value.trim()
  if (trimmed === "" || HH_MM.test(trimmed)) return null
  return t("steward.settings.invalid-time")
}

/** Returns an error message when `value` is not a six-digit `#rrggbb` hex colour. */
export function hexColourProblem(value: string): string | null {
  return HEX_COLOUR.test(value) ? null : t("steward.settings.invalid-colour")
}

/** Formats integer cents as decimal euros with two fraction digits (e.g. `500` -> `"5.00"`). */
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
  onChange: (value: number) => void
  onProblem?: (problem: string | null) => void
  "aria-label"?: string
  "aria-invalid"?: boolean
  "aria-describedby"?: string
}) {
  const generatedUnitId = useId()
  const [text, setText] = useState(String(value))
  const [held, setHeld] = useState(value)
  const [forId, setForId] = useState(id)
  const [wasInvalid, setWasInvalid] = useState(false)
  const problemFor = useRef<{ id: string | undefined; clear: () => void } | null>(null)
  const invalid = props["aria-invalid"] === true
  // Switching to another record, a value set from outside or a Discard replaces what was typed.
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
  // A field that leaves the page or switches to another record clears the problem it reported for its prior id.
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
    if (numberProblem(text, whole) === null && problemFor.current !== null) {
      problemFor.current.clear()
      problemFor.current = null
    }
  }, [text, whole])
  const localProblem = numberProblem(text, whole)
  const unitId = unit === undefined ? undefined : id ? `${id}-unit` : generatedUnitId
  const describedBy = [props["aria-describedby"], unitId].filter(Boolean).join(" ") || undefined
  const input = (
    <Input
      {...props}
      id={id}
      inputMode={whole ? "numeric" : "decimal"}
      autoComplete="off"
      value={text}
      disabled={disabled}
      aria-invalid={invalid || localProblem !== null || undefined}
      aria-describedby={describedBy}
      className={cn("tnum", unit !== undefined && "pr-16", className)}
      onChange={(event) => {
        const next = event.target.value
        setText(next)
        const problem = numberProblem(next, whole)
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
 * A decimal Euro input that stores integer cents (e.g. `"5.00"` -> `500`), keeping what is typed while editing and
 * reporting a problem when the text is not a valid euro amount.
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

function numberOf(value: Json | undefined): number {
  return typeof value === "number" ? value : 0
}

function textOf(value: Json | undefined): string {
  return typeof value === "string" ? value : ""
}

/** A field of a record of a list, such as `boards.2.world`. `every-setting-has-a-control.test.ts` holds these names. */
export type RecordPath = `${string}.${number}.${string}`

type Bound<G extends GroupId, V> = {
  group: SettingGroupState<G>
  path: PathsOf<G, V> | RecordPath
  width?: FieldWidth
  className?: string
}

/** Returns the label, editability and error of a bound field. */
function useField<G extends GroupId>(group: SettingGroupState<G>, path: string) {
  const node = group.node(path)
  const locked = group.environmentOverridden(path)
  return {
    node,
    id: fieldId(group.id, path),
    locked,
    disabled: !group.writable || locked,
    error: group.errorAt(path),
  }
}

function formatSavedValue(value: Json | undefined): string {
  if (value === undefined || value === null) return ""
  if (typeof value === "string") return value === "" ? '""' : value
  if (typeof value === "number" || typeof value === "boolean") return String(value)
  return JSON.stringify(value)
}

function Shell<G extends GroupId>({
  group,
  path,
  node,
  label,
  id,
  locked,
  error,
  unit,
  width,
  className,
  children,
}: {
  group: SettingGroupState<G>
  path: string
  node: SettingNode
  label?: string
  id: string
  locked: boolean
  error: string | undefined
  unit?: string
  width: FieldWidth
  className?: string
  children: ReactNode
}) {
  const restartHoisted = use(RestartHoistedContext)
  const shownLabel = label ?? node.label
  const envInfo = locked ? group.envOverride(path) : undefined
  const variable = envInfo?.variable?.trim() || ""
  const saved = locked ? group.savedValue(path) : undefined
  const savedText = formatSavedValue(saved)
  const showSaved =
    locked &&
    savedText !== "" &&
    (envInfo?.value === undefined ||
      envInfo.value === null ||
      !isJson(envInfo.value) ||
      !sameJson(saved, envInfo.value))
  const note = locked
    ? variable
      ? showSaved
        ? t("steward.settings.env-override-saved", { variable, saved: savedText })
        : t("steward.settings.env-override-var", { variable })
      : t("steward.settings.env-override")
    : group.group.live || restartHoisted
      ? undefined
      : t("steward.settings.applies-after-restart")
  const hint = locked
    ? variable
      ? showSaved
        ? t("steward.settings.env-override-saved-tip", { variable, saved: savedText })
        : t("steward.settings.env-override-var-tip", { variable })
      : t("steward.settings.env-override-tip")
    : undefined
  return (
    <Field
      id={id}
      label={shownLabel}
      hint={hint}
      help={node.help || undefined}
      explanation={node.explanation || undefined}
      note={note}
      unit={unit}
      width={width}
      changed={group.fieldState(path).changed}
      changeLabel={t("steward.settings-kit.unsaved-change")}
      status={settingStatus(group, path)}
      error={error}
      action={<SettingActions group={group} path={path} label={shownLabel} />}
      className={className}
    >
      {children}
    </Field>
  )
}

/** A number of a group, as wide as its value, with its unit inside the field. */
export function NumberSetting<G extends GroupId>({
  group,
  path,
  label,
  unit,
  width = "sm",
  className,
}: Bound<G, number> & { label?: string; unit?: string }) {
  const field = useField(group, path)
  return (
    <Shell group={group} path={path} {...field} label={label} unit={unit} width={width} className={className}>
      <NumberBox
        value={numberOf(group.read(path))}
        whole={field.node.type === "INTEGER"}
        disabled={field.disabled}
        onChange={(value) => group.write(path, value)}
        onProblem={(problem) => group.unread(path, problem)}
      />
    </Shell>
  )
}

/** A Euro amount setting that edits decimal Euros while storing integer cents. */
export function CurrencySetting<G extends GroupId>({
  group,
  path,
  label,
  width = "sm",
  className,
}: Bound<G, number> & { label?: string }) {
  const field = useField(group, path)
  return (
    <Shell
      group={group}
      path={path}
      {...field}
      label={label}
      unit={t("steward.settings-kit.unit-euros")}
      width={width}
      className={className}
    >
      <CurrencyInput
        value={numberOf(group.read(path))}
        disabled={field.disabled}
        onChange={(cents) => group.write(path, cents)}
        onProblem={(problem) => group.unread(path, problem)}
      />
    </Shell>
  )
}

export function TextSetting<G extends GroupId>({
  group,
  path,
  label,
  width = "md",
  mono = false,
  disabled = false,
  placeholder,
  validate,
  className,
}: Bound<G, string> & {
  label?: string
  mono?: boolean
  disabled?: boolean
  placeholder?: string
  validate?: (value: string) => string | null
}) {
  const field = useField(group, path)
  const effectiveDisabled = field.disabled || disabled
  const value = textOf(group.read(path))
  const { unread } = group
  useEffect(() => {
    if (!validate) return undefined
    unread(path, validate(value))
    return () => unread(path, null)
  }, [unread, path, validate, value])
  return (
    <Shell group={group} path={path} {...field} label={label} width={width} className={className}>
      <Input
        value={value}
        disabled={effectiveDisabled}
        autoComplete="off"
        spellCheck={mono ? false : undefined}
        placeholder={placeholder}
        className={mono ? "font-mono" : undefined}
        onChange={(event) => group.write(path, event.target.value)}
      />
    </Shell>
  )
}

export function SwitchSetting<G extends GroupId>({ group, path, className }: Bound<G, boolean>) {
  const field = useField(group, path)
  return (
    <Shell group={group} path={path} {...field} width="full" className={className}>
      <Switch
        checked={group.read(path) === true}
        disabled={field.disabled}
        onCheckedChange={(checked) => group.write(path, checked)}
      />
    </Shell>
  )
}

/** A closed choice field backed by the spec's `@AllowedValues` and optional bundle labels, or by the options a topic offers. */
export function SelectSetting<G extends GroupId>({
  group,
  path,
  width = "md",
  className,
  options,
  placeholder,
  onWrite,
}: Bound<G, string> & {
  /** The values to offer instead of the schema's choices, such as the languages the network serves. */
  options?: readonly { value: string; label: ReactNode }[]
  placeholder?: string
  onWrite?: (value: string) => void
}) {
  const field = useField(group, path)
  const labels = group.choiceLabels(path)?.names
  const offered =
    options ?? (field.node.choices?.values ?? []).map((value) => ({ value, label: labels?.[value] ?? choice(value) }))
  const held = textOf(group.read(path))
  const current = offered.some((option) => option.value === held) ? held : ""
  return (
    <Shell group={group} path={path} {...field} width={width} className={className}>
      <Select
        value={current}
        disabled={field.disabled || offered.length === 0}
        onValueChange={(next) => (onWrite ? onWrite(next) : group.write(path, next))}
      >
        <SelectTrigger id={field.id} aria-invalid={field.error !== undefined} className="w-full">
          <SelectValue placeholder={placeholder} />
        </SelectTrigger>
        <SelectContent>
          {offered.map((option) => (
            <SelectItem key={option.value} value={option.value}>
              {option.label}
            </SelectItem>
          ))}
        </SelectContent>
      </Select>
    </Shell>
  )
}

/** A `#rrggbb` colour setting with swatch picker and Minecraft chat preview. */
export function ColourSetting<G extends GroupId>({
  group,
  path,
  label,
  width = "md",
  className,
}: Bound<G, string> & { label?: string }) {
  const field = useField(group, path)
  const value = textOf(group.read(path))
  const { unread } = group
  useEffect(() => {
    unread(path, hexColourProblem(value))
    return () => unread(path, null)
  }, [unread, path, value])
  return (
    <Shell group={group} path={path} {...field} label={label} width={width} className={className}>
      <ColourControl
        id={field.id}
        value={value}
        disabled={field.disabled}
        onChange={(next) => group.write(path, next)}
      />
    </Shell>
  )
}

function isTextRecord(value: unknown): value is Record<string, string> {
  return typeof value === "object" && value !== null && Object.values(value).every((item) => typeof item === "string")
}

/** A list of plain strings edited as chips with an inline add input. */
export function StringListSetting<G extends GroupId>({
  group,
  path,
  width = "full",
  className,
  normalize,
  ...extras
}: Bound<G, string[]> &
  Pick<
    Parameters<typeof StringListInput>[0],
    "normalize" | "fold" | "check" | "warningOf" | "suggestions" | "caption"
  >) {
  const field = useField(group, path)
  const held = group.read(path)
  const values = Array.isArray(held) ? held.filter((item): item is string => typeof item === "string") : []
  const { unread } = group
  const pendingOf = useCallback((problem: string | null) => unread(path, problem), [unread, path])
  const entries = entryFile(group.id)
  const typed = useDraft(entries, isTextRecord)[path] ?? ""
  return (
    <Shell group={group} path={path} {...field} width={width} className={className}>
      <StringListInput
        id={field.id}
        label={field.node.label}
        normalize={normalize}
        {...extras}
        text={typed}
        onText={(next) => setDraftValue(entries, path, next.length === 0 ? undefined : next)}
        onPending={pendingOf}
        values={values}
        disabled={field.disabled}
        invalid={field.error !== undefined}
        onChange={(next) => group.write(path, next)}
      />
    </Shell>
  )
}

/** A list of strings edited through the shared WAI-ARIA ChipCombobox. */
export function ChipComboboxSetting<G extends GroupId>({
  group,
  path,
  width = "full",
  className,
  ...extras
}: Bound<G, string[]> &
  Pick<
    Parameters<typeof ChipCombobox>[0],
    | "mono"
    | "normalize"
    | "fold"
    | "check"
    | "warningOf"
    | "renderIcon"
    | "options"
    | "catalogueState"
    | "emptyMessage"
    | "unavailableMessage"
    | "onRetry"
    | "caption"
  >) {
  const field = useField(group, path)
  const held = group.read(path)
  const values = Array.isArray(held) ? held.filter((item): item is string => typeof item === "string") : []
  const { unread } = group
  const pendingOf = useCallback((problem: string | null) => unread(path, problem), [unread, path])
  const entries = entryFile(group.id)
  const typed = useDraft(entries, isTextRecord)[path] ?? ""
  return (
    <Shell group={group} path={path} {...field} width={width} className={className}>
      <ChipCombobox
        id={field.id}
        label={field.node.label}
        {...extras}
        text={typed}
        onText={(next) => setDraftValue(entries, path, next.length === 0 ? undefined : next)}
        onPending={pendingOf}
        values={values}
        disabled={field.disabled}
        invalid={field.error !== undefined}
        onChange={(next) => group.write(path, next)}
      />
    </Shell>
  )
}

const WEEKDAYS = [
  { label: () => t("steward.form.weekday", { day: "monday" }), value: "MONDAY" },
  { label: () => t("steward.form.weekday", { day: "tuesday" }), value: "TUESDAY" },
  { label: () => t("steward.form.weekday", { day: "wednesday" }), value: "WEDNESDAY" },
  { label: () => t("steward.form.weekday", { day: "thursday" }), value: "THURSDAY" },
  { label: () => t("steward.form.weekday", { day: "friday" }), value: "FRIDAY" },
  { label: () => t("steward.form.weekday", { day: "saturday" }), value: "SATURDAY" },
  { label: () => t("steward.form.weekday", { day: "sunday" }), value: "SUNDAY" },
] as const

/** Weekday toggle row for nightly backup and update schedules. */
export function DaysSetting<G extends GroupId>({
  group,
  path,
  inactive = false,
  className,
}: Bound<G, string[]> & {
  /** Softens selected days when the companion time is empty and the schedule is off. */ inactive?: boolean
}) {
  const field = useField(group, path)
  const held = group.read(path)
  const raw = Array.isArray(held) ? held.filter((item): item is string => typeof item === "string") : []
  const chosen = recognizedWeekdays(raw)
  return (
    <Shell group={group} path={path} {...field} width="lg" className={className}>
      <div
        id={field.id}
        role="group"
        tabIndex={-1}
        aria-label={field.node.label}
        className="grid max-w-md grid-cols-7 gap-1.5"
      >
        {WEEKDAYS.map((day) => {
          const on = chosen.includes(day.value)
          return (
            <Button
              key={day.value}
              type="button"
              size="sm"
              className="px-0"
              variant={on ? (inactive ? "secondary" : "default") : "outline"}
              aria-pressed={on}
              disabled={field.disabled}
              onClick={() =>
                group.write(
                  path,
                  on
                    ? chosen.filter((item) => item !== day.value)
                    : WEEKDAYS.filter(
                        (candidate) => candidate.value === day.value || chosen.includes(candidate.value),
                      ).map((candidate) => candidate.value),
                )
              }
            >
              {day.label()}
            </Button>
          )
        })}
      </div>
    </Shell>
  )
}

/** One or several things of the game or of Discord that the spec refers to, picked by name. */
export function ReferenceSetting<G extends GroupId>({
  group,
  path,
  sibling,
  action,
  onWrite,
  width = "lg",
  className,
}: Bound<G, string | string[]> & {
  sibling?: string
  action?: ReactNode
  onWrite?: (value: string | string[]) => void
}) {
  const field = useField(group, path)
  const held = group.read(path)
  const multi = Array.isArray(held)
  const values = multi ? held.filter((item) => typeof item === "string") : textOf(held) === "" ? [] : [textOf(held)]
  const reference = field.node.refers
  const commit = (next: string | string[]) => {
    if (onWrite) onWrite(next)
    else group.write(path, next)
  }
  const typed = multi ? (
    <StringListInput
      id={field.id}
      label={field.node.label}
      values={values}
      disabled={field.disabled}
      invalid={field.error !== undefined}
      onChange={(picked) => commit(picked)}
    />
  ) : (
    <Input
      id={field.id}
      value={textOf(held)}
      disabled={field.disabled}
      autoComplete="off"
      spellCheck={false}
      aria-invalid={field.error !== undefined}
      onChange={(event) => commit(event.target.value)}
    />
  )
  if (reference === undefined) {
    return (
      <Shell group={group} path={path} {...field} width={multi ? "full" : width} className={className}>
        {typed}
      </Shell>
    )
  }
  const resolvedSibling = (() => {
    if (sibling !== undefined) return sibling
    if (!reference.dependsOn) return undefined
    const dot = path.lastIndexOf(".")
    const siblingPath = dot >= 0 ? `${path.slice(0, dot)}.${reference.dependsOn}` : reference.dependsOn
    return textOf(group.read(siblingPath))
  })()
  return (
    <Shell group={group} path={path} {...field} width={multi ? "full" : width} className={className}>
      <ReferencePicker
        id={field.id}
        label={field.node.label}
        reference={reference}
        values={values}
        multi={multi}
        sibling={resolvedSibling}
        action={action}
        disabled={field.disabled}
        typed={typed}
        onChange={(picked) => commit(multi ? picked : (picked[0] ?? ""))}
      />
    </Shell>
  )
}
