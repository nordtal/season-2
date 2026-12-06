import { CaretDownIcon, CheckIcon, InfoIcon, PlusIcon, XIcon } from "@/components/ui/icons"
import { TERM_ICON } from "@/components/steward/term-icons"
import type { Icon } from "@/components/ui/icons"
import { type ReactNode, createContext, use, useMemo, useRef, useState } from "react"

import type { ConfigReference, GameIcons, GuildRoleList } from "@/lib/api"
import {
  type Choice,
  type Choices,
  choiceFor,
  gameChoices,
  guildChoices,
  guildRoleChoices,
  isGameReference,
  matching,
  namespacesOf,
  peopleChoices,
  registryOf,
  worldChoices,
} from "@/lib/references"
import { useGameData, useGuildChannels, useGuildRoles, usePeople } from "@/lib/queries"
import { GameIcon } from "@/components/steward/game-icon"
import { Skeleton, SkeletonText } from "@/components/steward/query-state"
import { Button } from "@/components/ui/button"
import { FilterBar, SearchField } from "@/components/steward/filter-bar"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
} from "@/components/ui/responsive-dialog"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { cn } from "@/lib/utils"
import { Hint, TONES } from "@/components/steward/status"
import { t } from "@/lib/texts"
import { useWorldRoles } from "@/lib/world-roles"

/** How many rows a search draws at once. The rest wait for a narrower search. */
const SHOWN = 200

/** Radix refuses "" as an item value. */
const ALL = "*"

const GENERIC: Record<string, Icon> = {
  statistic: TERM_ICON.statistic,
  advancement: TERM_ICON.advancement,
}

/** The service whose settings are open, so that a world is picked from that server's own worlds. */
export const SettingsService = createContext<string | undefined>(undefined)

export function useChoices(
  reference: ConfigReference,
  sibling: string | undefined,
): { choices: Choices; icons?: GameIcons; pending: boolean; catalogue?: GuildRoleList } {
  const kind = reference.to
  const isDiscordChannel = kind === "DISCORD_CHANNEL" || kind === "DISCORD_TEXT_CHANNEL" || kind === "DISCORD_CATEGORY"
  const isDiscordRole = kind === "DISCORD_ROLE" || kind === "DISCORD_ROLE_NAME"
  const game = useGameData(isGameReference(reference))
  const channels = useGuildChannels(isDiscordChannel)
  const roles = useGuildRoles(isDiscordRole)
  const people = usePeople(kind === "DISCORD_USER")
  const service = use(SettingsService)
  const worldRoles = useWorldRoles()
  const choices = useMemo(() => {
    if (isDiscordChannel) return guildChoices(channels.data, kind)
    if (isDiscordRole) return guildRoleChoices(roles.data, kind === "DISCORD_ROLE_NAME")
    if (kind === "DISCORD_USER") return peopleChoices(people.data)
    if (kind === "WORLD") return worldChoices(game.data, service, worldRoles)
    return gameChoices(game.data, registryOf(reference, game.data, sibling), reference.except)
  }, [
    isDiscordChannel,
    isDiscordRole,
    kind,
    reference,
    sibling,
    service,
    worldRoles,
    game.data,
    channels.data,
    roles.data,
    people.data,
  ])
  const asked = isDiscordChannel ? channels : isDiscordRole ? roles : kind === "DISCORD_USER" ? people : game
  return { choices, icons: game.data?.icons, pending: asked.isPending, catalogue: roles.data }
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
    return <TERM_ICON.voiceChannel aria-hidden className="size-4 shrink-0 text-muted-foreground" />
  if (choice.channel === "text")
    return <TERM_ICON.textChannel aria-hidden className="size-4 shrink-0 text-muted-foreground" />
  if (choice.icon !== undefined && icons !== undefined) return <GameIcon icons={icons} item={choice.icon} size={size} />
  // A value of a registry without its own icon, or before the icons load, draws the registry's generic mark.
  if (registry !== undefined) {
    const Generic = GENERIC[registry] ?? TERM_ICON.item
    return (
      <span aria-hidden className="flex shrink-0 items-center justify-center" style={{ width: size, height: size }}>
        <Generic className="size-7/10 text-muted-foreground" />
      </span>
    )
  }
  // A value with neither a drawable icon nor a registry draws no mark rather than an empty square.
  return null
}

function Chip({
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
          "inline-flex max-w-full min-w-0 items-center gap-1.5 rounded-md border py-0.5 pr-1 pl-1.5 text-sm",
          choice ? "border-border bg-control" : cn("border-border bg-card", TONES.warn),
        )}
      >
        {choice ? (
          <Mark choice={choice} icons={icons} registry={registry} size={20} />
        ) : (
          <TERM_ICON.warning aria-hidden className="size-4 shrink-0" />
        )}
        <span className={cn("truncate", !choice && "font-mono text-xs")}>{choice?.name ?? value}</span>
        {onRemove ? (
          <button
            type="button"
            disabled={disabled}
            aria-label={t("steward.form.remove-named", { name: choice?.name ?? value })}
            className="rounded-sm p-0.5 text-muted-foreground hover:bg-control-hover hover:text-foreground disabled:pointer-events-none"
            onClick={onRemove}
          >
            <XIcon aria-hidden className="size-3.5" />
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
}: {
  reference: ConfigReference
  values: string[]
  sibling?: string
}) {
  const { choices, icons, pending } = useChoices(reference, sibling)
  if (pending) return <SkeletonText width="short" />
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
          <span key={`${value}-${index}`} className="font-mono text-xs">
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
  max = 3,
  named = false,
}: {
  reference: ConfigReference
  values: string[]
  sibling?: string
  max?: number
  named?: boolean
}) {
  const { choices, icons, pending } = useChoices(reference, sibling)
  if (pending) return <Skeleton className="size-5" />
  const shown = values.slice(0, max)
  return (
    <span className="inline-flex min-w-0 items-center gap-1">
      {shown.map((value, index) => {
        const choice = choiceFor(choices.choices, value)
        const name = choice?.name ?? value
        if (choices.choices.length > 0 && !choice) {
          return named ? (
            <span key={`${value}-${index}`} className="inline-flex min-w-0 items-center gap-1">
              <TERM_ICON.warning aria-hidden className="size-4 shrink-0 text-warning" />
              <span className="truncate text-xs">{value}</span>
            </span>
          ) : (
            <TERM_ICON.warning key={`${value}-${index}`} aria-label={value} className="size-5 shrink-0 text-warning" />
          )
        }
        return icons && choice?.icon ? (
          named ? (
            <span key={`${value}-${index}`} className="inline-flex min-w-0 items-center gap-1">
              <GameIcon icons={icons} item={choice.icon} size={20} />
              <span className="truncate text-xs">{name}</span>
            </span>
          ) : (
            <Hint key={`${value}-${index}`} tip={name}>
              <span className="flex shrink-0">
                <GameIcon icons={icons} item={choice.icon} size={20} />
              </span>
            </Hint>
          )
        ) : (
          <span key={`${value}-${index}`} className="truncate text-xs">
            {name}
          </span>
        )
      })}
      {values.length > max ? (
        <span className="shrink-0 text-xs tabular-nums text-muted-foreground">+{values.length - max}</span>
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
  disabled,
  typed,
  face,
  className,
  action,
  compact = false,
  onChange,
}: {
  id: string
  label: string
  reference: ConfigReference
  values: string[]
  multi: boolean
  sibling?: string
  disabled: boolean
  typed: ReactNode
  face?: ReactNode
  className?: string
  action?: ReactNode
  /** Keeps the unavailable-catalogue notice inside an inline info tooltip for toolbar pickers. */
  compact?: boolean
  onChange: (values: string[]) => void
}) {
  const { choices, icons, pending, catalogue } = useChoices(reference, sibling)
  const [open, setOpen] = useState(false)
  const isRole = reference.to === "DISCORD_ROLE"
  const isRoleName = reference.to === "DISCORD_ROLE_NAME"

  if (pending && isRoleName) return typed
  if (pending) return <Skeleton className={multi ? "h-8 w-24" : "h-9 w-full"} />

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
              <InfoIcon className="size-3.5" aria-hidden />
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
        <p className="text-xs text-muted-foreground">{choices.unavailable}</p>
      </div>
    )
  }

  const known = (value: string) =>
    isRole ? choices.choices.find((choice) => choice.id === value.trim()) : choiceFor(choices.choices, value)
  const pick = (choice: Choice) => {
    if (!multi) {
      onChange([choice.id])
      setOpen(false)
      return
    }
    const at = values.findIndex((value) => known(value)?.id === choice.id)
    onChange(at >= 0 ? values.filter((_, index) => index !== at) : [...values, choice.id])
  }

  const isSnowflakeRef =
    reference.to === "DISCORD_CHANNEL" ||
    reference.to === "DISCORD_TEXT_CHANNEL" ||
    reference.to === "DISCORD_CATEGORY" ||
    reference.to === "DISCORD_USER"
  const sheet = (
    <ResponsiveDialog open={open} onOpenChange={setOpen}>
      <ResponsiveDialogContent
        className="sm:max-w-lg"
        onEscapeKeyDown={(event) => {
          event.preventDefault()
          setOpen(false)
        }}
        onKeyDown={(event) => {
          if (event.key === "Escape" && !event.defaultPrevented) {
            event.preventDefault()
            setOpen(false)
          }
        }}
      >
        <ResponsiveDialogHeader>
          <ResponsiveDialogTitle>{label}</ResponsiveDialogTitle>
        </ResponsiveDialogHeader>
        <Options
          label={label}
          choices={choices}
          icons={icons}
          selected={new Set(values.map((value) => known(value)?.id ?? value))}
          multi={multi}
          clearable={!multi && reference.optional && values.some((value) => value !== "")}
          hideInlineId={isSnowflakeRef}
          action={action === undefined ? undefined : <PickerClose value={() => setOpen(false)}>{action}</PickerClose>}
          onPick={pick}
          onAddAll={(ids) => onChange([...values, ...ids.filter((candidate) => !values.includes(candidate))])}
          onClear={() => {
            onChange([])
            setOpen(false)
          }}
        />
      </ResponsiveDialogContent>
    </ResponsiveDialog>
  )

  if (multi) {
    return (
      <div className="flex flex-wrap items-center gap-1.5">
        {isRoleName ? (
          <div className="w-full">{typed}</div>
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
          id={isRoleName ? undefined : id}
          type="button"
          variant="outline"
          size="sm"
          disabled={disabled}
          aria-label={t("steward.settings.add-to", { what: label })}
          onClick={() => setOpen(true)}
        >
          <PlusIcon aria-hidden />
          {t("steward.settings.add")}
        </Button>
        {sheet}
      </div>
    )
  }

  const value = values[0] ?? ""
  const choice = value === "" ? undefined : known(value)
  // The roster is capped at one page, and the bot can create roles by name.
  if (reference.to === "DISCORD_USER" || isRoleName) {
    const pickLabel = t("steward.settings.search-in", { what: label })
    return (
      <div className="flex min-w-0 items-center gap-1.5">
        <div className="min-w-0 flex-1">{typed}</div>
        {choices.choices.length > 0 ? (
          <Hint tip={pickLabel}>
            <Button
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
  const trigger = (
    <Button
      id={id}
      type="button"
      variant="outline"
      disabled={disabled || (isRole && choices.choices.length === 0)}
      className={cn("h-auto min-h-9 w-full min-w-0 justify-start gap-2 py-1 font-normal", className)}
      onClick={() => setOpen(true)}
    >
      {face ??
        (value === "" ? (
          <span className="text-muted-foreground">{t("steward.settings.none")}</span>
        ) : choice ? (
          <>
            <Mark choice={choice} icons={icons} registry={choices.registry} />
            <span className="truncate">{choice.name}</span>
            {compact || isSnowflakeRef || isRole || choice.id === choice.name ? null : (
              <span className="ml-auto truncate font-mono text-xs text-muted-foreground max-xl:hidden">
                {choice.id}
              </span>
            )}
          </>
        ) : (
          <span className="flex min-w-0 items-center gap-1.5 text-warning">
            <TERM_ICON.warning aria-hidden className="size-4 shrink-0" />
            <span className="truncate font-mono text-xs">{roleName}</span>
          </span>
        ))}
      {isRole ? <CaretDownIcon aria-hidden className="ml-auto shrink-0 text-muted-foreground" /> : null}
    </Button>
  )
  return (
    <>
      {(isSnowflakeRef || isRole) && choice ? <Hint tip={choice.id}>{trigger}</Hint> : trigger}
      {roleUnavailable ? <p className="mt-1 text-caption text-warning">{roleUnavailable}</p> : null}
      {sheet}
    </>
  )
}

function Options({
  label,
  choices,
  icons,
  selected,
  multi,
  clearable,
  hideInlineId = false,
  action,
  onPick,
  onAddAll,
  onClear,
}: {
  label: string
  choices: Choices
  icons: GameIcons | undefined
  selected: ReadonlySet<string>
  multi: boolean
  clearable: boolean
  hideInlineId?: boolean
  action?: ReactNode
  onPick: (choice: Choice) => void
  onAddAll: (ids: string[]) => void
  onClear: () => void
}) {
  const [query, setQuery] = useState("")
  const search = useRef<HTMLInputElement>(null)
  const list = useRef<HTMLDivElement>(null)
  const [namespace, setNamespace] = useState(ALL)
  const [tag, setTag] = useState(ALL)
  const namespaces = useMemo(() => namespacesOf(choices.choices), [choices.choices])

  const filtered = useMemo(() => {
    const members = tag === ALL ? null : new Set(choices.tags.find((candidate) => candidate.id === tag)?.values ?? [])
    const inScope = choices.choices.filter(
      (choice) =>
        (namespace === ALL || choice.id.startsWith(`${namespace}:`)) && (members === null || members.has(choice.id)),
    )
    return matching(inScope, query)
  }, [choices, namespace, tag, query])
  const asTree = choices.tree && query.trim() === "" && tag === ALL

  return (
    <div className="flex min-h-0 flex-1 flex-col gap-2">
      <FilterBar>
        <SearchField
          inputRef={search}
          value={query}
          onValueChange={setQuery}
          label={t("steward.settings.search-in", { what: label })}
          onKeyDown={(event) => {
            const first = options(list.current)[0]
            if (event.key === "ArrowDown" && first) {
              event.preventDefault()
              first.focus()
            } else if (event.key === "Enter" && !multi && filtered[0] !== undefined) {
              event.preventDefault()
              onPick(filtered[0])
            }
          }}
        />
        {action}
      </FilterBar>
      {/* A tag filters only where it adds a whole tag at once: a picker of one value leaves it out. */}
      {namespaces.length > 1 || (multi && choices.tags.length > 0) ? (
        <div className="flex flex-wrap items-center gap-1.5">
          {namespaces.length > 1
            ? [ALL, ...namespaces].map((name) => (
                <Button
                  key={name}
                  type="button"
                  size="xs"
                  variant={namespace === name ? "secondary" : "ghost"}
                  aria-pressed={namespace === name}
                  onClick={() => setNamespace(name)}
                >
                  {name === ALL ? t("steward.settings.all") : name}
                </Button>
              ))
            : null}
          {multi && choices.tags.length > 0 ? (
            <Select value={tag} onValueChange={setTag}>
              <SelectTrigger
                size="sm"
                aria-label={t("steward.settings.tag")}
                className="min-w-0 flex-1 font-mono text-xs"
              >
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                <SelectItem value={ALL}>{t("steward.settings.every-tag")}</SelectItem>
                {choices.tags.map((candidate) => (
                  <SelectItem key={candidate.id} value={candidate.id} className="font-mono text-xs">
                    #{candidate.id}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          ) : null}
          {multi && tag !== ALL && filtered.length > 0 ? (
            <Button
              type="button"
              size="xs"
              variant="outline"
              onClick={() => onAddAll(filtered.map((choice) => choice.id))}
            >
              <PlusIcon aria-hidden />
              {filtered.length}
            </Button>
          ) : null}
        </div>
      ) : null}
      <div
        ref={list}
        role="listbox"
        aria-label={label}
        aria-multiselectable={multi}
        onKeyDown={(event) => {
          if (event.key !== "ArrowDown" && event.key !== "ArrowUp") return
          const all = options(list.current)
          const at = all.findIndex((option) => option === document.activeElement)
          if (at < 0) return
          event.preventDefault()
          const next = all[at + (event.key === "ArrowDown" ? 1 : -1)]
          if (next) next.focus()
          else if (event.key === "ArrowUp") search.current?.focus()
        }}
        className="-mx-1 max-h-list min-h-0 flex-1 overflow-y-auto sm:max-h-96 in-data-[slot=drawer-content]:max-h-none"
      >
        {clearable ? (
          <button
            type="button"
            role="option"
            aria-selected={false}
            className="flex w-full items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm text-muted-foreground hover:bg-control"
            onClick={onClear}
          >
            {t("steward.settings.none")}
          </button>
        ) : null}
        {filtered.slice(0, SHOWN).map((choice) => {
          const on = selected.has(choice.id)
          const option = (
            <button
              key={choice.id}
              type="button"
              role="option"
              aria-selected={on}
              className={cn(
                "flex w-full min-w-0 items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm",
                on ? "bg-control-hover font-medium text-foreground" : "hover:bg-control",
              )}
              style={asTree && choice.depth ? { paddingLeft: `${0.5 + choice.depth * 1.25}rem` } : undefined}
              onClick={() => onPick(choice)}
            >
              <Mark choice={choice} icons={icons} registry={choices.registry} />
              <span className="flex min-w-0 flex-1 flex-col">
                <span className="truncate">{choice.name}</span>
                {choice.description ? (
                  <span className="truncate text-xs text-muted-foreground">{choice.description}</span>
                ) : null}
              </span>
              {/* A game value reads by its name and description; a world or snowflake keeps its id off the row. */}
              {hideInlineId || choices.registry !== undefined || choice.id === choice.name ? null : (
                <span className="max-w-9/20 min-w-0 truncate font-mono text-xs text-muted-foreground max-sm:max-w-2/5">
                  {choice.id}
                </span>
              )}
              <CheckIcon aria-hidden className={cn("size-4 shrink-0", on ? "opacity-100" : "opacity-0")} />
            </button>
          )
          return hideInlineId ? (
            <Hint key={choice.id} tip={choice.id}>
              {option}
            </Hint>
          ) : (
            option
          )
        })}
        {filtered.length === 0 ? (
          <p className="px-2 py-3 text-center text-sm text-muted-foreground">{t("steward.settings.no-match")}</p>
        ) : null}
        {filtered.length > SHOWN ? (
          <p className="px-2 py-2 text-center text-xs text-muted-foreground">+{filtered.length - SHOWN}</p>
        ) : null}
      </div>
    </div>
  )
}

/** The options of a picker's list, in the order they show, which the arrow keys move through. */
function options(list: HTMLElement | null): HTMLButtonElement[] {
  return [...(list?.querySelectorAll<HTMLButtonElement>("button[role=option]") ?? [])]
}
