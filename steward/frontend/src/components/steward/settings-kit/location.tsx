import { useId, useRef, useState, type KeyboardEvent, type ReactNode } from "react"

import { DraftDot } from "@/components/steward/draft-dot"
import { CaptureNoticeHoistedContext } from "@/components/steward/game-groups/in-game-capture"
import { TakePosition, type TakenPosition } from "@/components/steward/game-groups/take-position"
import { ReferencePicker } from "@/components/steward/reference-picker"
import { Hint } from "@/components/steward/status"
import { WorldIcon } from "@/components/steward/world-icon"
import { Button } from "@/components/ui/button"
import { ArrowCounterClockwiseIcon, PlusIcon, TrashIcon } from "@/components/ui/icons"
import { Input } from "@/components/ui/input"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogDescription,
  ResponsiveDialogFooter,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
} from "@/components/ui/responsive-dialog"
import type { Json } from "@/lib/setting-rules"
import { activeDraftScope } from "@/lib/draft-scope"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

/** A place in a world: where it is and, for a spot, which way it faces. */
export type LocationValue = { world: string; x: number; y: number; z: number; yaw?: number; pitch?: number }

export type LocationKey = keyof LocationValue

/** What a location holds: a whole block or a free spot, and whether it carries yaw and pitch. */
export type LocationShape = { block: boolean; yaw: boolean; pitch: boolean }

/** A free spot that faces a way, such as a spawn point. */
export const SPOT_FACING: LocationShape = { block: false, yaw: true, pitch: true }

/** A free spot that faces a compass direction only, such as a board. */
export const SPOT_YAW: LocationShape = { block: false, yaw: true, pitch: false }

/** A whole block, such as a wheel block. */
export const BLOCK: LocationShape = { block: true, yaw: false, pitch: false }

type NumberKey = Exclude<LocationKey, "world">

type Form = Record<LocationKey, string>

const AXES = ["x", "y", "z"] as const

function keysOf(shape: LocationShape): LocationKey[] {
  return ["world", ...AXES, ...(shape.yaw ? (["yaw"] as const) : []), ...(shape.pitch ? (["pitch"] as const) : [])]
}

function labelOf(key: LocationKey): string {
  const labels: Record<LocationKey, string> = {
    world: t("steward.location.world"),
    x: t("steward.location.x"),
    y: t("steward.location.y"),
    z: t("steward.location.z"),
    yaw: t("steward.location.yaw"),
    pitch: t("steward.location.pitch"),
  }
  return labels[key]
}

function formOf(value: LocationValue): Form {
  return {
    world: value.world,
    x: String(value.x),
    y: String(value.y),
    z: String(value.z),
    yaw: String(value.yaw ?? 0),
    pitch: String(value.pitch ?? 0),
  }
}

/** Why the typed text of `key` is no value for a location of `shape`, or null when it is one. */
export function locationProblem(key: LocationKey, text: string, shape: LocationShape): string | null {
  if (key === "world") return text.trim() === "" ? t("steward.location.world-required") : null
  const trimmed = text.trim()
  const number = Number(trimmed)
  if (trimmed === "" || !Number.isFinite(number)) return t("steward.location.number")
  if (shape.block && key !== "yaw" && key !== "pitch" && !Number.isInteger(number)) return t("steward.location.whole")
  if (key === "yaw" && (number < -180 || number > 180)) return t("steward.location.range", { least: -180, most: 180 })
  if (key === "pitch" && (number < -90 || number > 90)) return t("steward.location.range", { least: -90, most: 90 })
  return null
}

function valueAt(form: Form, key: LocationKey): string | number {
  return key === "world" ? form.world : Number(form[key].trim())
}

function same(a: string | number | undefined, b: string | number | undefined): boolean {
  return a === b
}

/** Reads a stored record as a location, or undefined when it lacks a world or a coordinate. */
export function locationOf(json: Json | undefined): LocationValue | undefined {
  if (typeof json !== "object" || json === null || Array.isArray(json)) return undefined
  const { world, x, y, z, yaw, pitch } = json
  if (typeof world !== "string" || typeof x !== "number" || typeof y !== "number" || typeof z !== "number")
    return undefined
  return {
    world,
    x,
    y,
    z,
    ...(typeof yaw === "number" ? { yaw } : {}),
    ...(typeof pitch === "number" ? { pitch } : {}),
  }
}

/** The part of a setting group a location row reads and writes. */
type LocationGroup = {
  read: (path: string) => Json | undefined
  savedValue: (path: string) => Json | undefined
  write: (path: string, value: Json) => void
  environmentOverridden: (path: string) => boolean
  errorAt: (path: string) => string | undefined
}

/** Binds the location record at `base` of a setting group to a summary row: its value, saved value, pins and error. */
export function settingLocation(group: LocationGroup, base: string, shape: LocationShape) {
  const keys = keysOf(shape)
  return {
    value: locationOf(group.read(base)),
    saved: locationOf(group.savedValue(base)),
    pinned: keys.filter((key) => group.environmentOverridden(`${base}.${key}`)),
    error:
      keys.map((key) => group.errorAt(`${base}.${key}`)).find((found) => found !== undefined) ?? group.errorAt(base),
    onApply: (changes: Partial<LocationValue>) => {
      for (const [key, value] of Object.entries(changes)) if (value !== undefined) group.write(`${base}.${key}`, value)
    },
  }
}

/** The coordinates of a location as separate tokens, such as X 3971.5, and its facing as one cell. */
function Tokens({ value, shape }: { value: LocationValue; shape: LocationShape }) {
  const degrees = t("steward.settings-kit.unit-degrees")
  const facing = [
    ...(shape.yaw ? [`${labelOf("yaw")} ${value.yaw ?? 0} ${degrees}`] : []),
    ...(shape.pitch ? [`${labelOf("pitch")} ${value.pitch ?? 0} ${degrees}`] : []),
  ]
  const token = "font-mono text-caption whitespace-nowrap text-muted-foreground tnum"
  return (
    <>
      {AXES.map((key) => (
        <span key={key} className={cn(token, "md:order-2")}>
          {`${labelOf(key)} ${value[key]}`}
        </span>
      ))}
      <span className="flex flex-wrap gap-x-2 md:order-2">
        {facing.map((part) => (
          <span key={part} className={token}>
            {part}
          </span>
        ))}
      </span>
    </>
  )
}

/**
 * One location as a compact row of read-only values with Edit, Revert and Remove. Edit opens the location dialog, a
 * centred dialog from the tablet width and a drawer below it, where the values are typed or taken from the game.
 */
export function LocationSummaryRow({
  name,
  labelled = false,
  value,
  saved,
  shape,
  pinned = [],
  disabled = false,
  error,
  flat = false,
  setLabel,
  focusKey,
  onApply,
  onRemove,
}: {
  /** What the location is called, such as Spawn point, for the dialog's heading and the actions' names. */
  name: string
  /** Shows the name in the row, where no heading above names it. */
  labelled?: boolean
  /** The location, or undefined while an optional one is unset. */
  value: LocationValue | undefined
  /** The saved location, for the draft marks and Revert. */
  saved: LocationValue | undefined
  shape: LocationShape
  /** The fields the deployment sets, which stay read-only. */
  pinned?: readonly LocationKey[]
  disabled?: boolean
  error?: string
  /** Drops the row's own border, inside a list row or an inspector. */
  flat?: boolean
  /** The action that sets an unset optional location, such as Set station. */
  setLabel?: string
  /** The `data-focus-field` key of Edit, for an editor that jumps to the row. */
  focusKey?: string
  /** Writes the changed unpinned fields as one update of the caller's draft. */
  onApply: (changes: Partial<LocationValue>) => void
  /** Removes an optional location or a list entry. */
  onRemove?: () => void
}) {
  const [open, setOpen] = useState(false)
  const [form, setForm] = useState<Form | null>(null)
  const [initial, setInitial] = useState<Form | undefined>(undefined)
  const edit = useRef<HTMLButtonElement>(null)
  const keys = keysOf(shape)
  const unpinned = keys.filter((key) => !pinned.includes(key))
  const changed = value !== undefined && unpinned.some((key) => saved === undefined || !same(value[key], saved[key]))
  const title = t("steward.location.edit-named", { name })

  const start = () => {
    const opened = formOf(value ?? { world: "", x: 0, y: 0, z: 0, yaw: 0, pitch: 0 })
    setForm(opened)
    setInitial(value === undefined ? undefined : opened)
    setOpen(true)
  }

  const revert = () => {
    if (saved === undefined || value === undefined) return
    const changes: Partial<LocationValue> = {}
    for (const key of unpinned) if (!same(value[key], saved[key])) Object.assign(changes, { [key]: saved[key] })
    onApply(changes)
  }

  const action = value === undefined && setLabel !== undefined ? setLabel : t("steward.location.edit")
  // From the tablet width every row shares one grid, so the values of sibling rows line up. Below it the name and
  // actions share the first line and the values wrap beneath them; `md:contents` and `order` switch between the two.
  return (
    <div
      className={cn(
        "flex min-h-row flex-col gap-1 md:grid md:grid-cols-location md:items-center md:gap-x-3 md:gap-y-1",
        !flat && "rounded-md border border-border bg-card px-3 py-2",
      )}
    >
      <div className="flex items-center justify-between gap-2 md:contents">
        <span className="flex min-w-0 items-center gap-1.5 md:order-1">
          {labelled ? <span className="truncate text-label font-medium text-foreground">{name}</span> : null}
          {changed ? <DraftDot /> : null}
        </span>
        <span className="flex items-center justify-end gap-1 md:order-3">
          {changed && saved !== undefined ? (
            <Hint tip={t("steward.location.revert-named", { name })}>
              <Button
                type="button"
                variant="ghost"
                size="icon-sm"
                aria-label={t("steward.location.revert-named", { name })}
                disabled={disabled}
                onClick={revert}
              >
                <ArrowCounterClockwiseIcon aria-hidden />
              </Button>
            </Hint>
          ) : null}
          {onRemove && value !== undefined && pinned.length === 0 ? (
            <Hint tip={t("steward.form.remove-named", { name })}>
              <Button
                type="button"
                variant="ghost"
                size="icon-sm"
                aria-label={t("steward.form.remove-named", { name })}
                disabled={disabled}
                onClick={onRemove}
              >
                <TrashIcon aria-hidden />
              </Button>
            </Hint>
          ) : null}
          <Button
            ref={edit}
            type="button"
            variant="outline"
            size="sm"
            data-focus-field={focusKey}
            aria-label={value === undefined && setLabel !== undefined ? setLabel : title}
            disabled={disabled || unpinned.length === 0}
            onClick={start}
          >
            {action}
          </Button>
        </span>
      </div>
      <div className="flex flex-wrap items-center gap-x-3 gap-y-0.5 md:contents">
        {value === undefined ? (
          <span className="text-caption text-muted-foreground md:order-2 md:col-span-5">
            {t("steward.location.unset")}
          </span>
        ) : (
          <>
            <span className="flex min-w-0 items-center gap-1.5 md:order-2">
              <WorldIcon world={value.world} />
              <span className="truncate font-mono text-caption text-foreground">{value.world}</span>
            </span>
            <Tokens value={value} shape={shape} />
          </>
        )}
      </div>
      {error ? (
        <p role="alert" className="text-caption text-destructive md:order-4 md:col-span-full">
          {error}
        </p>
      ) : null}
      {form !== null ? (
        <LocationEditorDialog
          open={open}
          title={title}
          form={form}
          initial={initial}
          onForm={setForm}
          saved={saved}
          shape={shape}
          pinned={pinned}
          canRemove={onRemove !== undefined && pinned.length === 0}
          returnFocus={() => edit.current?.focus()}
          onCancel={() => setOpen(false)}
          onApply={(changes, thenSave) => {
            onApply(changes)
            setOpen(false)
            // The draft scope registers its new change after this render, so the save waits for it.
            if (thenSave) window.setTimeout(() => activeDraftScope()?.save(), 0)
          }}
        />
      ) : null}
    </div>
  )
}

/**
 * The dialog that edits one location: the world, X, Y and Z and, where the location has them, yaw and pitch, with
 * Take my position. Its values live in the caller, so crossing into the drawer at the phone width keeps them.
 */
export function LocationEditorDialog({
  open,
  title,
  form,
  initial,
  onForm,
  saved,
  shape,
  pinned,
  canRemove,
  returnFocus,
  onCancel,
  onApply,
}: {
  open: boolean
  title: string
  form: Form
  /** The values as the dialog opened, so Apply writes only what changed, or undefined to write every field. */
  initial: Form | undefined
  onForm: (form: Form) => void
  saved: LocationValue | undefined
  shape: LocationShape
  pinned: readonly LocationKey[]
  canRemove: boolean
  /** Puts the focus back on the control that opened the dialog once it closes. */
  returnFocus: () => void
  onCancel: () => void
  onApply: (changes: Partial<LocationValue>, thenSave: boolean) => void
}) {
  const keys = keysOf(shape)
  const unpinned = keys.filter((key) => !pinned.includes(key))
  const ids = useId()
  const idOf = (key: LocationKey) => `${ids}-${key}`
  const edits = useRef(0)
  const askedAt = useRef<number | null>(null)
  const [notice, setNotice] = useState<string | null>(null)
  const problems = Object.fromEntries(
    unpinned.map((key) => [key, locationProblem(key, form[key], shape)] as const),
  ) as Partial<Record<LocationKey, string | null>>
  const firstProblem = unpinned.find((key) => problems[key] !== null)
  const valid = firstProblem === undefined

  const change = (key: LocationKey, text: string) => {
    edits.current += 1
    onForm({ ...form, [key]: text })
  }

  const changes = (): Partial<LocationValue> => {
    const out: Partial<LocationValue> = {}
    for (const key of unpinned) {
      const next = valueAt(form, key)
      if (initial === undefined || !same(valueAt(initial, key), next)) Object.assign(out, { [key]: next })
    }
    return out
  }

  const apply = (thenSave: boolean) => {
    if (!valid) {
      document.getElementById(idOf(firstProblem))?.focus()
      return
    }
    onApply(changes(), thenSave)
  }

  const taken = (place: TakenPosition) => {
    if (askedAt.current !== edits.current) {
      setNotice(t("steward.location.capture-dropped"))
      return
    }
    if (pinned.includes("world") && place.world !== form.world) {
      setNotice(t("steward.location.capture-other-world", { world: place.world, pinned: form.world }))
      return
    }
    const next = { ...form }
    for (const key of unpinned) {
      const raw = place[key]
      next[key] =
        typeof raw === "number" && shape.block && key !== "yaw" && key !== "pitch"
          ? String(Math.floor(raw))
          : String(raw)
    }
    onForm(next)
    setNotice(t("steward.location.captured"))
  }

  const onKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
    if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === "s") {
      event.preventDefault()
      event.stopPropagation()
      apply(true)
      return
    }
    const target = event.target
    if (
      event.key === "Enter" &&
      !event.nativeEvent.isComposing &&
      target instanceof HTMLInputElement &&
      target.getAttribute("aria-expanded") !== "true"
    ) {
      event.preventDefault()
      apply(false)
    }
  }

  const revertButton = (key: LocationKey): ReactNode => {
    if (saved === undefined || pinned.includes(key)) return null
    const now = locationProblem(key, form[key], shape) === null ? valueAt(form, key) : undefined
    if (same(now, saved[key])) return null
    const label = t("steward.location.revert-field", { field: labelOf(key), value: String(saved[key] ?? "") })
    return (
      <Hint tip={label}>
        <Button
          type="button"
          variant="ghost"
          size="icon-sm"
          aria-label={label}
          onClick={() => change(key, String(saved[key] ?? ""))}
        >
          <ArrowCounterClockwiseIcon aria-hidden />
        </Button>
      </Hint>
    )
  }

  const fieldOf = (key: LocationKey, input: ReactNode) => {
    const problem = problems[key] ?? null
    const pinnedHere = pinned.includes(key)
    return (
      <div key={key} className="flex min-w-0 flex-col gap-1">
        <span className="flex min-h-6 items-center gap-1.5">
          <label htmlFor={idOf(key)} className="text-label font-medium text-foreground">
            {labelOf(key)}
          </label>
          {saved !== undefined && !pinnedHere && revertButton(key) !== null ? <DraftDot /> : null}
          <span className="ml-auto">{revertButton(key)}</span>
        </span>
        {pinnedHere ? (
          <Hint tip={t("steward.location.pinned")}>
            <span>{input}</span>
          </Hint>
        ) : (
          input
        )}
        {problem !== null && form[key] !== "" ? (
          <p id={`${idOf(key)}-error`} className="text-caption text-destructive">
            {problem}
          </p>
        ) : null}
      </div>
    )
  }

  const numberInput = (key: NumberKey) => (
    <Input
      id={idOf(key)}
      inputMode={shape.block && key !== "yaw" && key !== "pitch" ? "numeric" : "decimal"}
      className="font-mono tnum"
      value={form[key]}
      readOnly={pinned.includes(key)}
      aria-invalid={problems[key] ? true : undefined}
      aria-describedby={problems[key] ? `${idOf(key)}-error` : undefined}
      autoComplete="off"
      spellCheck={false}
      onChange={(event) => change(key, event.target.value)}
    />
  )

  return (
    <ResponsiveDialog open={open} onOpenChange={(next) => (next ? undefined : onCancel())}>
      <ResponsiveDialogContent
        onKeyDown={onKeyDown}
        onCloseAutoFocus={(event) => {
          event.preventDefault()
          returnFocus()
        }}
      >
        <ResponsiveDialogHeader>
          <ResponsiveDialogTitle>{title}</ResponsiveDialogTitle>
          <ResponsiveDialogDescription className="sr-only">{title}</ResponsiveDialogDescription>
        </ResponsiveDialogHeader>
        <div className="flex min-h-0 flex-col gap-4 overflow-y-auto">
          <CaptureNoticeHoistedContext value={false}>
            <TakePosition
              shape={shape.block ? "block" : "spot"}
              disabled={unpinned.length === 0}
              onAsked={() => {
                askedAt.current = edits.current
                setNotice(null)
              }}
              onTaken={taken}
            />
          </CaptureNoticeHoistedContext>
          <p
            role="status"
            aria-live="polite"
            className={cn("text-caption text-muted-foreground", !notice && "sr-only")}
          >
            {notice}
          </p>
          {fieldOf(
            "world",
            <ReferencePicker
              id={idOf("world")}
              label={labelOf("world")}
              reference={{ to: "WORLD", optional: false }}
              values={form.world === "" ? [] : [form.world]}
              multi={false}
              disabled={pinned.includes("world")}
              typed={
                <Input
                  id={idOf("world")}
                  value={form.world}
                  disabled={pinned.includes("world")}
                  autoComplete="off"
                  spellCheck={false}
                  onChange={(event) => change("world", event.target.value)}
                />
              }
              onChange={(values) => change("world", values[0] ?? "")}
            />,
          )}
          <div className="grid grid-cols-1 gap-3 md:grid-cols-3">
            {AXES.map((key) => fieldOf(key, numberInput(key)))}
          </div>
          {shape.yaw || shape.pitch ? (
            <div className="grid grid-cols-2 gap-3">
              {shape.yaw ? fieldOf("yaw", numberInput("yaw")) : null}
              {shape.pitch ? fieldOf("pitch", numberInput("pitch")) : null}
            </div>
          ) : null}
          {!canRemove && pinned.length > 0 ? (
            <p className="text-caption text-muted-foreground">{t("steward.location.pinned-remove")}</p>
          ) : null}
        </div>
        <ResponsiveDialogFooter>
          <Button type="button" variant="outline" onClick={onCancel}>
            {t("steward.form.cancel")}
          </Button>
          <Button type="button" disabled={!valid} onClick={() => apply(false)}>
            {t("steward.location.apply")}
          </Button>
        </ResponsiveDialogFooter>
      </ResponsiveDialogContent>
    </ResponsiveDialog>
  )
}

/** A button that adds a location to a list through the location dialog. Cancel adds nothing. */
export function LocationAddButton({
  label,
  title,
  shape,
  disabled = false,
  onAdd,
}: {
  label: string
  title: string
  shape: LocationShape
  disabled?: boolean
  onAdd: (location: LocationValue) => void
}) {
  const [open, setOpen] = useState(false)
  const [form, setForm] = useState<Form | null>(null)
  const button = useRef<HTMLButtonElement>(null)
  return (
    <>
      <Button
        ref={button}
        type="button"
        variant="outline"
        size="sm"
        disabled={disabled}
        onClick={() => {
          setForm(formOf({ world: "", x: 0, y: 0, z: 0, yaw: 0, pitch: 0 }))
          setOpen(true)
        }}
      >
        <PlusIcon aria-hidden />
        {label}
      </Button>
      {form !== null ? (
        <LocationEditorDialog
          open={open}
          title={title}
          form={form}
          initial={undefined}
          onForm={setForm}
          saved={undefined}
          shape={shape}
          pinned={[]}
          canRemove
          returnFocus={() => button.current?.focus()}
          onCancel={() => setOpen(false)}
          onApply={(changes, thenSave) => {
            const { world = "", x = 0, y = 0, z = 0, yaw, pitch } = changes
            onAdd({
              world,
              x,
              y,
              z,
              ...(shape.yaw ? { yaw: yaw ?? 0 } : {}),
              ...(shape.pitch ? { pitch: pitch ?? 0 } : {}),
            })
            setOpen(false)
            if (thenSave) window.setTimeout(() => activeDraftScope()?.save(), 0)
          }}
        />
      ) : null}
    </>
  )
}
