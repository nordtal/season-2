import { CheckIcon, InfoIcon, PlusIcon } from "@/components/ui/icons"
import { type ReactNode, useMemo, useRef, useState } from "react"

import { FilterBar, SearchField } from "@/components/steward/filter-bar"
import { NamespaceBadge, ReferenceDetailsBody } from "@/components/steward/game-reference"
import { Mark } from "@/components/steward/reference-picker"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import type { ConfigReference, GameData, GameIcons } from "@/lib/api"
import { type Choice, type Choices, matching, namespaceOf, namespacesOf, resolveGameReference } from "@/lib/references"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

/** How many rows a search draws at once. The rest wait for a narrower search. */
const SHOWN = 200

/** Radix refuses "" as an item value. */
const ALL = "*"
const CLEAR_ROW = "__clear__"

/** Searchable option list for both game reference pickers (ordered list with Select + Details) and non-game listboxes. */
export function PickerOptions({
  label,
  reference,
  sibling,
  service,
  expectedVersion,
  game,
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
  reference: ConfigReference
  sibling?: string
  service?: string
  expectedVersion?: string
  game?: GameData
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
  const gameList = useRef<HTMLOListElement>(null)
  const [namespace, setNamespace] = useState(ALL)
  const [tag, setTag] = useState(ALL)
  const [activeId, setActiveId] = useState<string | null>(null)
  const [detailId, setDetailId] = useState<string | null>(null)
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
  const isGamePicker = choices.registry !== undefined
  const visible = filtered.slice(0, SHOWN)
  const openDetailId = detailId !== null && visible.some((choice) => choice.id === detailId) ? detailId : null
  const activeRowId =
    activeId !== null && (activeId === CLEAR_ROW ? clearable : visible.some((choice) => choice.id === activeId))
      ? activeId
      : clearable
        ? CLEAR_ROW
        : (visible[0]?.id ?? null)

  const closeDetails = (id: string) => {
    setDetailId(null)
    queueMicrotask(() => {
      const button = gameList.current?.querySelector<HTMLButtonElement>(`[data-picker-details="${CSS.escape(id)}"]`)
      if (button) button.focus()
      else search.current?.focus()
    })
  }

  return (
    <div className="flex min-h-0 flex-1 flex-col gap-2">
      <FilterBar>
        <SearchField
          inputRef={search}
          value={query}
          onValueChange={(next) => {
            setQuery(next)
            setDetailId(null)
          }}
          label={t("steward.settings.search-in", { what: label })}
          onKeyDown={(event) => {
            const first = isGamePicker ? gameSelectButtons(gameList.current)[0] : options(list.current)[0]
            if (event.key === "ArrowDown" && first) {
              event.preventDefault()
              const id = first.dataset.pickerSelect
              if (id) setActiveId(id)
              first.focus()
            } else if (event.key === "Enter" && !multi && filtered[0] !== undefined && openDetailId === null) {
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
                  onClick={() => {
                    setNamespace(name)
                    setDetailId(null)
                  }}
                >
                  {name === ALL ? t("steward.settings.all") : name}
                </Button>
              ))
            : null}
          {multi && choices.tags.length > 0 ? (
            <Select
              value={tag}
              onValueChange={(next) => {
                setTag(next)
                setDetailId(null)
              }}
            >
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
      {isGamePicker ? (
        <ol
          ref={gameList}
          aria-label={label}
          onKeyDown={(event) => {
            if (openDetailId !== null) return
            if (event.key !== "ArrowDown" && event.key !== "ArrowUp") return
            const all = gameSelectButtons(gameList.current)
            const active = document.activeElement
            if (!(active instanceof HTMLButtonElement)) return
            const currentId = active.dataset.pickerSelect ?? active.dataset.pickerDetails
            if (!currentId) return
            const at = all.findIndex((button) => button.dataset.pickerSelect === currentId)
            if (at < 0) return
            event.preventDefault()
            const next = all[at + (event.key === "ArrowDown" ? 1 : -1)]
            if (next) {
              if (next.dataset.pickerSelect) setActiveId(next.dataset.pickerSelect)
              next.focus()
            } else if (event.key === "ArrowUp") {
              search.current?.focus()
            }
          }}
          className="-mx-1 max-h-list min-h-0 flex-1 overflow-y-auto sm:max-h-96 in-data-[slot=drawer-content]:max-h-none"
        >
          {clearable ? (
            <li className="flex min-w-0 items-center">
              <button
                type="button"
                data-picker-select={CLEAR_ROW}
                tabIndex={activeRowId === CLEAR_ROW ? 0 : -1}
                onFocus={() => setActiveId(CLEAR_ROW)}
                className="flex w-full items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm text-muted-foreground outline-none pointer-coarse:min-h-control hover:bg-control focus-visible:ring-2 focus-visible:ring-ring"
                onClick={onClear}
              >
                {t("steward.settings.clear-choice")}
              </button>
            </li>
          ) : null}
          {visible.map((choice) => {
            const on = selected.has(choice.id)
            const tabbable = activeRowId === choice.id
            const resolvedChoice = resolveGameReference({
              reference,
              value: choice.id,
              game,
              service,
              expectedVersion,
              sibling,
              mode: "typed",
            })
            const detailsOpen = openDetailId === choice.id
            const detailsLabel = t("steward.settings.details-for", { name: choice.name })
            return (
              <li key={choice.id} className="flex min-w-0 items-center gap-1">
                <button
                  type="button"
                  data-picker-select={choice.id}
                  aria-pressed={on}
                  tabIndex={tabbable ? 0 : -1}
                  onFocus={() => setActiveId(choice.id)}
                  className={cn(
                    "flex min-w-0 flex-1 items-center gap-2 rounded-md px-2 py-1.5 text-left text-sm outline-none pointer-coarse:min-h-control focus-visible:ring-2 focus-visible:ring-ring",
                    on ? "bg-control-hover font-medium text-foreground" : "hover:bg-control",
                  )}
                  style={asTree && choice.depth ? { paddingLeft: `${0.5 + choice.depth * 1.25}rem` } : undefined}
                  onClick={() => onPick(choice)}
                >
                  <Mark choice={choice} icons={icons} registry={choices.registry} />
                  <span className="flex min-w-0 flex-1 flex-col">
                    <span className="flex min-w-0 items-center gap-1.5">
                      <span className="truncate">{choice.name}</span>
                      <NamespaceBadge namespace={namespaceOf(choice.id)} />
                    </span>
                    {choice.description ? (
                      <span className="truncate text-xs text-muted-foreground">{choice.description}</span>
                    ) : null}
                  </span>
                  <CheckIcon aria-hidden className={cn("size-4 shrink-0", on ? "opacity-100" : "opacity-0")} />
                </button>
                <Popover
                  open={detailsOpen}
                  onOpenChange={(next) => {
                    if (next) setDetailId(choice.id)
                    else if (openDetailId === choice.id) closeDetails(choice.id)
                  }}
                >
                  <PopoverTrigger asChild>
                    <button
                      type="button"
                      data-picker-details={choice.id}
                      aria-label={detailsLabel}
                      aria-expanded={detailsOpen}
                      tabIndex={tabbable ? 0 : -1}
                      onFocus={() => setActiveId(choice.id)}
                      className="inline-flex size-8 shrink-0 items-center justify-center rounded-md text-muted-foreground outline-none pointer-coarse:min-h-control pointer-coarse:min-w-control hover:bg-control hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring"
                    >
                      <InfoIcon aria-hidden className="size-4" />
                    </button>
                  </PopoverTrigger>
                  <PopoverContent
                    align="end"
                    aria-label={detailsLabel}
                    className="w-72 p-3"
                    onEscapeKeyDown={(event) => {
                      event.preventDefault()
                      event.stopPropagation()
                      closeDetails(choice.id)
                    }}
                    onKeyDown={(event) => {
                      if (event.key === "Escape") {
                        event.preventDefault()
                        event.stopPropagation()
                        closeDetails(choice.id)
                      } else if (event.key === "Enter") {
                        event.stopPropagation()
                      }
                    }}
                  >
                    <ReferenceDetailsBody resolved={resolvedChoice} icons={icons} />
                  </PopoverContent>
                </Popover>
              </li>
            )
          })}
          {filtered.length === 0 ? (
            <li className="px-2 py-3 text-center text-sm text-muted-foreground">{t("steward.settings.no-match")}</li>
          ) : null}
          {filtered.length > SHOWN ? (
            <li className="px-2 py-2 text-center text-xs text-muted-foreground">+{filtered.length - SHOWN}</li>
          ) : null}
        </ol>
      ) : (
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
          {visible.map((choice) => {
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
                {hideInlineId || choice.id === choice.name ? null : (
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
      )}
    </div>
  )
}

/** The options of a non-game picker's listbox, in the order they show, which the arrow keys move through. */
function options(list: HTMLElement | null): HTMLButtonElement[] {
  return [...(list?.querySelectorAll<HTMLButtonElement>("button[role=option]") ?? [])]
}

/** The selection buttons of a game picker's ordered result list, in displayed order. */
function gameSelectButtons(list: HTMLElement | null): HTMLButtonElement[] {
  return [...(list?.querySelectorAll<HTMLButtonElement>("button[data-picker-select]") ?? [])]
}
