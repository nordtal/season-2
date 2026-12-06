import { useEffect, useId, useRef, useState, type KeyboardEvent, type ReactNode } from "react"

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
import {
  AXES,
  formOf,
  keysOf,
  labelOf,
  locationProblem,
  sameLocationField as same,
  valueAt,
  type LocationForm as Form,
  type LocationKey,
  type LocationShape,
  type LocationValue,
} from "@/components/steward/settings-kit/location-model"
import { pageDraftScope } from "@/lib/draft-scope"
import { useGameData } from "@/lib/queries-settings"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

export {
  BLOCK,
  SPOT_FACING,
  SPOT_YAW,
  locationOf,
  locationProblem,
  settingLocation,
  type LocationKey,
  type LocationShape,
  type LocationValue,
} from "@/components/steward/settings-kit/location-model"

type NumberKey = Exclude<LocationKey, "world">

/** The coordinates of a location as separate tokens, such as X 3971.5, and its facing as one cell. */
function Tokens({ value, shape, aligned }: { value: LocationValue; shape: LocationShape; aligned: boolean }) {
  const degrees = t("steward.settings-kit.unit-degrees")
  const facing = [
    ...(shape.yaw ? [`${labelOf("yaw")} ${value.yaw ?? 0} ${degrees}`] : []),
    ...(shape.pitch ? [`${labelOf("pitch")} ${value.pitch ?? 0} ${degrees}`] : []),
  ]
  const token = "font-mono text-caption whitespace-nowrap text-muted-foreground tnum"
  return (
    <>
      {AXES.map((key) => (
        <span key={key} className={cn(token, aligned && "@location:order-2")}>
          {`${labelOf(key)} ${value[key]}`}
        </span>
      ))}
      <span className={cn("flex flex-wrap gap-x-2", aligned && "@location:order-2")}>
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
  id,
  fieldIds,
  name,
  labelled = false,
  value,
  saved,
  shape,
  pinned = [],
  pinnedVariables,
  disabled = false,
  error,
  fieldErrors,
  flat = false,
  setLabel,
  focusKey,
  saveOnShortcut = true,
  editButtonRef,
  onApply,
  onRemove,
}: {
  /** The DOM id of the focus target (Edit, or the row itself when Edit is disabled). */
  id?: string
  /** Every setting control DOM id this row covers, for SaveBar error jumps and Ctrl+K deep links. */
  fieldIds?: readonly string[]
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
  /** Published environment variable names per pinned field, for dialog hints. */
  pinnedVariables?: Partial<Record<LocationKey, string>>
  disabled?: boolean
  error?: string
  /** Per-field server errors shown under the matching input when the dialog opens. */
  fieldErrors?: Partial<Record<LocationKey, string>>
  /** Drops the row's own border and grid alignment, inside a list row or an inspector. */
  flat?: boolean
  /** The action that sets an unset optional location, such as Set station. */
  setLabel?: string
  /** The `data-focus-field` key of Edit, for an editor that jumps to the row. */
  focusKey?: string
  /** Whether Ctrl+S / Cmd+S inside the dialog runs the host page's save after applying. */
  saveOnShortcut?: boolean
  /** Optional ref callback for the Edit button so a parent can focus a newly added row. */
  editButtonRef?: (button: HTMLButtonElement | null) => void
  /** Writes the changed unpinned fields as one update of the caller's draft. */
  onApply: (changes: Partial<LocationValue>) => void
  /** Removes an optional location or a list entry. */
  onRemove?: () => void
}) {
  const [open, setOpen] = useState(false)
  const [session, setSession] = useState(0)
  const [form, setForm] = useState<Form | null>(null)
  const [initial, setInitial] = useState<Form | undefined>(undefined)
  const edit = useRef<HTMLButtonElement>(null)
  const pendingSave = useRef(false)
  const keys = keysOf(shape)
  const unpinned = keys.filter((key) => !pinned.includes(key))
  const editDisabled = disabled || unpinned.length === 0
  const changed = value !== undefined && unpinned.some((key) => saved === undefined || !same(value[key], saved[key]))
  const title = t("steward.location.edit-named", { name })
  const aligned = !flat
  const fieldIdsAttr = fieldIds && fieldIds.length > 0 ? fieldIds.join(" ") : undefined

  // Wait until the dialog closes and SaveBar's useDraftScope effect commits before running the page save.
  useEffect(() => {
    if (open || !pendingSave.current) return
    pendingSave.current = false
    queueMicrotask(() => pageDraftScope()?.save())
  }, [open])

  const start = () => {
    const opened = formOf(value ?? { world: "", x: 0, y: 0, z: 0, yaw: 0, pitch: 0 })
    setForm(opened)
    setInitial(value === undefined ? undefined : opened)
    setSession((count) => count + 1)
    setOpen(true)
  }

  const revert = () => {
    if (saved === undefined || value === undefined) return
    const changes: Partial<LocationValue> = {}
    for (const key of unpinned) if (!same(value[key], saved[key])) Object.assign(changes, { [key]: saved[key] })
    onApply(changes)
  }

  const action = value === undefined && setLabel !== undefined ? setLabel : t("steward.location.edit")
  const rowContent = (
    <div
      id={editDisabled ? id : undefined}
      tabIndex={editDisabled && (id !== undefined || fieldIdsAttr !== undefined) ? -1 : undefined}
      data-field-ids={editDisabled ? fieldIdsAttr : undefined}
      className={cn(
        "flex min-h-row flex-col gap-1 outline-none",
        aligned &&
          "@location:grid @location:grid-cols-location @location:items-center @location:gap-x-2 @location:gap-y-1",
        !flat &&
          "rounded-md border border-border bg-card px-3 py-2 transition-shadow data-[field-highlight=true]:ring-2 data-[field-highlight=true]:ring-primary data-[field-highlight=true]:ring-offset-2 data-[field-highlight=true]:ring-offset-background",
      )}
      data-slot={!flat ? "field" : undefined}
    >
      <div className={cn("flex items-center justify-between gap-2", aligned && "@location:contents")}>
        <span className={cn("flex min-w-0 items-center gap-1.5", aligned && "@location:order-1")}>
          {labelled ? <span className="truncate text-label font-medium text-foreground">{name}</span> : null}
          {changed ? <DraftDot /> : null}
        </span>
        <span className={cn("flex items-center justify-end gap-1", aligned && "@location:order-3")}>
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
            ref={(node) => {
              edit.current = node
              editButtonRef?.(node)
            }}
            id={editDisabled ? undefined : id}
            data-field-ids={editDisabled ? undefined : fieldIdsAttr}
            type="button"
            variant="outline"
            size="sm"
            data-focus-field={focusKey}
            aria-label={value === undefined && setLabel !== undefined ? setLabel : title}
            disabled={editDisabled}
            onClick={start}
          >
            {action}
          </Button>
        </span>
      </div>
      <div className={cn("flex flex-wrap items-center gap-x-3 gap-y-0.5", aligned && "@location:contents")}>
        {value === undefined ? (
          <span
            className={cn("text-caption text-muted-foreground", aligned && "@location:order-2 @location:col-span-5")}
          >
            {t("steward.location.unset")}
          </span>
        ) : (
          <>
            <span className={cn("flex min-w-0 items-center gap-1.5", aligned && "@location:order-2")}>
              <WorldIcon world={value.world} />
              <span className="truncate font-mono text-caption text-foreground">{value.world}</span>
            </span>
            <Tokens value={value} shape={shape} aligned={aligned} />
          </>
        )}
      </div>
      {error ? (
        <p
          role="alert"
          className={cn("text-caption text-destructive", aligned && "@location:order-4 @location:col-span-full")}
        >
          {error}
        </p>
      ) : null}
      {form !== null ? (
        <LocationEditorDialog
          key={session}
          open={open}
          title={title}
          form={form}
          initial={initial}
          onForm={setForm}
          saved={saved}
          shape={shape}
          pinned={pinned}
          pinnedVariables={pinnedVariables}
          fieldErrors={fieldErrors}
          removable={onRemove !== undefined}
          returnFocus={() => edit.current?.focus()}
          onCancel={() => setOpen(false)}
          onApply={(changes, thenSave) => {
            onApply(changes)
            if (thenSave && saveOnShortcut) pendingSave.current = true
            setOpen(false)
          }}
        />
      ) : null}
    </div>
  )
  return aligned ? <div className="@container min-w-0">{rowContent}</div> : rowContent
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
  pinnedVariables,
  fieldErrors,
  removable,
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
  pinnedVariables?: Partial<Record<LocationKey, string>>
  fieldErrors?: Partial<Record<LocationKey, string>>
  /** Whether the host location can normally be removed when unpinned. */
  removable: boolean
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
  const [edited, setEdited] = useState<ReadonlySet<LocationKey>>(() => new Set())
  const [triedSubmit, setTriedSubmit] = useState(false)
  const worldHeights = useGameData().data?.smp?.worldHeights
  const problems = Object.fromEntries(
    unpinned.map((key) => [key, locationProblem(key, form[key], shape)] as const),
  ) as Partial<Record<LocationKey, string | null>>
  const firstProblem = unpinned.find((key) => problems[key] !== null)
  const valid = firstProblem === undefined
  const firstServerError = unpinned.find((key) => fieldErrors?.[key] !== undefined)

  const worldName = form.world.trim()
  const bounds = worldName ? worldHeights?.[worldName] : undefined
  const heightWarning = (() => {
    if (bounds === undefined || (problems.y ?? null) !== null) return null
    const y = Number(form.y.trim())
    if (y >= bounds.minY && y < bounds.maxYExclusive) return null
    return t("steward.location.height-warning", { world: worldName, min: bounds.minY, max: bounds.maxYExclusive - 1 })
  })()

  const change = (key: LocationKey, text: string) => {
    edits.current += 1
    setEdited((prev) => (prev.has(key) ? prev : new Set([...prev, key])))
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
      setTriedSubmit(true)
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
    setEdited(new Set(unpinned))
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

  const shownProblemOf = (key: LocationKey): string | null => {
    const local = problems[key] ?? null
    if (local !== null) {
      if (initial !== undefined || edited.has(key) || triedSubmit || form[key] !== "") return local
      return null
    }
    if (!edited.has(key) && fieldErrors?.[key] !== undefined) return fieldErrors[key]
    return null
  }

  const fieldOf = (key: LocationKey, input: ReactNode, warning?: string | null) => {
    const shownProblem = shownProblemOf(key)
    const pinnedHere = pinned.includes(key)
    const pinVar = pinnedVariables?.[key]
    const pinTip = pinVar ? t("steward.settings.pinned", { variable: pinVar }) : t("steward.location.pinned")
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
          <Hint tip={pinTip}>
            <span>{input}</span>
          </Hint>
        ) : (
          input
        )}
        {shownProblem !== null ? (
          <p id={`${idOf(key)}-error`} className="text-caption text-destructive">
            {shownProblem}
          </p>
        ) : warning ? (
          <p id={`${idOf(key)}-warning`} className="text-caption text-warning">
            {warning}
          </p>
        ) : null}
      </div>
    )
  }

  const numberInput = (key: NumberKey) => {
    const shownProblem = shownProblemOf(key)
    const warningId = key === "y" && shownProblem === null && heightWarning ? `${idOf(key)}-warning` : undefined
    return (
      <Input
        id={idOf(key)}
        inputMode={shape.block && key !== "yaw" && key !== "pitch" ? "numeric" : "decimal"}
        className="font-sans tnum"
        value={form[key]}
        readOnly={pinned.includes(key)}
        aria-invalid={shownProblem !== null || (problems[key] ?? null) !== null ? true : undefined}
        aria-describedby={shownProblem !== null ? `${idOf(key)}-error` : warningId}
        autoComplete="off"
        spellCheck={false}
        onChange={(event) => change(key, event.target.value)}
      />
    )
  }

  return (
    <ResponsiveDialog open={open} onOpenChange={(next) => (next ? undefined : onCancel())}>
      <ResponsiveDialogContent
        onKeyDown={onKeyDown}
        onOpenAutoFocus={(event) => {
          if (firstServerError === undefined) return
          const target = document.getElementById(idOf(firstServerError))
          if (target === null) return
          event.preventDefault()
          target.focus()
        }}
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
                  aria-invalid={shownProblemOf("world") !== null ? true : undefined}
                  aria-describedby={shownProblemOf("world") !== null ? `${idOf("world")}-error` : undefined}
                  autoComplete="off"
                  spellCheck={false}
                  onChange={(event) => change("world", event.target.value)}
                />
              }
              onChange={(values) => change("world", values[0] ?? "")}
            />,
          )}
          <div className="grid grid-cols-1 gap-3 md:grid-cols-3">
            {AXES.map((key) => fieldOf(key, numberInput(key), key === "y" ? heightWarning : null))}
          </div>
          {shape.yaw || shape.pitch ? (
            <div className="grid grid-cols-2 gap-3">
              {shape.yaw ? fieldOf("yaw", numberInput("yaw")) : null}
              {shape.pitch ? fieldOf("pitch", numberInput("pitch")) : null}
            </div>
          ) : null}
          {removable && pinned.length > 0 ? (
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
  saveOnShortcut = true,
  onAdd,
  onAddedFocus,
}: {
  label: string
  title: string
  shape: LocationShape
  disabled?: boolean
  saveOnShortcut?: boolean
  onAdd: (location: LocationValue) => void
  /** Called on close after Apply to move focus to the newly created row's Edit button. */
  onAddedFocus?: () => void
}) {
  const [open, setOpen] = useState(false)
  const [session, setSession] = useState(0)
  const [form, setForm] = useState<Form | null>(null)
  const button = useRef<HTMLButtonElement>(null)
  const added = useRef(false)
  const pendingSave = useRef(false)

  useEffect(() => {
    if (open || !pendingSave.current) return
    pendingSave.current = false
    queueMicrotask(() => pageDraftScope()?.save())
  }, [open])

  return (
    <>
      <Button
        ref={button}
        type="button"
        variant="outline"
        size="sm"
        disabled={disabled}
        onClick={() => {
          added.current = false
          setForm(formOf({ world: "", x: 0, y: 0, z: 0, yaw: 0, pitch: 0 }))
          setSession((count) => count + 1)
          setOpen(true)
        }}
      >
        <PlusIcon aria-hidden />
        {label}
      </Button>
      {form !== null ? (
        <LocationEditorDialog
          key={session}
          open={open}
          title={title}
          form={form}
          initial={undefined}
          onForm={setForm}
          saved={undefined}
          shape={shape}
          pinned={[]}
          removable={false}
          returnFocus={() => {
            if (added.current && onAddedFocus) {
              added.current = false
              onAddedFocus()
            } else {
              added.current = false
              button.current?.focus()
            }
          }}
          onCancel={() => {
            added.current = false
            setOpen(false)
          }}
          onApply={(changes, thenSave) => {
            const { world = "", x = 0, y = 0, z = 0, yaw, pitch } = changes
            added.current = true
            onAdd({
              world,
              x,
              y,
              z,
              ...(shape.yaw ? { yaw: yaw ?? 0 } : {}),
              ...(shape.pitch ? { pitch: pitch ?? 0 } : {}),
            })
            if (thenSave && saveOnShortcut) pendingSave.current = true
            setOpen(false)
          }}
        />
      ) : null}
    </>
  )
}
