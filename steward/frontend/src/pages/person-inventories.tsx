import { useMemo, useState } from "react"
import { toast } from "sonner"
import { TrashIcon } from "@/components/ui/icons"

import type {
  ContainedStack,
  GameIcons,
  InventoryStack,
  InventoryState,
  Person,
  PlayerInventories,
  StateMode,
} from "@/lib/api"
import { useGameData, useInventories, useOpenInventory, useRefreshInventories, useRemoveStack } from "@/lib/queries"
import { cn } from "@/lib/utils"
import { choice, t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { SearchField } from "@/components/steward/filter-bar"
import { GameIcon } from "@/components/steward/game-icon"
import { QueryState } from "@/components/steward/query-state"
import { Hint, StatusBadge, type Tone } from "@/components/steward/status"
import { ServiceName } from "@/components/steward/service-name"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Button } from "@/components/ui/button"
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { Tabs, TabsList, TabsTrigger } from "@/components/ui/tabs"

function slots(from: number, to: number): number[] {
  return Array.from({ length: to - from }, (_, index) => from + index)
}

/** Paper's slots of a player's inventory: 39 the helmet down to 36 the boots, then 40 the offhand. */
const ARMOUR = [39, 38, 37, 36, 40]
const MAIN = slots(9, 36)
const HOTBAR = slots(0, 9)
const ENDER_CHEST = slots(0, 27)

const TONE: Record<InventoryState["status"], Tone> = { HELD: "ok", AWAY: "idle", STORED: "idle" }

const ROMAN = ["", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"]

/** Vanilla enchantments whose maximum level is 1 and therefore carry no numeral in Minecraft. */
const SINGLE_LEVEL_ENCHANTMENTS = new Set([
  "minecraft:mending",
  "minecraft:silk_touch",
  "minecraft:infinity",
  "minecraft:flame",
  "minecraft:aqua_affinity",
  "minecraft:multishot",
  "minecraft:channeling",
  "minecraft:binding_curse",
  "minecraft:vanishing_curse",
])

export function formatEnchantment(id: string, level: number, names: ReadonlyMap<string, string>): string {
  const label = names.get(id) ?? id
  if (level === 1 && SINGLE_LEVEL_ENCHANTMENTS.has(id)) return label
  const numeral = level >= 1 && level < ROMAN.length ? ROMAN[level] : String(level)
  return `${label} ${numeral}`
}

/** The Survival and Creative states of a person's player on each server. */
export function PersonInventories({ person }: { person: Person }) {
  const inventories = useInventories(person.discordId)
  return (
    <QueryState
      query={inventories}
      rows={4}
      empty={{ title: t("steward.people.no-inventory") }}
      isEmpty={(answer) => answer.states.length === 0}
    >
      {(answer) => <Inventories person={person} answer={answer} />}
    </QueryState>
  )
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
  const [server, setServer] = useState(() => defaultServer(answer, servers))
  const here = answer.states.filter((state) => state.server === server)
  const [mode, setMode] = useState<StateMode>((here.find((state) => state.status !== "STORED") ?? here[0]).mode)
  const state = here.find((candidate) => candidate.mode === mode) ?? here[0]
  const game = useGameData()
  const names = useMemo(
    () => new Map((game.data?.registries.item ?? []).map((entry) => [entry.id, entry.text ?? entry.id])),
    [game.data],
  )
  const enchantmentNames = useMemo(
    () => new Map((game.data?.registries.enchantment ?? []).map((entry) => [entry.id, entry.text ?? entry.id])),
    [game.data],
  )
  const [filter, setFilter] = useState("")
  const needle = filter.trim().toLowerCase()
  const [removing, setRemoving] = useState<InventoryStack>()
  const remove = useRemoveStack(person.discordId)
  const opening = useOpenInventory(person.discordId)
  const refresh = useRefreshInventories(person.discordId)
  const nameOf = (item: string) => names.get(item) ?? item
  const stackTitle = (stack: InventoryStack) => stack.displayName ?? nameOf(stack.item)
  const serverLabel = serviceTitle(state.server)

  const grid = (label: string, shown: number[], container: InventoryStack["container"]) => (
    <SlotGrid
      label={label}
      shown={shown}
      stacks={state.stacks.filter((stack) => stack.container === container)}
      icons={game.data?.icons}
      nameOf={nameOf}
      needle={needle}
      enchantmentNames={enchantmentNames}
      onRemove={setRemoving}
    />
  )

  const edit = (container: InventoryStack["container"]) =>
    state.editable ? (
      <Hint tip={answer.operatorLinked ? undefined : t("steward.people.editor-link-required")}>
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
      </Hint>
    ) : null

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center gap-3">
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
        <StatusBadge tone={TONE[state.status]} tipContent={t("steward.people.exact-tip", { at: state.saved })}>
          {t("steward.people.inventory-status", { status: choice(state.status), server: serverLabel })}
        </StatusBadge>
        <span className="text-sm text-muted-foreground tnum">{t("steward.people.level", { level: state.level })}</span>
        {answer.online && answer.online === state.server && state.editable ? (
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={refresh.isPending}
            onClick={() =>
              refresh.mutate(undefined, {
                onSuccess: () =>
                  toast.success(t("steward.people.inventory-refreshed", { server: serviceTitle(answer.online!) })),
                onError: (failure) =>
                  toast.error(t("steward.people.inventory-refresh-failed"), { description: failure.message }),
              })
            }
          >
            <TERM_ICON.checkForUpdates aria-hidden />
            {t("steward.people.refresh-inventory")}
          </Button>
        ) : null}
      </div>

      <div className="flex w-full max-w-field-lg">
        <SearchField
          value={filter}
          onValueChange={setFilter}
          label={t("steward.people.filter-items")}
          placeholder={t("steward.people.filter-items")}
        />
      </div>

      <div className="grid grid-cols-1 gap-6 lg:grid-cols-2">
        <div className="flex flex-col gap-3">
          {grid(t("steward.people.armour"), ARMOUR, "INVENTORY")}
          {grid(t("steward.people.main-inventory"), MAIN, "INVENTORY")}
          {grid(t("steward.people.hotbar"), HOTBAR, "INVENTORY")}
          {edit("INVENTORY")}
        </div>
        <div className="flex flex-col gap-3">
          {grid(t("steward.people.ender-chest"), ENDER_CHEST, "ENDER_CHEST")}
          {edit("ENDER_CHEST")}
        </div>
      </div>

      <AskThenAct
        open={removing !== undefined}
        onOpenChange={(open) => {
          if (!open) setRemoving(undefined)
        }}
        title={
          removing ? t("steward.people.remove-stack", { item: stackTitle(removing), amount: removing.amount }) : ""
        }
        description={t("steward.people.remove-stack-loss", { server: serverLabel })}
        action={t("steward.people.stack-remove")}
        destructive
        act={() =>
          removing &&
          remove
            .mutateAsync({
              server: state.server,
              mode: state.mode,
              container: removing.container,
              slot: removing.slot,
              item: removing.item,
              amount: removing.amount,
            })
            .then(() =>
              toast.success(t("steward.people.stack-removed", { item: stackTitle(removing), amount: removing.amount })),
            )
        }
      />
    </div>
  )
}

/** One occupied slot with a detail popover showing item metadata before any removal. */
function StackSlot({
  stack,
  icons,
  nameOf,
  match,
  enchantmentNames,
  onRemove,
}: {
  stack: InventoryStack
  icons: GameIcons | undefined
  match?: boolean
  nameOf: (item: string) => string
  enchantmentNames: ReadonlyMap<string, string>
  onRemove: (stack: InventoryStack) => void
}) {
  const [open, setOpen] = useState(false)
  const baseName = nameOf(stack.item)
  const title = stack.displayName ?? baseName
  const label = t("steward.people.stack", { item: title, amount: stack.amount })
  const hasEnchants = stack.enchantments.length > 0
  const remaining =
    stack.damage !== undefined && stack.maxDamage !== undefined
      ? Math.max(0, stack.maxDamage - stack.damage)
      : undefined

  return (
    <Popover open={open} onOpenChange={setOpen}>
      <Hint tip={open ? undefined : label}>
        <PopoverTrigger asChild>
          <button
            type="button"
            aria-label={label}
            className={cn(
              "relative flex aspect-square items-center justify-center rounded-sm border border-border bg-secondary outline-none hover:bg-accent focus-visible:ring-2 focus-visible:ring-ring",
              match === true && "border-primary",
              match === false && "opacity-35 focus-visible:opacity-100",
            )}
          >
            <GameIcon
              icons={icons}
              item={stack.item}
              size={24}
              className={cn(stack.amount > 1 && "max-sm:-translate-y-1.5 max-sm:scale-80")}
            />
            {hasEnchants ? (
              <span aria-hidden className="absolute top-0.5 left-0.5 size-1.5 rounded-full bg-enchantment" />
            ) : null}
            {stack.contentsCount !== undefined && stack.contentsCount > 0 ? (
              <span
                aria-hidden
                data-container-contents=""
                className="absolute top-0.5 right-0.5 flex min-w-3.5 items-center justify-center rounded-sm bg-primary/15 px-0.5 text-badge leading-none font-semibold text-primary-text tnum"
              >
                {stack.contentsCount}
              </span>
            ) : null}
            {stack.amount > 1 ? (
              <span className="absolute right-0.5 bottom-0.5 rounded-xs bg-secondary/90 px-0.5 text-badge leading-none font-semibold tnum">
                {stack.amount}
              </span>
            ) : null}
          </button>
        </PopoverTrigger>
      </Hint>
      <PopoverContent
        className="flex max-h-(--radix-popover-content-available-height) flex-col gap-3 overflow-y-auto p-3"
        align="start"
      >
        <div className="flex flex-col gap-1.5">
          <div className="flex items-center gap-2.5">
            <div className="flex size-8 shrink-0 items-center justify-center rounded-sm border border-border bg-control">
              <GameIcon icons={icons} item={stack.item} size={24} />
            </div>
            <div className="flex min-w-0 flex-col gap-0.5">
              <span className="truncate text-body font-medium text-foreground">{title}</span>
              {stack.displayName && stack.displayName !== baseName && baseName !== stack.item ? (
                <span className="truncate text-caption text-muted-foreground">{baseName}</span>
              ) : null}
            </div>
          </div>
          <span className="break-all font-mono text-caption text-muted-foreground">{stack.item}</span>
        </div>

        <div className="flex flex-wrap items-center gap-3 text-caption text-muted-foreground tnum">
          <span>{t("steward.people.stack-slot", { slot: stack.slot })}</span>
          <span>{t("steward.people.stack-amount", { amount: stack.amount })}</span>
        </div>

        {hasEnchants ? (
          <ul className="flex flex-col gap-0.5">
            {stack.enchantments.map((ench) => (
              <li key={ench.id} className="text-caption text-enchantment">
                {formatEnchantment(ench.id, ench.level, enchantmentNames)}
              </li>
            ))}
          </ul>
        ) : null}

        {stack.lore.length > 0 ? (
          <div className="flex flex-col gap-0.5 border-t border-border pt-2">
            {stack.lore.map((line, index) => (
              <p key={index} className="text-caption text-muted-foreground">
                {line}
              </p>
            ))}
          </div>
        ) : null}

        {remaining !== undefined && stack.maxDamage !== undefined ? (
          <div className="flex flex-col gap-1 border-t border-border pt-2">
            <span className="text-caption text-muted-foreground tnum">
              {t("steward.people.stack-durability", { remaining, max: stack.maxDamage })}
            </span>
          </div>
        ) : stack.damage !== undefined && stack.damage > 0 ? (
          <span className="border-t border-border pt-2 text-caption text-muted-foreground tnum">
            {t("steward.people.stack-damage", { damage: stack.damage })}
          </span>
        ) : null}

        {stack.contentsCount !== undefined ? (
          <span className="border-t border-border pt-2 text-caption text-muted-foreground tnum">
            {t("steward.people.stack-contents", { count: stack.contentsCount })}
          </span>
        ) : null}

        {stack.contents?.length ? <ContainedItems items={stack.contents} icons={icons} nameOf={nameOf} /> : null}

        <div className="border-t border-border pt-2">
          <Button
            type="button"
            variant="outline"
            size="sm"
            className="w-full text-destructive hover:text-destructive"
            onClick={() => {
              setOpen(false)
              onRemove(stack)
            }}
          >
            <TrashIcon aria-hidden />
            {t("steward.people.stack-remove")}
          </Button>
        </div>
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

function ContainedItems({
  items,
  icons,
  nameOf,
}: {
  items: ContainedStack[]
  icons?: GameIcons
  nameOf: (item: string) => string
}) {
  return (
    <ul className="flex flex-col gap-1 border-s border-border ps-2">
      {items.map((item, index) => (
        <li key={index}>
          <div className="flex items-center gap-2 text-caption">
            <GameIcon icons={icons} item={item.item} size={16} />
            <span>
              {t("steward.people.stack", { item: item.displayName ?? nameOf(item.item), amount: item.amount })}
            </span>
          </div>
          {item.contents?.length ? <ContainedItems items={item.contents} icons={icons} nameOf={nameOf} /> : null}
        </li>
      ))}
    </ul>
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
}: {
  label: string
  shown: number[]
  stacks: InventoryStack[]
  icons: GameIcons | undefined
  needle: string
  nameOf: (item: string) => string
  enchantmentNames: ReadonlyMap<string, string>
  onRemove: (stack: InventoryStack) => void
}) {
  const bySlot = new Map(stacks.map((stack) => [stack.slot, stack]))
  return (
    <section className="flex flex-col gap-1.5">
      <h3 className="text-xs text-muted-foreground">{label}</h3>
      <div className="grid max-w-sm grid-cols-9 gap-1">
        {shown.map((slot) => {
          const stack = bySlot.get(slot)
          if (!stack) {
            const cue = EMPTY_ARMOUR_SLOTS[slot]
            if (cue) {
              const slotName = t("steward.people.armour-slot", { slot: choice(cue.key) })
              return (
                <Hint key={slot} tip={slotName}>
                  <div
                    role="img"
                    aria-label={slotName}
                    className={cn(
                      "flex aspect-square items-center justify-center rounded-sm border border-border/60 bg-card text-badge font-medium text-muted-foreground/45 select-none",
                      needle && "opacity-35",
                    )}
                  >
                    <span aria-hidden>{cue.cue}</span>
                  </div>
                </Hint>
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
              stack={stack}
              icons={icons}
              nameOf={nameOf}
              match={match}
              enchantmentNames={enchantmentNames}
              onRemove={onRemove}
            />
          )
        })}
      </div>
    </section>
  )
}
