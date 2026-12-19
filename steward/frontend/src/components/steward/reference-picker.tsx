import { CaretDownIcon, InfoIcon, PlusIcon, PuzzlePieceIcon, XIcon } from "@/components/ui/icons"
import { TERM_ICON } from "@/components/steward/term-icons"
import type { Icon } from "@/components/ui/icons"
import { type ReactNode, createContext, use, useMemo, useRef, useState } from "react"

import type { ConfigReference, GameData, GameIcons, GuildRoleList } from "@/lib/api"
import {
  type Choice,
  type Choices,
  type ResolvedGameReference,
  choiceFor,
  gameChoices,
  guildChoices,
  guildRoleChoices,
  isGameReference,
  registryOf,
  resolveGameReference,
  worldChoices,
} from "@/lib/references"
import { useGameData, useGuildChannels, useGuildRoles } from "@/lib/queries"
import { GameIcon } from "@/components/steward/game-icon"
import {
  InspectFocusScope,
  NamespaceBadge,
  ReferenceInspectTrigger,
  ReferenceMark,
} from "@/components/steward/game-reference"
import { DiscordUserChip, DiscordUserMark, PickerOptions } from "@/components/steward/reference-picker-options"
import { Skeleton, SkeletonText } from "@/components/steward/query-state"
import { Button } from "@/components/ui/button"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
} from "@/components/ui/responsive-dialog"
import { cn } from "@/lib/utils"
import { Hint, TONES } from "@/components/steward/status"
import { t } from "@/lib/texts"
import { useWorldRoles } from "@/lib/world-roles"

const GENERIC: Record<string, Icon> = {
  statistic: TERM_ICON.statistic,
  advancement: TERM_ICON.advancement,
  block: PuzzlePieceIcon,
}

/** The service whose settings are open, so that a world or game registry is scoped to that server. */
export const SettingsService = createContext<string | undefined>(undefined)

/** The expected Minecraft version of the active settings service, when known from service metadata. */
export const SettingsVersion = createContext<string | undefined>(undefined)

export function useChoices(
  reference: ConfigReference,
  sibling: string | undefined,
  serviceOverride?: string,
  expectedVersionOverride?: string,
): {
  choices: Choices
  icons?: GameIcons
  game?: GameData
  service?: string
  expectedVersion?: string
  pending: boolean
  catalogue?: GuildRoleList
} {
  const kind = reference.to
  const isDiscordChannel = kind === "DISCORD_CHANNEL" || kind === "DISCORD_TEXT_CHANNEL" || kind === "DISCORD_CATEGORY"
  const isDiscordRole = kind === "DISCORD_ROLE" || kind === "DISCORD_ROLE_NAME"
  const game = useGameData(isGameReference(reference))
  const channels = useGuildChannels(isDiscordChannel)
  const roles = useGuildRoles(isDiscordRole)
  const contextService = use(SettingsService)
  const contextVersion = use(SettingsVersion)
  const service = serviceOverride ?? contextService
  const expectedVersion = expectedVersionOverride ?? contextVersion
  const worldRoles = useWorldRoles()
  const choices = useMemo(() => {
    if (isDiscordChannel) return guildChoices(channels.data, kind)
    if (isDiscordRole) return guildRoleChoices(roles.data, kind === "DISCORD_ROLE_NAME")
    if (kind === "DISCORD_USER") return { choices: [], tags: [], tree: false }
    if (kind === "WORLD") return worldChoices(game.data, service, worldRoles)
    return gameChoices(
      game.data,
      registryOf(reference, game.data, sibling, service, expectedVersion),
      reference.except,
      service,
      expectedVersion,
    )
  }, [
    isDiscordChannel,
    isDiscordRole,
    kind,
    reference,
    sibling,
    service,
    expectedVersion,
    worldRoles,
    game.data,
    channels.data,
    roles.data,
  ])
  const pending = isDiscordChannel
    ? channels.isPending
    : isDiscordRole
      ? roles.isPending
      : kind === "DISCORD_USER"
        ? false
        : game.isPending
  return {
    choices,
    icons: game.data?.icons,
    game: game.data,
    service,
    expectedVersion,
    pending,
    catalogue: roles.data,
  }
}

export function Mark({
  choice,
  icons,
  registry,
  size = 24,
}: {
  choice: Choice
  icons: GameIcons | undefined
  registry: string | undefined
  size?: number
}) {
  if (choice.channel === "voice")
    return <TERM_ICON.voiceChannel aria-hidden className="size-3 shrink-0 text-muted-foreground" />
  if (choice.channel === "text")
    return <TERM_ICON.textChannel aria-hidden className="size-3 shrink-0 text-muted-foreground" />
  if (choice.icon !== undefined && icons !== undefined) return <GameIcon icons={icons} item={choice.icon} size={size} />
  // A value of a registry without its own icon, or before the icons load, draws the registry's generic mark.
  if (registry !== undefined) {
    const Generic = GENERIC[registry] ?? TERM_ICON.item
    return (
      <span aria-hidden className="flex shrink-0 items-center justify-center" style={{ width: size, height: size }}>
        <Generic className="size-3 text-muted-foreground" />
      </span>
    )
  }
  // A value with neither a drawable icon nor a registry draws no mark rather than an empty square.
  return null
}

function GameChip({
  resolved,
  icons,
  onRemove,
  disabled,
}: {
  resolved: ResolvedGameReference
  icons: GameIcons | undefined
  onRemove?: () => void
  disabled: boolean
}) {
  const unknown = resolved.status === "unknown"
  return (
    <span
      className={cn(
        "inline-flex max-w-full min-w-0 items-center gap-1 rounded-md border py-0.5 pr-1 pl-1.5 text-body",
        unknown ? cn("border-border bg-card", TONES.warn) : "border-border bg-control",
      )}
    >
      <ReferenceInspectTrigger
        resolved={resolved}
        icons={icons}
        trigger={
          <button
            type="button"
            aria-label={t("steward.settings.details-for", { name: resolved.label || resolved.raw })}
            className="inline-flex min-w-0 items-center gap-1.5 rounded-sm text-left outline-none pointer-coarse:min-h-control focus-visible:ring-2 focus-visible:ring-ring"
          >
            <ReferenceMark resolved={resolved} icons={icons} size={20} />
            <span className={cn("truncate", unknown && "font-mono text-caption")}>{resolved.label}</span>
            <NamespaceBadge namespace={resolved.namespace} />
            {unknown && resolved.warning ? <span className="sr-only">{resolved.warning}</span> : null}
          </button>
        }
      />
      {onRemove ? (
        <button
          type="button"
          disabled={disabled}
          aria-label={t("steward.form.remove-named", { name: resolved.label || resolved.raw })}
          className="inline-flex shrink-0 items-center justify-center rounded-sm p-0.5 text-muted-foreground outline-none pointer-coarse:min-h-control pointer-coarse:min-w-control hover:bg-control-hover hover:text-foreground disabled:pointer-events-none focus-visible:ring-2 focus-visible:ring-ring"
          onClick={onRemove}
        >
          <XIcon aria-hidden className="size-3" />
        </button>
      ) : null}
    </span>
  )
}

export function Chip({
  value,
  choice,
  icons,
  registry,
  onRemove,
  disabled,
}: {
  value: string
  choice: Choice | undefined
  icons: GameIcons | undefined
  registry: string | undefined
  onRemove?: () => void
  disabled: boolean
}) {
  return (
    <Hint tip={value}>
      <span
        className={cn(
          "inline-flex max-w-full min-w-0 items-center gap-1.5 rounded-md border py-0.5 pr-1 pl-1.5 text-body",
          choice ? "border-border bg-control" : cn("border-border bg-card", TONES.warn),
        )}
      >
        {choice ? (
          <Mark choice={choice} icons={icons} registry={registry} size={20} />
        ) : (
          <TERM_ICON.warning aria-hidden className="size-3 shrink-0" />
        )}
        <span className={cn("truncate", !choice && "font-mono text-caption")}>{choice?.name ?? value}</span>
        {onRemove ? (
          <button
            type="button"
            disabled={disabled}
            aria-label={t("steward.form.remove-named", { name: choice?.name ?? value })}
            className="inline-flex shrink-0 items-center justify-center rounded-sm p-0.5 text-muted-foreground outline-none pointer-coarse:min-h-control pointer-coarse:min-w-control hover:bg-control-hover hover:text-foreground disabled:pointer-events-none focus-visible:ring-2 focus-visible:ring-ring"
            onClick={onRemove}
          >
            <XIcon aria-hidden className="size-3" />
          </button>
        ) : null}
      </span>
    </Hint>
  )
}

export function ReferenceValues({
  reference,
  values,
  sibling,
  service: serviceOverride,
}: {
  reference: ConfigReference
  values: string[]
  sibling?: string
  service?: string
}) {
  const { choices, icons, game, service, expectedVersion, pending } = useChoices(reference, sibling, serviceOverride)
  if (pending) return <SkeletonText width="short" />
  const isGameRef = isGameReference(reference) && reference.to !== "WORLD"
  if (isGameRef) {
    return (
      <InspectFocusScope>
        <span className="flex flex-wrap gap-1">
          {values.map((value, index) => {
            const resolved = resolveGameReference({
              reference,
              value,
              game,
              service,
              expectedVersion,
              sibling,
              mode: "typed",
            })
            return <GameChip key={`${value}-${index}`} resolved={resolved} icons={icons} disabled />
          })}
        </span>
      </InspectFocusScope>
    )
  }
  if (reference.to === "DISCORD_USER") {
    return (
      <span className="flex flex-wrap gap-1">
        {values.map((value, index) => (
          <DiscordUserChip key={`${value}-${index}`} value={value} disabled />
        ))}
      </span>
    )
  }
  /** When nothing is listed at all, the values are not marked unknown. */
  const listed = choices.choices.length > 0
  return (
    <span className="flex flex-wrap gap-1">
      {values.map((value, index) => {
        const choice = choiceFor(choices.choices, value)
        return listed ? (
          <Chip
            key={`${value}-${index}`}
            value={value}
            choice={choice}
            icons={icons}
            registry={choices.registry}
            disabled
          />
        ) : (
          <span key={`${value}-${index}`} className="font-mono text-caption">
            {value}
          </span>
        )
      })}
    </span>
  )
}

export function ReferenceMarks({
  reference,
  values,
  sibling,
  service: serviceOverride,
  max = 3,
  named = false,
}: {
  reference: ConfigReference
  values: string[]
  sibling?: string
  service?: string
  max?: number
  named?: boolean
}) {
  const { choices, icons, game, service, expectedVersion, pending } = useChoices(reference, sibling, serviceOverride)
  if (pending) return <Skeleton className="size-5" />
  const shown = values.slice(0, max)
  const isGameRef = isGameReference(reference) && reference.to !== "WORLD"
  if (isGameRef) {
    return (
      <InspectFocusScope>
        <span className="inline-flex min-w-0 flex-wrap items-center gap-1">
          {shown.map((value, index) => {
            const resolved = resolveGameReference({
              reference,
              value,
              game,
              service,
              expectedVersion,
              sibling,
              mode: "typed",
            })
            const unknown = resolved.status === "unknown"
            return (
              <ReferenceInspectTrigger
                key={`${value}-${index}`}
                resolved={resolved}
                icons={icons}
                trigger={
                  <button
                    type="button"
                    aria-label={t("steward.settings.details-for", { name: resolved.label || resolved.raw })}
                    className={cn(
                      "inline-flex min-w-0 items-center gap-1 rounded-sm text-left outline-none focus-visible:ring-2 focus-visible:ring-ring",
                      unknown && "text-warning",
                    )}
                  >
                    <ReferenceMark resolved={resolved} icons={icons} size={20} />
                    {named ? (
                      <span className={cn("truncate text-caption", unknown && "font-mono")}>{resolved.label}</span>
                    ) : null}
                    {named ? <NamespaceBadge namespace={resolved.namespace} /> : null}
                    {unknown && resolved.warning ? <span className="sr-only">{resolved.warning}</span> : null}
                  </button>
                }
              />
            )
          })}
          {values.length > max ? (
            <span className="shrink-0 text-caption tabular-nums text-muted-foreground">+{values.length - max}</span>
          ) : null}
        </span>
      </InspectFocusScope>
    )
  }
  if (reference.to === "DISCORD_USER") {
    return (
      <span className="inline-flex min-w-0 items-center gap-1">
        {shown.map((value, index) => (
          <DiscordUserMark key={`${value}-${index}`} value={value} named={named} />
        ))}
        {values.length > max ? (
          <span className="shrink-0 text-caption tabular-nums text-muted-foreground">+{values.length - max}</span>
        ) : null}
      </span>
    )
  }
  return (
    <span className="inline-flex min-w-0 items-center gap-1">
      {shown.map((value, index) => {
        const choice = choiceFor(choices.choices, value)
        const name = choice?.name ?? value
        if (choices.choices.length > 0 && !choice) {
          return named ? (
            <span key={`${value}-${index}`} className="inline-flex min-w-0 items-center gap-1">
              <TERM_ICON.warning aria-hidden className="size-3 shrink-0 text-warning" />
              <span className="truncate text-caption">{value}</span>
            </span>
          ) : (
            <TERM_ICON.warning key={`${value}-${index}`} aria-label={value} className="size-3 shrink-0 text-warning" />
          )
        }
        return icons && choice?.icon ? (
          named ? (
            <span key={`${value}-${index}`} className="inline-flex min-w-0 items-center gap-1">
              <GameIcon icons={icons} item={choice.icon} size={20} />
              <span className="truncate text-caption">{name}</span>
            </span>
          ) : (
            <Hint key={`${value}-${index}`} tip={name}>
              <span className="flex shrink-0">
                <GameIcon icons={icons} item={choice.icon} size={20} />
              </span>
            </Hint>
          )
        ) : (
          <span key={`${value}-${index}`} className="truncate text-caption">
            {name}
          </span>
        )
      })}
      {values.length > max ? (
        <span className="shrink-0 text-caption tabular-nums text-muted-foreground">+{values.length - max}</span>
      ) : null}
    </span>
  )
}

const PickerClose = createContext<() => void>(() => {})

/** Answers what closes the picker an action sits in. */
export function useClosePicker(): () => void {
  return use(PickerClose)
}

/**
 * A list holds chips and adds values with the same picker. A value that nothing lists stays, marked, and is never replaced.
 *
 * `face` replaces what a single value's button shows, and `className` styles that button. `action` sits beside the
 * search, and closes the picker through `useClosePicker`.
 */
export function ReferencePicker({
  id,
  label,
  reference,
  values,
  multi,
  sibling,
  service: serviceOverride,
  disabled,
  typed,
  face,
  className,
  action,
  compact = false,
  triggerRef: externalTriggerRef,
  onChange,
}: {
  id: string
  label: string
  reference: ConfigReference
  values: string[]
  multi: boolean
  sibling?: string
  service?: string
  disabled: boolean
  typed: ReactNode
  face?: ReactNode
  className?: string
  action?: ReactNode
  /** Keeps the unavailable-catalogue notice inside an inline info tooltip for toolbar pickers. */
  compact?: boolean
  triggerRef?: React.RefObject<HTMLButtonElement | null>
  onChange: (values: string[]) => void
}) {
  const { choices, icons, game, service, expectedVersion, pending, catalogue } = useChoices(
    reference,
    sibling,
    serviceOverride,
  )
  const [open, setOpen] = useState(false)
  const localTriggerRef = useRef<HTMLButtonElement>(null)
  const triggerRef = externalTriggerRef ?? localTriggerRef
  const isRole = reference.to === "DISCORD_ROLE"
  const isRoleName = reference.to === "DISCORD_ROLE_NAME"
  const isGameRef = isGameReference(reference) && reference.to !== "WORLD"

  const closeAndReturnFocus = () => {
    setOpen(false)
    queueMicrotask(() => triggerRef.current?.focus())
  }

  if (pending && isRoleName) return typed
  if (pending) return <Skeleton className={multi ? "h-8 w-24" : "h-8 w-full"} />

  if (!isRole && choices.unavailable !== undefined && choices.choices.length === 0) {
    if (compact) {
      return (
        <div className="flex min-w-0 items-center gap-1.5">
          {typed}
          {action}
          <Hint tip={choices.unavailable}>
            <span
              tabIndex={0}
              aria-label={choices.unavailable}
              className="inline-flex shrink-0 items-center rounded-sm text-muted-foreground hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
            >
              <InfoIcon className="size-3" aria-hidden />
            </span>
          </Hint>
        </div>
      )
    }
    return (
      <div className="flex flex-col gap-1.5">
        {action === undefined ? (
          typed
        ) : (
          <div className="flex min-w-0 items-center gap-1.5">
            {typed}
            {action}
          </div>
        )}
        <p className="text-caption text-muted-foreground">{choices.unavailable}</p>
      </div>
    )
  }

  const known = (value: string) =>
    isRole ? choices.choices.find((choice) => choice.id === value.trim()) : choiceFor(choices.choices, value)
  const pick = (choice: Choice) => {
    if (!multi) {
      onChange([choice.id])
      closeAndReturnFocus()
      return
    }
    const at = values.findIndex((value) => (known(value)?.id ?? value) === choice.id)
    onChange(at >= 0 ? values.filter((_, index) => index !== at) : [...values, choice.id])
  }

  const isSnowflakeRef =
    reference.to === "DISCORD_CHANNEL" ||
    reference.to === "DISCORD_TEXT_CHANNEL" ||
    reference.to === "DISCORD_CATEGORY" ||
    reference.to === "DISCORD_USER"
  const sheet = (
    <ResponsiveDialog
      open={open}
      onOpenChange={(next) => {
        setOpen(next)
        if (!next) queueMicrotask(() => triggerRef.current?.focus())
      }}
    >
      <ResponsiveDialogContent
        className="sm:max-w-lg"
        onCloseAutoFocus={(event) => {
          if (triggerRef.current) {
            event.preventDefault()
            triggerRef.current.focus()
          }
        }}
        onEscapeKeyDown={(event) => {
          if (event.defaultPrevented) return
          event.preventDefault()
          closeAndReturnFocus()
        }}
        onKeyDown={(event) => {
          if (event.key === "Escape" && !event.defaultPrevented) {
            event.preventDefault()
            closeAndReturnFocus()
          }
        }}
      >
        <ResponsiveDialogHeader>
          <ResponsiveDialogTitle>{label}</ResponsiveDialogTitle>
        </ResponsiveDialogHeader>
        <PickerOptions
          label={label}
          reference={reference}
          sibling={sibling}
          service={service}
          expectedVersion={expectedVersion}
          game={game}
          choices={choices}
          icons={icons}
          selected={new Set(values.map((value) => known(value)?.id ?? value))}
          multi={multi}
          clearable={!multi && reference.optional && values.some((value) => value !== "")}
          hideInlineId={isSnowflakeRef}
          action={action === undefined ? undefined : <PickerClose value={closeAndReturnFocus}>{action}</PickerClose>}
          onPick={pick}
          onAddAll={(ids) => onChange([...values, ...ids.filter((candidate) => !values.includes(candidate))])}
          onClear={() => {
            onChange([])
            closeAndReturnFocus()
          }}
        />
      </ResponsiveDialogContent>
    </ResponsiveDialog>
  )

  if (multi) {
    return (
      <InspectFocusScope>
        <div className="flex flex-wrap items-center gap-1.5">
          {isRoleName ? (
            <div className="w-full">{typed}</div>
          ) : isGameRef ? (
            values.map((value, index) => (
              <GameChip
                key={`${value}-${index}`}
                resolved={resolveGameReference({
                  reference,
                  value,
                  game,
                  service,
                  expectedVersion,
                  sibling,
                  mode: "typed",
                })}
                icons={icons}
                disabled={disabled}
                onRemove={() => onChange(values.filter((_, at) => at !== index))}
              />
            ))
          ) : reference.to === "DISCORD_USER" ? (
            values.map((value, index) => (
              <DiscordUserChip
                key={`${value}-${index}`}
                value={value}
                disabled={disabled}
                onRemove={() => onChange(values.filter((_, at) => at !== index))}
              />
            ))
          ) : (
            values.map((value, index) => (
              <Chip
                key={`${value}-${index}`}
                value={value}
                choice={known(value)}
                icons={icons}
                registry={choices.registry}
                disabled={disabled}
                onRemove={() => onChange(values.filter((_, at) => at !== index))}
              />
            ))
          )}
          <Button
            ref={triggerRef}
            id={isRoleName ? undefined : id}
            type="button"
            variant="outline"
            disabled={disabled}
            aria-label={t("steward.settings.add-to", { what: label })}
            onClick={() => setOpen(true)}
          >
            <PlusIcon aria-hidden />
            {t("steward.settings.add-to", { what: label })}
          </Button>
          {sheet}
        </div>
      </InspectFocusScope>
    )
  }

  const value = values[0] ?? ""
  const choice = value === "" ? undefined : known(value)
  const resolved =
    isGameRef && value !== ""
      ? resolveGameReference({ reference, value, game, service, expectedVersion, sibling, mode: "typed" })
      : undefined
  // Discord users can be entered by raw ID alongside search, and the bot can create roles by name.
  if (reference.to === "DISCORD_USER" || isRoleName) {
    const pickLabel = t("steward.settings.search-in", { what: label })
    return (
      <div className="flex min-w-0 items-center gap-1.5">
        <div className="min-w-0 flex-1">{typed}</div>
        {reference.to === "DISCORD_USER" || choices.choices.length > 0 ? (
          <Hint tip={pickLabel}>
            <Button
              ref={triggerRef}
              type="button"
              variant="outline"
              size="icon"
              disabled={disabled}
              aria-label={pickLabel}
              className="shrink-0"
              onClick={() => setOpen(true)}
            >
              <CaretDownIcon aria-hidden />
            </Button>
          </Hint>
        ) : null}
        {sheet}
      </div>
    )
  }
  const roleUnavailable =
    !isRole || value === "" || choice
      ? undefined
      : !/^[0-9]{17,20}$/.test(value.trim())
        ? t("steward.settings-kit.discord-role-pick-again")
        : catalogue?.available
          ? catalogue.entries.some((entry) => entry.id === value.trim())
            ? t("steward.settings-kit.discord-role-unassignable")
            : t("steward.settings-kit.discord-role-missing")
          : undefined
  const roleName = isRole ? (catalogue?.entries.find((entry) => entry.id === value.trim())?.name ?? value) : value
  const emptyText = t("steward.settings.choose-what", { what: label })
  const trigger = (
    <Button
      ref={triggerRef}
      id={id}
      type="button"
      variant="outline"
      disabled={disabled || (isRole && choices.choices.length === 0)}
      className={cn("h-8 w-full min-w-0 justify-start gap-2 py-0 font-normal", className)}
      onClick={() => setOpen(true)}
    >
      {face ??
        (value === "" ? (
          <span className="truncate text-muted-foreground">{emptyText}</span>
        ) : resolved ? (
          resolved.status === "unknown" ? (
            <span className="flex min-w-0 flex-1 items-center gap-1.5 text-warning">
              <TERM_ICON.warning aria-hidden className="size-3 shrink-0" />
              <span className="truncate font-mono text-caption">{resolved.raw}</span>
              <NamespaceBadge namespace={resolved.namespace} />
              {resolved.warning ? <span className="sr-only">{resolved.warning}</span> : null}
            </span>
          ) : (
            <>
              <ReferenceMark resolved={resolved} icons={icons} size={24} />
              <span className="truncate">{resolved.label}</span>
              <NamespaceBadge namespace={resolved.namespace} />
            </>
          )
        ) : choice ? (
          <>
            <Mark choice={choice} icons={icons} registry={choices.registry} />
            <span className="truncate">{choice.name}</span>
            {compact || isSnowflakeRef || isRole || choice.id === choice.name ? null : (
              <span className="ml-auto truncate font-mono text-caption text-muted-foreground max-xl:hidden">
                {choice.id}
              </span>
            )}
          </>
        ) : (
          <span className="flex min-w-0 items-center gap-1.5 text-warning">
            <TERM_ICON.warning aria-hidden className="size-3 shrink-0" />
            <span className="truncate font-mono text-caption">{roleName}</span>
          </span>
        ))}
      {face === undefined ? <CaretDownIcon aria-hidden className="ml-auto shrink-0 text-muted-foreground" /> : null}
    </Button>
  )
  return (
    <>
      {resolved && face === undefined && !compact ? (
        <div className="flex min-w-0 items-center gap-1">
          <div className="min-w-0 flex-1">{trigger}</div>
          <ReferenceInspectTrigger resolved={resolved} icons={icons} className="size-8 rounded-md" />
        </div>
      ) : (isSnowflakeRef || isRole) && choice ? (
        <Hint tip={choice.id}>{trigger}</Hint>
      ) : (
        trigger
      )}
      {roleUnavailable ? <p className="mt-1 text-caption text-warning">{roleUnavailable}</p> : null}
      {sheet}
    </>
  )
}
