import { ArrowCounterClockwiseIcon, PlusIcon, XIcon } from "@/components/ui/icons"
import { useEffect, useRef, useState, type ReactNode } from "react"

import { ColourControl } from "@/components/steward/colour-control"
import { Field, type FieldWidth } from "@/components/steward/field"
import { ReferencePicker } from "@/components/steward/reference-picker"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { Switch } from "@/components/ui/switch"
import { fieldId, type GroupId, type PathsOf, type SettingNode } from "@/lib/setting-groups"
import type { Json } from "@/lib/setting-rules"
import type { SettingGroupState } from "@/lib/use-setting-group"
import { choice, t } from "@/lib/texts"
import { cn } from "@/lib/utils"

const WHOLE = /^[+-]?\d+$/
const NUMBER = /^[+-]?(\d+\.?\d*|\.\d+)$/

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
  disabled,
  className,
  onChange,
  onProblem,
  ...props
}: {
  id?: string
  value: number
  whole: boolean
  disabled?: boolean
  className?: string
  onChange: (value: number) => void
  onProblem?: (problem: string | null) => void
  "aria-label"?: string
  "aria-invalid"?: boolean
  "aria-describedby"?: string
}) {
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
  return (
    <Input
      {...props}
      id={id}
      inputMode={whole ? "numeric" : "decimal"}
      autoComplete="off"
      value={text}
      disabled={disabled}
      className={cn("tnum", className)}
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

/** What every bound field shows around its control: label, explanation, default marker with reset, env lock, and error. */
function useField<G extends GroupId>(group: SettingGroupState<G>, path: string) {
  const node = group.node(path)
  const locked = group.environmentOverridden(path)
  return {
    node,
    id: fieldId(group.id, path),
    changed: group.differs(path),
    locked,
    disabled: !group.writable || locked,
    error: group.errorAt(path),
  }
}

function Shell<G extends GroupId>({
  group,
  path,
  node,
  id,
  changed,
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
  id: string
  changed: boolean
  locked: boolean
  error: string | undefined
  unit?: string
  width: FieldWidth
  className?: string
  children: ReactNode
}) {
  const note = locked
    ? t("steward.settings.env-override")
    : group.group.live
      ? undefined
      : t("steward.settings.applies-after-restart")
  return (
    <Field
      id={id}
      label={node.label}
      hint={locked ? t("steward.settings.env-override-tip") : undefined}
      explanation={node.explanation || undefined}
      note={note}
      unit={unit}
      width={width}
      changed={changed}
      error={error}
      action={
        changed && group.writable && !locked ? (
          <ResetButton label={node.label} onReset={() => group.reset(path)} />
        ) : null
      }
      className={className}
    >
      {children}
    </Field>
  )
}

function ResetButton({ label, onReset }: { label: string; onReset: () => void }) {
  const name = t("steward.settings-kit.reset", { setting: label })
  return (
    <Hint tip={name}>
      <Button type="button" variant="ghost" size="icon" className="shrink-0" aria-label={name} onClick={onReset}>
        <ArrowCounterClockwiseIcon aria-hidden />
      </Button>
    </Hint>
  )
}

/** A number of a group, as wide as its value, with its unit inside the field. */
export function NumberSetting<G extends GroupId>({
  group,
  path,
  unit,
  width = "sm",
  className,
}: Bound<G, number> & { unit?: string }) {
  const field = useField(group, path)
  return (
    <Shell group={group} path={path} {...field} unit={unit} width={width} className={className}>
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

export function TextSetting<G extends GroupId>({
  group,
  path,
  width = "md",
  mono = false,
  disabled = false,
  placeholder,
  className,
}: Bound<G, string> & { mono?: boolean; disabled?: boolean; placeholder?: string }) {
  const field = useField(group, path)
  const effectiveDisabled = field.disabled || disabled
  return (
    <Shell group={group} path={path} {...field} width={width} className={className}>
      <Input
        value={textOf(group.read(path))}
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
export function ColourSetting<G extends GroupId>({ group, path, width = "md", className }: Bound<G, string>) {
  const field = useField(group, path)
  return (
    <Shell group={group} path={path} {...field} width={width} className={className}>
      <ColourControl
        id={field.id}
        value={textOf(group.read(path))}
        disabled={field.disabled}
        onChange={(next) => group.write(path, next)}
      />
    </Shell>
  )
}

/** A list of plain strings edited as chips with an inline add input. */
export function StringListSetting<G extends GroupId>({ group, path, width = "full", className }: Bound<G, string[]>) {
  const field = useField(group, path)
  const held = group.read(path)
  const values = Array.isArray(held) ? held.filter((item): item is string => typeof item === "string") : []
  return (
    <Shell group={group} path={path} {...field} width={width} className={className}>
      <TypedReferenceList
        id={field.id}
        label={field.node.label}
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
export function DaysSetting<G extends GroupId>({ group, path, className }: Bound<G, string[]>) {
  const field = useField(group, path)
  const held = group.read(path)
  const raw = Array.isArray(held) ? held.filter((item): item is string => typeof item === "string") : []
  const stems = new Set(raw.map((item) => item.trim().slice(0, 3).toUpperCase()))
  const chosen = WEEKDAYS.filter((day) => stems.has(day.value.slice(0, 3))).map((day) => day.value)
  return (
    <Shell group={group} path={path} {...field} width="full" className={className}>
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
              variant={on ? "default" : "outline"}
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
  if (reference === undefined) throw new Error(`${group.id} ${path} refers to nothing`)
  const resolvedSibling = (() => {
    if (sibling !== undefined) return sibling
    if (!reference.dependsOn) return undefined
    const dot = path.lastIndexOf(".")
    const siblingPath = dot >= 0 ? `${path.slice(0, dot)}.${reference.dependsOn}` : reference.dependsOn
    return textOf(group.read(siblingPath))
  })()
  const commit = (next: string | string[]) => {
    if (onWrite) onWrite(next)
    else group.write(path, next)
  }
  const typed = multi ? (
    <TypedReferenceList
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

/** Editable fallback chips and inline add input for multi-value reference fields when game data is unavailable. */
function TypedReferenceList({
  id,
  label,
  values,
  disabled,
  invalid,
  onChange,
}: {
  id: string
  label: string
  values: string[]
  disabled: boolean
  invalid: boolean
  onChange: (values: string[]) => void
}) {
  const [draft, setDraft] = useState("")
  const trimmed = draft.trim()
  const blocked = trimmed === "" || values.includes(trimmed)
  const commit = () => {
    if (blocked) return
    onChange([...values, trimmed])
    setDraft("")
  }
  return (
    <div className="flex flex-wrap items-center gap-1.5">
      {values.map((value, index) => (
        <span
          key={`${value}-${index}`}
          className="inline-flex max-w-full min-w-0 items-center gap-1 rounded-md border border-border bg-control py-0.5 pr-1 pl-2 text-xs"
        >
          <span className="truncate">{value}</span>
          <button
            type="button"
            disabled={disabled}
            aria-label={t("steward.form.remove-named", { name: value })}
            className="rounded-sm p-0.5 text-muted-foreground hover:bg-control-hover hover:text-foreground disabled:pointer-events-none"
            onClick={() => onChange(values.filter((_, at) => at !== index))}
          >
            <XIcon aria-hidden className="size-3.5" />
          </button>
        </span>
      ))}
      <div className="flex min-w-0 items-center gap-1.5">
        <Input
          id={id}
          placeholder={label}
          value={draft}
          disabled={disabled}
          autoComplete="off"
          spellCheck={false}
          aria-invalid={invalid}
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
    </div>
  )
}
