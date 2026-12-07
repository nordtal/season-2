import { use, useCallback, useEffect, type ReactNode } from "react"

import { ColourControl } from "@/components/steward/colour-control"
import { Field, type FieldWidth } from "@/components/steward/field"
import { GameIcon } from "@/components/steward/game-icon"
import { ReferencePicker } from "@/components/steward/reference-picker"
import { ChipCombobox } from "@/components/steward/settings-kit/chip-combobox"
import { CurrencyInput, NumberBox } from "@/components/steward/settings-kit/number-inputs"
import { StringListInput } from "@/components/steward/settings-kit/string-list-input"
import { OwnerBadge } from "@/components/steward/settings-kit/owner-badge"
import {
  OwnerHoistedContext,
  RestartHoistedContext,
  StepUpHoistedContext,
} from "@/components/steward/settings-kit/restart-context"
import { SettingActions, settingStatus } from "@/components/steward/settings-kit/setting-cell"
import { Tip } from "@/components/steward/status"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { Switch } from "@/components/ui/switch"
import { cn } from "@/lib/utils"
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
import { useGameData } from "@/lib/queries"
import type { Json } from "@/lib/setting-rules"
import { fieldOwner, requiresStepUp } from "@/lib/settings-registry"
import type { SettingGroupState } from "@/lib/use-setting-group"
import { choice, t } from "@/lib/texts"
import { recognizedWeekdays } from "@/lib/weekdays"

const HH_MM = /^([01]\d|2[0-3]):[0-5]\d$/
const HEX_COLOUR = /^#[0-9a-f]{6}$/i

export { CurrencyInput, NumberBox }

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
  return typeof value === "number" || typeof value === "boolean" ? String(value) : JSON.stringify(value)
}

/** Returns the environment-override note and tooltip hint for `path` when pinned by an environment variable. */
export function envOverrideCopy<G extends GroupId>(
  group: SettingGroupState<G>,
  path: string,
): { note?: string; hint?: string } {
  if (!group.environmentOverridden(path)) return {}
  const envInfo = group.envOverride(path)
  const variable = envInfo?.variable?.trim() || ""
  const saved = group.savedValue(path)
  const savedText = formatSavedValue(saved)
  const showSaved =
    savedText !== "" &&
    (envInfo?.value === undefined ||
      envInfo.value === null ||
      !isJson(envInfo.value) ||
      !sameJson(saved, envInfo.value))
  const note = variable
    ? showSaved
      ? t("steward.settings.env-override-saved", { variable, saved: savedText })
      : t("steward.settings.env-override-var", { variable })
    : t("steward.settings.env-override")
  const hint = variable
    ? showSaved
      ? t("steward.settings.env-override-saved-tip", { variable, saved: savedText })
      : t("steward.settings.env-override-var-tip", { variable })
    : t("steward.settings.env-override-tip")
  return { note, hint }
}

function Shell<G extends GroupId>({
  group,
  path,
  node,
  label,
  labelIcon,
  status,
  id,
  locked,
  disabled = false,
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
  labelIcon?: ReactNode
  status?: ReactNode
  id: string
  locked: boolean
  disabled?: boolean
  error: string | undefined
  unit?: string
  width: FieldWidth
  className?: string
  children: ReactNode
}) {
  const restartHoisted = use(RestartHoistedContext)
  const stepUpHoisted = use(StepUpHoistedContext)
  const ownerHoisted = use(OwnerHoistedContext)
  const owner = fieldOwner(group.id, path)
  const ownerBadge = owner !== "steward" && ownerHoisted !== owner ? <OwnerBadge owner={owner} /> : undefined
  const stepUpBadge =
    !stepUpHoisted && !locked && group.writable && requiresStepUp(group.id) ? (
      <Tip
        content={t("steward.settings-kit.permission-step-up-tip")}
        className="items-center pointer-coarse:min-h-control pointer-coarse:min-w-control pointer-coarse:justify-center"
      >
        <Badge variant="outline" className="font-normal text-muted-foreground">
          {t("steward.settings-kit.permission-step-up")}
        </Badge>
      </Tip>
    ) : undefined
  const fieldBadge =
    stepUpBadge && ownerBadge ? (
      <span className="inline-flex flex-wrap items-center gap-1.5">
        {stepUpBadge}
        {ownerBadge}
      </span>
    ) : (
      (stepUpBadge ?? ownerBadge)
    )
  const shownLabel = label ?? node.label
  const envCopy = locked ? envOverrideCopy(group, path) : {}
  const note = locked
    ? envCopy.note
    : restartHoisted
      ? undefined
      : group.group.live
        ? t("steward.settings-kit.live-badge")
        : t("steward.settings.applies-after-restart")
  const hint = locked ? envCopy.hint : undefined
  const fieldLabel =
    labelIcon !== undefined ? (
      <span className="inline-flex items-center gap-1.5">
        {labelIcon}
        <span>{shownLabel}</span>
      </span>
    ) : (
      shownLabel
    )
  const baseStatus = settingStatus(group, path)
  const extraStatus = status !== undefined && status !== null && status !== false && status !== "" ? status : undefined
  const combinedStatus =
    extraStatus !== undefined && baseStatus !== undefined ? (
      <span className="inline-flex flex-wrap items-center gap-2">
        <span>{extraStatus}</span>
        <span>{baseStatus}</span>
      </span>
    ) : (
      (extraStatus ?? baseStatus)
    )
  return (
    <Field
      id={id}
      label={fieldLabel}
      badge={fieldBadge}
      hint={hint}
      help={node.help || undefined}
      explanation={node.explanation || undefined}
      note={note}
      unit={unit}
      width={width}
      changed={group.fieldState(path).changed}
      overridden={group.fieldState(path).overridden}
      changeLabel={t("steward.settings-kit.unsaved-change")}
      status={combinedStatus}
      error={error}
      action={disabled ? undefined : <SettingActions group={group} path={path} label={shownLabel} compact />}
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
  labelIcon,
  status,
  unit,
  disabled = false,
  width = "sm",
  className,
}: Bound<G, number> & {
  label?: string
  labelIcon?: ReactNode
  status?: ReactNode
  unit?: string
  disabled?: boolean
}) {
  const field = useField(group, path)
  const effectiveDisabled = field.disabled || disabled
  return (
    <Shell
      group={group}
      path={path}
      {...field}
      disabled={effectiveDisabled}
      label={label}
      labelIcon={labelIcon}
      status={status}
      unit={unit}
      width={width}
      className={className}
    >
      <NumberBox
        value={numberOf(group.read(path))}
        whole={field.node.type === "INTEGER"}
        disabled={effectiveDisabled}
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
  status,
  width = "md",
  mono = false,
  tabular = false,
  disabled = false,
  placeholder,
  validate,
  className,
}: Bound<G, string> & {
  label?: string
  status?: ReactNode
  mono?: boolean
  tabular?: boolean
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
    <Shell
      group={group}
      path={path}
      {...field}
      disabled={effectiveDisabled}
      label={label}
      status={status}
      width={width}
      className={className}
    >
      <Input
        value={value}
        disabled={effectiveDisabled}
        autoComplete="off"
        spellCheck={mono || tabular ? false : undefined}
        placeholder={placeholder}
        className={cn(mono && "font-mono", tabular && "tnum")}
        onChange={(event) => group.write(path, event.target.value)}
      />
    </Shell>
  )
}

export function SwitchSetting<G extends GroupId>({
  group,
  path,
  disabled = false,
  className,
}: Bound<G, boolean> & { disabled?: boolean }) {
  const field = useField(group, path)
  const effectiveDisabled = field.disabled || disabled
  return (
    <Shell group={group} path={path} {...field} disabled={effectiveDisabled} width="full" className={className}>
      <Switch
        checked={group.read(path) === true}
        disabled={effectiveDisabled}
        onCheckedChange={(checked) => group.write(path, checked)}
      />
    </Shell>
  )
}

/** A closed choice field backed by the spec's `@AllowedValues`, bundle labels and optional `@ChoiceNames` item icons. */
export function SelectSetting<G extends GroupId>({
  group,
  path,
  width = "md",
  disabled = false,
  className,
  options,
  placeholder,
  onWrite,
}: Bound<G, string> & {
  disabled?: boolean
  /** The values to offer instead of the schema's choices, such as the languages the network serves. */
  options?: readonly { value: string; label: ReactNode }[]
  placeholder?: string
  onWrite?: (value: string) => void
}) {
  const field = useField(group, path)
  const effectiveDisabled = field.disabled || disabled
  const meta = group.choiceLabels(path)
  const labels = meta?.names
  const choiceIcons = meta?.icons
  const hasIcons = options === undefined && choiceIcons !== undefined && Object.keys(choiceIcons).length > 0
  const game = useGameData(hasIcons)
  const atlas = game.data?.icons
  const renderChoice = (label: ReactNode, iconItem?: string) =>
    iconItem ? (
      <span className="inline-flex min-w-0 items-center gap-2">
        <GameIcon icons={atlas} item={iconItem} size={16} />
        <span className="truncate">{label}</span>
      </span>
    ) : (
      label
    )
  const offered =
    options ??
    (field.node.choices?.values ?? []).map((value) => {
      const iconItem = choiceIcons?.[value]
      const text = labels?.[value] ?? choice(value)
      return { value, label: renderChoice(text, iconItem) }
    })
  const held = textOf(group.read(path))
  const selected = offered.find((option) => option.value === held)
  const current = selected ? held : ""
  return (
    <Shell group={group} path={path} {...field} disabled={effectiveDisabled} width={width} className={className}>
      <Select
        value={current}
        disabled={effectiveDisabled || offered.length === 0}
        onValueChange={(next) => (onWrite ? onWrite(next) : group.write(path, next))}
      >
        <SelectTrigger id={field.id} aria-invalid={field.error !== undefined} className="w-full">
          <SelectValue placeholder={placeholder}>{selected?.label}</SelectValue>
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
  Omit<
    Parameters<typeof ChipCombobox>[0],
    "id" | "label" | "text" | "onText" | "onPending" | "values" | "disabled" | "invalid" | "onChange"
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

const WEEKDAYS = ["monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"] as const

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
          const value = day.toUpperCase()
          const on = chosen.includes(value)
          return (
            <Button
              key={value}
              type="button"
              variant="outline"
              className={cn(
                "relative px-0",
                on
                  ? inactive
                    ? "border-border bg-control font-medium text-muted-foreground hover:bg-control-hover hover:text-foreground after:absolute after:inset-x-1.5 after:bottom-1 after:h-0.5 after:rounded-full after:bg-muted-foreground/60"
                    : "border-input bg-control-hover font-medium text-foreground hover:bg-control-hover after:absolute after:inset-x-1.5 after:bottom-1 after:h-0.5 after:rounded-full after:bg-primary"
                  : "border-border bg-card font-normal text-muted-foreground hover:bg-control hover:text-foreground",
              )}
              aria-pressed={on}
              disabled={field.disabled}
              onClick={() =>
                group.write(
                  path,
                  on
                    ? chosen.filter((item) => item !== value)
                    : WEEKDAYS.map((d) => d.toUpperCase()).filter((c) => c === value || chosen.includes(c)),
                )
              }
            >
              {t("steward.form.weekday", { day })}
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
  label,
  sibling,
  action,
  onWrite,
  disabled = false,
  width = "lg",
  className,
}: Bound<G, string | string[]> & {
  label?: string
  sibling?: string
  action?: ReactNode
  onWrite?: (value: string | string[]) => void
  disabled?: boolean
}) {
  const field = useField(group, path)
  const shownLabel = label ?? field.node.label
  const effectiveDisabled = field.disabled || disabled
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
      label={shownLabel}
      values={values}
      disabled={effectiveDisabled}
      invalid={field.error !== undefined}
      onChange={(picked) => commit(picked)}
    />
  ) : (
    <Input
      id={field.id}
      value={textOf(held)}
      disabled={effectiveDisabled}
      autoComplete="off"
      spellCheck={false}
      aria-invalid={field.error !== undefined}
      onChange={(event) => commit(event.target.value)}
    />
  )
  if (reference === undefined) {
    return (
      <Shell
        group={group}
        path={path}
        {...field}
        label={shownLabel}
        disabled={effectiveDisabled}
        width={multi ? "full" : width}
        className={className}
      >
        {typed}
      </Shell>
    )
  }
  const dot = path.lastIndexOf(".")
  const resolvedSibling =
    sibling ??
    (reference.dependsOn
      ? textOf(group.read(dot >= 0 ? `${path.slice(0, dot)}.${reference.dependsOn}` : reference.dependsOn))
      : undefined)
  return (
    <Shell
      group={group}
      path={path}
      {...field}
      label={shownLabel}
      disabled={effectiveDisabled}
      width={multi ? "full" : width}
      className={className}
    >
      <ReferencePicker
        id={field.id}
        label={shownLabel}
        reference={reference}
        values={values}
        multi={multi}
        sibling={resolvedSibling}
        service={group.group.service}
        action={action}
        disabled={effectiveDisabled}
        typed={typed}
        onChange={(picked) => commit(multi ? picked : (picked[0] ?? ""))}
      />
    </Shell>
  )
}
