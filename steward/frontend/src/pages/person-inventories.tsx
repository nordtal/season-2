import { useMemo, useRef, useState, type KeyboardEvent } from "react"
import { Link } from "@tanstack/react-router"
import { toast } from "sonner"
import { TrashIcon } from "@/components/ui/icons"

import { ApiError } from "@/lib/api"
import type {
  ContainedStack,
  GameIcons,
  InventoryStack,
  Person,
  PlayerInventories,
  RemovalReceipt,
  StackRemoval,
  StateMode,
} from "@/lib/api"
import { useGameData, useInventories, useOpenInventory, useRefreshInventories, useRemoveStack } from "@/lib/queries"
import { gameKey, resolveObservedItem, scopedCatalogue } from "@/lib/references"
import { cn } from "@/lib/utils"
import { choice, t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { SearchField } from "@/components/steward/filter-bar"
import { RemovedStack, StackDetails, type StackDetailsProps } from "@/components/steward/stack-details"
import { GameIcon } from "@/components/steward/game-icon"
import { QueryState } from "@/components/steward/query-state"
import { Tip } from "@/components/steward/status"
import { ServiceName } from "@/components/steward/service-name"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Button } from "@/components/ui/button"
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { Tabs, TabsList, TabsTrigger } from "@/components/ui/tabs"
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from "@/components/ui/tooltip"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogTitle,
  ResponsiveDialogTrigger,
} from "@/components/ui/responsive-dialog"
import { useTier } from "@/lib/viewport"
import { dateTime } from "@/lib/format"

function slots(from: number, to: number): number[] {
  return Array.from({ length: to - from }, (_, index) => from + index)
}

/** Paper's slots of a player's inventory: 39 the helmet down to 36 the boots, then 40 the offhand. */
const ARMOUR = [39, 38, 37, 36, 40]
const MAIN = slots(9, 36)
const HOTBAR = slots(0, 9)
const ENDER_CHEST = slots(0, 27)

/** The Survival and Creative states of a person's player on each server. */
export function PersonInventories({ person }: { person: Person }) {
  const inventories = useInventories(person.discordId)
  return (
    <QueryState
      query={inventories}
      rows={4}
      empty={{ title: t("steward.people.no-inventory") }}
      isEmpty={(answer) => answer.states.length === 0 && !firstRefresh(answer)}
    >
      {(answer) =>
        answer.states.length > 0 ? (
          <Inventories person={person} answer={answer} />
        ) : (
          <InitialInventory person={person} answer={answer} />
        )
      }
    </QueryState>
  )
}

function firstRefresh(answer: PlayerInventories) {
  const { online: server, binding } = answer
  if (!binding || (server !== "smp" && server !== "hunger-games")) return undefined
  if (answer.states.some((state) => state.server === server || state.status === "HELD")) return undefined
  return { binding, server }
}

function InitialInventory({ person, answer }: { person: Person; answer: PlayerInventories }) {
  const refresh = useRefreshInventories(person.discordId)
  const target = firstRefresh(answer)
  return (
    <div className="flex flex-wrap items-center gap-3">
      <span className="text-sm text-muted-foreground">{t("steward.people.no-inventory")}</span>
      {target ? (
        <Button
          type="button"
          variant="outline"
          size="sm"
          disabled={refresh.isPending}
          onClick={() => refresh.mutate(target, { onError: refreshFailed })}
        >
          <TERM_ICON.checkForUpdates aria-hidden />
          {t("steward.people.refresh-inventory")}
        </Button>
      ) : null}
    </div>
  )
}

function refreshFailed(failure: Error) {
  toast.error(t("steward.people.inventory-refresh-failed"), { description: failure.message })
}

/** Picks the online server, or the most recently saved server when offline (preferring `smp` over `limbo` on tie). */
function defaultServer(answer: PlayerInventories, servers: readonly string[]): string {
  if (answer.online !== undefined && servers.includes(answer.online)) return answer.online
  const latestByServer = new Map<string, number>()
  for (const candidate of answer.states) {
    const saved = Date.parse(candidate.saved)
    const prev = latestByServer.get(candidate.server) ?? Number.NEGATIVE_INFINITY
    if (Number.isFinite(saved) && saved > prev) latestByServer.set(candidate.server, saved)
  }
  return [...servers].toSorted((a, b) => {
    const diff =
      (latestByServer.get(b) ?? Number.NEGATIVE_INFINITY) - (latestByServer.get(a) ?? Number.NEGATIVE_INFINITY)
    if (diff !== 0) return diff
    if (a === "smp") return -1
    if (b === "smp") return 1
    if (a === "limbo") return 1
    if (b === "limbo") return -1
    return a.localeCompare(b)
  })[0]
}

function Inventories({ person, answer }: { person: Person; answer: PlayerInventories }) {
  const servers = [...new Set(answer.states.map((state) => state.server))]
  const [selectedServer, setServer] = useState<string>()
  const server = selectedServer && servers.includes(selectedServer) ? selectedServer : defaultServer(answer, servers)
  const here = answer.states.filter((state) => state.server === server)
  const [mode, setMode] = useState<StateMode>((here.find((state) => state.status !== "STORED") ?? here[0]).mode)
  const state = here.find((candidate) => candidate.mode === mode) ?? here[0]
  const [detail, setDetail] = useState<string>()
  const [focused, setFocused] = useState<string>()
  const [occupied, setOccupied] = useState(false)
  const tier = useTier()
  const game = useGameData()
  const enchantmentNames = useMemo(() => {
    const scoped = scopedCatalogue(game.data, server)
    const entries = scoped.registries.enchantment ?? game.data?.registries.enchantment ?? []
    return new Map(entries.map((entry) => [entry.id, entry.text ?? entry.id]))
  }, [game.data, server])
  const [filter, setFilter] = useState("")
  const needle = filter.trim().toLowerCase()
  const [removing, setRemoving] = useState<{ stack: InventoryStack; target: StackRemoval }>()
  const [refused, setRefused] = useState(false)
  const receiptLink = useRef<HTMLAnchorElement>(null)
  const focusReceipt = useRef(false)
  const [lastReceipt, setLastReceipt] = useState<RemovalReceipt>()
  const remove = useRemoveStack(person.discordId)
  const opening = useOpenInventory(person.discordId)
  const refresh = useRefreshInventories(person.discordId)
  const nameOf = (item: string) => resolveObservedItem(item, game.data, { service: server }).baseName
  const stackTitle = (stack: InventoryStack) => stack.displayName?.trim() || nameOf(stack.item)
  const serverLabel = serviceTitle(state.server)
  const refreshable = answer.states.find(
    (candidate) => candidate.server === answer.online && candidate.server !== "limbo" && candidate.status === "HELD",
  )
  const initialTarget = firstRefresh(answer)
  const canRemove = !answer.present && state.status !== "HELD" && answer.binding !== undefined
  const receipts = (answer.removals ?? []).filter((receipt) => receipt.server === server && receipt.mode === state.mode)
  if (
    lastReceipt &&
    lastReceipt.server === server &&
    lastReceipt.mode === state.mode &&
    !receipts.some((receipt) => receipt.entry === lastReceipt.entry)
  )
    receipts.unshift(lastReceipt)
  const totalMatches = state.stacks.filter((stack) => matchesItem(stack, needle, nameOf)).length

  const requestRemoval = (stack: InventoryStack) => {
    if (!canRemove || !answer.binding) return
    setRefused(false)
    setRemoving({
      stack,
      target: {
        operation: crypto.randomUUID(),
        binding: answer.binding,
        revision: state.revision,
        server: state.server,
        mode: state.mode,
        container: stack.container,
        slot: stack.slot,
        fingerprint: stack.fingerprint,
      },
    })
  }

  const grid = (label: string, shown: number[], container: InventoryStack["container"], equipment = false) => (
    <SlotGrid
      label={label}
      shown={shown}
      stacks={state.stacks.filter((stack) => stack.container === container)}
      icons={game.data?.icons}
      nameOf={nameOf}
      needle={needle}
      enchantmentNames={enchantmentNames}
      onRemove={canRemove ? requestRemoval : undefined}
      equipment={equipment}
      list={occupied && tier === "phone"}
      detail={detail}
      setDetail={setDetail}
      focused={focused}
      setFocused={setFocused}
      confirming={removing !== undefined}
    />
  )

  const edit = (container: InventoryStack["container"]) =>
    state.editable ? (
      <>
        {answer.operatorLinked ? null : (
          <p className="text-caption text-muted-foreground">{t("steward.people.editor-link-required")}</p>
        )}
        <Button
          variant="outline"
          size="sm"
          className="self-start"
          disabled={opening.isPending || !answer.operatorLinked}
          onClick={() =>
            opening.mutate(
              { server: state.server, container },
              {
                onSuccess: () => toast.success(t("steward.people.editor-opened", { server: serverLabel })),
                onError: (failure) =>
                  toast.error(t("steward.people.editor-not-opened"), { description: failure.message }),
              },
            )
          }
        >
          {t("steward.people.edit-in-game", { container: choice(container) })}
        </Button>
      </>
    ) : null

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center gap-3">
        {servers.length === 1 ? (
          <ServiceName service={server} />
        ) : (
          <Select
            value={server}
            onValueChange={(next) => {
              setServer(next)
              const there = answer.states.filter((candidate) => candidate.server === next)
              setMode((there.find((candidate) => candidate.status !== "STORED") ?? there[0]).mode)
            }}
          >
            <SelectTrigger aria-label={t("steward.people.inventory-server")} className="w-40">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {servers.map((name) => (
                <SelectItem key={name} value={name}>
                  <ServiceName service={name} />
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        )}
        {here.length === 1 ? (
          <span className="text-body">{t("steward.people.mode", { mode: choice(state.mode) })}</span>
        ) : (
          <Tabs
            value={state.mode}
            onValueChange={(next) => {
              const tab = here.find((candidate) => candidate.mode === next)
              if (tab) setMode(tab.mode)
            }}
          >
            <TabsList>
              {here.map((candidate) => (
                <TabsTrigger key={candidate.mode} value={candidate.mode} className="px-3">
                  {t("steward.people.mode", { mode: choice(candidate.mode) })}
                </TabsTrigger>
              ))}
            </TabsList>
          </Tabs>
        )}
        <Tip content={dateTime(state.saved)}>
          <span className="text-caption text-muted-foreground tnum">
            {t("steward.people.inventory-saved", { at: state.saved })}
          </span>
        </Tip>
        {refreshable && answer.binding ? (
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={refresh.isPending}
            onClick={() => {
              if (refreshable !== state) {
                setServer(refreshable.server)
                setMode(refreshable.mode)
                return
              }
              refresh.mutate(
                { binding: answer.binding!, server: state.server, mode: state.mode },
                {
                  onError: refreshFailed,
                },
              )
            }}
          >
            <TERM_ICON.checkForUpdates aria-hidden />
            {refreshable === state
              ? t("steward.people.refresh-inventory")
              : t("steward.people.inspect-current", {
                  server: serviceTitle(refreshable.server),
                  mode: choice(refreshable.mode),
                })}
          </Button>
        ) : initialTarget ? (
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={refresh.isPending}
            onClick={() =>
              refresh.mutate(initialTarget, {
                onError: refreshFailed,
                onSuccess: (updated) => {
                  const captured = updated.states.find(
                    (candidate) => candidate.server === initialTarget.server && candidate.status === "HELD",
                  )
                  if (captured) {
                    setServer(captured.server)
                    setMode(captured.mode)
                  }
                },
              })
            }
          >
            <TERM_ICON.checkForUpdates aria-hidden />
            {t("steward.people.refresh-first", { server: serviceTitle(initialTarget.server) })}
          </Button>
        ) : state.server !== "limbo" ? (
          <span className="text-caption text-muted-foreground">
            {t(
              answer.online === "limbo"
                ? "steward.people.refresh-limbo"
                : answer.present && !answer.online
                  ? "steward.people.refresh-transfer"
                  : "steward.people.refresh-unknown",
            )}
          </span>
        ) : null}
      </div>

      {receipts.length > 0 ? (
        <ul className="flex flex-col gap-2 border-y border-border py-2" aria-live="polite">
          {receipts.map((receipt) => (
            <li key={receipt.entry} className="flex flex-wrap items-center gap-2 text-sm">
              <span>
                {t("steward.people.stack-removed", { item: stackTitle(receipt.stack), amount: receipt.stack.amount })}
              </span>
              <Link
                ref={receipt.entry === lastReceipt?.entry ? receiptLink : undefined}
                to="/users/$id"
                params={{ id: person.discordId }}
                search={{ tab: "journal", entry: receipt.entry }}
                state={(routerState) => routerState}
                className="rounded-sm text-primary-text underline-offset-4 hover:underline"
              >
                {t("steward.people.removal-receipt")}
              </Link>
              <details className="basis-full">
                <summary className="w-fit cursor-pointer rounded-sm text-caption text-primary-text">
                  {t("steward.people.removal-details")}
                </summary>
                <div className="max-w-field-lg py-2">
                  <RemovedStack receipt={receipt} />
                </div>
              </details>
            </li>
          ))}
        </ul>
      ) : null}

      <div className="flex flex-wrap items-center gap-2">
        <div className="w-full max-w-field-lg">
          <SearchField
            value={filter}
            onValueChange={setFilter}
            label={t("steward.people.filter-items")}
            placeholder={t("steward.people.filter-items")}
          />
        </div>
        {tier === "phone" ? (
          <Button type="button" variant="outline" size="sm" onClick={() => setOccupied(!occupied)}>
            {t(occupied ? "steward.people.inventory-grid" : "steward.people.occupied-slots")}
          </Button>
        ) : null}
        {needle && totalMatches === 0 ? (
          <span role="status" className="text-caption text-muted-foreground">
            {t("steward.people.no-items-match")}
          </span>
        ) : null}
      </div>

      <TooltipProvider disableHoverableContent={false}>
        <div className="flex flex-wrap items-start gap-4">
          <div className="flex min-w-0 flex-col gap-2">
            <div className="flex min-w-0 flex-col gap-2 md:flex-row">
              {grid(t("steward.people.armour"), ARMOUR, "INVENTORY", true)}
              <div className="flex min-w-0 flex-col gap-2">
                {grid(t("steward.people.main-inventory"), MAIN, "INVENTORY")}
                {grid(t("steward.people.hotbar"), HOTBAR, "INVENTORY")}
              </div>
            </div>
            {edit("INVENTORY")}
          </div>
          <div className="flex min-w-0 flex-col gap-2">
            {grid(t("steward.people.ender-chest"), ENDER_CHEST, "ENDER_CHEST")}
            {edit("ENDER_CHEST")}
          </div>
        </div>
      </TooltipProvider>

      <AskThenAct
        open={removing !== undefined}
        onOpenChange={(open) => {
          if (!open) setRemoving(undefined)
        }}
        onCloseAutoFocus={(event) => {
          if (focusReceipt.current && receiptLink.current) {
            event.preventDefault()
            receiptLink.current.focus()
          }
          focusReceipt.current = false
        }}
        title={
          removing
            ? t("steward.people.remove-stack", {
                item: stackTitle(removing.stack),
                amount: removing.stack.amount,
              })
            : ""
        }
        description={
          removing &&
          t("steward.people.stored-removal", {
            server: serviceTitle(removing.target.server),
            mode: choice(removing.target.mode),
          })
        }
        action={t("steward.people.stack-remove")}
        destructive
        disabled={refused}
        act={async () => {
          if (!removing) return
          try {
            const receipt = await remove.mutateAsync(removing.target)
            setLastReceipt(receipt)
            setDetail(undefined)
            focusReceipt.current = true
          } catch (error) {
            if (error instanceof ApiError && error.status === 409) setRefused(true)
            throw error
          }
        }}
      >
        {removing ? (
          <p className="text-caption text-muted-foreground">
            {t("steward.people.removal-position", {
              container: choice(removing.target.container),
              slot: removing.target.slot,
            })}
          </p>
        ) : null}
      </AskThenAct>
    </div>
  )
}

function StackSlot({
  match,
  onRemove,
  details,
  id,
  list,
  selected,
  focused,
  setFocused,
  open,
  onOpenChange,
  paused,
  confirming,
}: {
  match?: boolean
  onRemove?: (stack: InventoryStack) => void
  details: StackDetailsProps
  id: string
  list: boolean
  selected: boolean
  focused?: string
  setFocused: (slot?: string) => void
  open: boolean
  onOpenChange: (open: boolean) => void
  paused: boolean
  confirming: boolean
}) {
  const tier = useTier()
  const [hovered, setHovered] = useState(false)
  const { stack, icons, nameOf } = details
  const title = stack.displayName?.trim() || nameOf(stack.item)
  const label = t("steward.people.inventory-slot", {
    item: title,
    amount: stack.amount,
    container: choice(stack.container),
    slot: stack.slot,
  })
  const otherFocused = focused !== undefined && focused !== id
  const previewOpen = !paused && (focused === id || (hovered && !otherFocused))
  const trigger = (
    <button
      type="button"
      aria-label={label}
      data-inventory-slot={stack.slot}
      tabIndex={selected ? 0 : -1}
      onFocus={() => setFocused(id)}
      onBlur={() => setFocused(undefined)}
      onPointerEnter={(event) => {
        if (otherFocused || paused) {
          event.preventDefault()
          return
        }
        setHovered(true)
      }}
      onPointerMove={(event) => {
        if (otherFocused || paused) event.preventDefault()
      }}
      onPointerLeave={() => setHovered(false)}
      className={cn(
        "relative flex items-center rounded-sm border border-border bg-secondary outline-none hover:bg-accent focus-visible:ring-2 focus-visible:ring-ring",
        list ? "min-h-10 gap-2 px-2 text-left" : "aspect-square justify-center",
        match === true && "border-primary",
        match === false && "text-muted-foreground opacity-60 focus-visible:opacity-100",
      )}
    >
      <GameIcon
        icons={icons}
        item={gameKey(stack.item)}
        size={24}
        className={cn(!list && stack.amount > 1 && "max-sm:-translate-y-1.5 max-sm:scale-80")}
      />
      {list ? <span className="min-w-0 wrap-anywhere">{label}</span> : null}
      {!list && stack.enchantments.length > 0 ? (
        <span aria-hidden className="absolute top-0.5 left-0.5 size-1.5 rounded-full bg-enchantment" />
      ) : null}
      {!list && stack.contentsCount ? (
        <span
          aria-hidden
          className="absolute top-0.5 right-0.5 rounded-sm bg-control px-0.5 text-badge text-primary-text tnum"
        >
          {stack.contentsCount}
        </span>
      ) : null}
      {!list && stack.amount > 1 ? (
        <span
          aria-hidden
          className="absolute right-0.5 bottom-0.5 rounded-xs bg-secondary px-0.5 text-badge leading-none font-semibold tnum"
        >
          {stack.amount}
        </span>
      ) : null}
    </button>
  )
  const inspection = (
    <>
      <StackDetails {...details} />
      {onRemove ? (
        <div className="border-t border-border pt-2">
          <Button
            type="button"
            variant="outline"
            size="sm"
            className="w-full text-destructive hover:text-destructive"
            onClick={() => onRemove(stack)}
          >
            <TrashIcon aria-hidden />
            {t("steward.people.stack-remove")}
          </Button>
        </div>
      ) : null}
    </>
  )
  if (tier === "phone") {
    return (
      <ResponsiveDialog open={open} onOpenChange={onOpenChange}>
        <ResponsiveDialogTrigger asChild>{trigger}</ResponsiveDialogTrigger>
        <ResponsiveDialogContent className="overflow-y-auto" aria-describedby={undefined}>
          <ResponsiveDialogTitle className="sr-only">{title}</ResponsiveDialogTitle>
          {inspection}
        </ResponsiveDialogContent>
      </ResponsiveDialog>
    )
  }
  return (
    <Popover
      open={open}
      onOpenChange={(next) => {
        if (!confirming) onOpenChange(next)
        setHovered(false)
      }}
    >
      <Tooltip
        open={previewOpen}
        onOpenChange={(next) => {
          if (!next) {
            setHovered(false)
            return
          }
          if (!otherFocused && !paused) setHovered(true)
        }}
      >
        <TooltipTrigger asChild>
          <PopoverTrigger asChild>{trigger}</PopoverTrigger>
        </TooltipTrigger>
        <TooltipContent
          sideOffset={4}
          className="pointer-events-auto max-h-(--radix-tooltip-content-available-height) overflow-y-auto p-3"
        >
          <StackDetails {...details} />
        </TooltipContent>
      </Tooltip>
      <PopoverContent
        align="start"
        aria-label={title}
        className="max-h-(--radix-popover-content-available-height) overflow-y-auto p-3"
        onFocusOutside={(event) => {
          if (confirming) event.preventDefault()
        }}
      >
        {inspection}
      </PopoverContent>
    </Popover>
  )
}

function matchesItem(
  stack: InventoryStack | ContainedStack,
  needle: string,
  nameOf: (item: string) => string,
): boolean {
  const labels = [stack.displayName, nameOf(stack.item), stack.item, stack.item.replaceAll("_", " ")]
  return (
    labels.some((label) => label?.toLowerCase().includes(needle)) ||
    (stack.contents?.some((item) => matchesItem(item, needle, nameOf)) ?? false)
  )
}

/** Subtle outline cues for empty armour and offhand slots. */
const EMPTY_ARMOUR_SLOTS: Record<
  number,
  { key: "helmet" | "chestplate" | "leggings" | "boots" | "offhand"; cue: string }
> = {
  39: { key: "helmet", cue: "H" },
  38: { key: "chestplate", cue: "C" },
  37: { key: "leggings", cue: "L" },
  36: { key: "boots", cue: "B" },
  40: { key: "offhand", cue: "Off" },
}

/** Nine slots a row, as the game draws them. An empty slot is drawn and cannot be picked. */
function SlotGrid({
  label,
  shown,
  stacks,
  icons,
  nameOf,
  needle,
  enchantmentNames,
  onRemove,
  equipment,
  list,
  detail,
  setDetail,
  focused,
  setFocused,
  confirming,
}: {
  label: string
  shown: number[]
  stacks: InventoryStack[]
  icons: GameIcons | undefined
  needle: string
  nameOf: (item: string) => string
  enchantmentNames: ReadonlyMap<string, string>
  onRemove?: (stack: InventoryStack) => void
  equipment: boolean
  list: boolean
  detail?: string
  setDetail: (slot?: string) => void
  focused?: string
  setFocused: (slot?: string) => void
  confirming: boolean
}) {
  const [selected, setSelected] = useState<number>()
  const tier = useTier()
  const occupied = shown.filter((slot) => stacks.some((stack) => stack.slot === slot))
  const tabStop = selected !== undefined && occupied.includes(selected) ? selected : occupied[0]
  const move = (event: KeyboardEvent<HTMLDivElement>) => {
    if (!(event.target instanceof HTMLButtonElement)) return
    const slot = Number(event.target.dataset.inventorySlot)
    if (!occupied.includes(slot)) return
    const columns = list || (equipment && tier !== "phone") ? 1 : 9
    const delta = { ArrowRight: 1, ArrowLeft: -1, ArrowUp: -columns, ArrowDown: columns }[event.key]
    if (delta === undefined) return
    event.preventDefault()
    const position = shown.indexOf(slot)
    for (let index = position + delta; index >= 0 && index < shown.length; index += delta) {
      const next = shown[index]
      if (!occupied.includes(next)) continue
      setSelected(next)
      event.currentTarget.querySelector<HTMLButtonElement>(`[data-inventory-slot="${next}"]`)?.focus()
      break
    }
  }
  const bySlot = new Map(stacks.map((stack) => [stack.slot, stack]))
  return (
    <section className="flex flex-col gap-1.5">
      <h3 className="text-xs text-muted-foreground">{label}</h3>
      <div
        onKeyDown={move}
        className={cn(
          "grid min-w-0 grid-cols-1 gap-1",
          list
            ? "w-full"
            : equipment
              ? "w-44 grid-cols-5 sm:w-48 md:w-9 md:grid-cols-1"
              : "w-80 max-w-full grid-cols-9",
        )}
      >
        {(list ? occupied : shown).map((slot) => {
          const stack = bySlot.get(slot)
          if (!stack) {
            const cue = EMPTY_ARMOUR_SLOTS[slot]
            if (cue) {
              const slotName = t("steward.people.armour-slot", { slot: choice(cue.key) })
              return (
                <div
                  key={slot}
                  role="img"
                  aria-label={slotName}
                  className={cn(
                    "flex aspect-square items-center justify-center rounded-sm border border-border/60 bg-card text-badge font-medium text-muted-foreground/45 select-none",
                    needle && "opacity-35",
                  )}
                >
                  <span aria-hidden>{cue.cue}</span>
                </div>
              )
            }
            return (
              <div
                key={slot}
                aria-hidden
                className={cn("aspect-square rounded-sm border border-border bg-card", needle && "opacity-35")}
              />
            )
          }
          const match = needle ? matchesItem(stack, needle, nameOf) : undefined
          return (
            <StackSlot
              key={slot}
              details={{ stack, icons, nameOf, enchantmentNames }}
              id={`${stack.container}:${slot}`}
              open={detail === `${stack.container}:${slot}`}
              onOpenChange={(open) => setDetail(open ? `${stack.container}:${slot}` : undefined)}
              paused={detail !== undefined || confirming}
              confirming={confirming}
              focused={focused}
              setFocused={(id) => {
                if (id) setSelected(slot)
                setFocused(id)
              }}
              selected={slot === tabStop}
              list={list}
              match={match}
              onRemove={onRemove}
            />
          )
        })}
      </div>
    </section>
  )
}
