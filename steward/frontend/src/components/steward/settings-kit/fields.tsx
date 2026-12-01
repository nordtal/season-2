import { ArrowCounterClockwiseIcon, PlusIcon, XIcon } from "@/components/ui/icons"
import { useEffect, useRef, useState, type ReactNode } from "react"

import { Field, type FieldWidth } from "@/components/steward/field"
import { ReferencePicker } from "@/components/steward/reference-picker"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Switch } from "@/components/ui/switch"
import { fieldId, type GroupId, type PathsOf, type SettingNode } from "@/lib/setting-groups"
import type { Json } from "@/lib/setting-rules"
import type { SettingGroupState } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"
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

/** What every bound field shows around its control: label, explanation, default marker with reset, and error. */
function useField<G extends GroupId>(group: SettingGroupState<G>, path: string) {
  const node = group.node(path)
  return { node, id: fieldId(group.id, path), changed: group.differs(path), error: group.errorAt(path) }
}

function Shell<G extends GroupId>({
  group,
  path,
  node,
  id,
  changed,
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
  error: string | undefined
  unit?: string
  width: FieldWidth
  className?: string
  children: ReactNode
}) {
  return (
    <Field
      id={id}
      label={node.label}
      explanation={node.explanation || undefined}
      note={group.group.live ? undefined : t("steward.settings.applies-after-restart")}
      unit={unit}
      width={width}
      changed={changed}
      error={error}
      action={changed && group.writable ? <ResetButton label={node.label} onReset={() => group.reset(path)} /> : null}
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
        disabled={!group.writable}
        onChange={(value) => group.write(path, value)}
        onProblem={(problem) => group.unread(path, problem)}
      />
    </Shell>
  )
}

export function TextSetting<G extends GroupId>({ group, path, width = "md", className }: Bound<G, string>) {
  const field = useField(group, path)
  return (
    <Shell group={group} path={path} {...field} width={width} className={className}>
      <Input
        value={textOf(group.read(path))}
        disabled={!group.writable}
        autoComplete="off"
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
        disabled={!group.writable}
        onCheckedChange={(checked) => group.write(path, checked)}
      />
    </Shell>
  )
}

/** One or several things of the game or of Discord that the spec refers to, picked by name. */
export function ReferenceSetting<G extends GroupId>({
  group,
  path,
  width = "lg",
  className,
}: Bound<G, string | string[]>) {
  const field = useField(group, path)
  const held = group.read(path)
  const multi = Array.isArray(held)
  const values = multi ? held.filter((item) => typeof item === "string") : textOf(held) === "" ? [] : [textOf(held)]
  const reference = field.node.refers
  if (reference === undefined) throw new Error(`${group.id} ${path} refers to nothing`)
  const typed = multi ? (
    <TypedReferenceList
      id={field.id}
      label={field.node.label}
      values={values}
      disabled={!group.writable}
      invalid={field.error !== undefined}
      onChange={(picked) => group.write(path, picked)}
    />
  ) : (
    <Input
      id={field.id}
      value={textOf(held)}
      disabled={!group.writable}
      autoComplete="off"
      spellCheck={false}
      aria-invalid={field.error !== undefined}
      onChange={(event) => group.write(path, event.target.value)}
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
        disabled={!group.writable}
        typed={typed}
        onChange={(picked) => group.write(path, multi ? picked : (picked[0] ?? ""))}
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
