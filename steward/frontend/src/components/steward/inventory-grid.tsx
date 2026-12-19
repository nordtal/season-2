import { useState, type KeyboardEvent } from "react"
import { TrashIcon } from "@/components/ui/icons"

import type { ContainedStack, GameIcons, InventoryStack } from "@/lib/api"
import { gameKey } from "@/lib/references"
import { choice, t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import { useTier } from "@/lib/viewport"
import { GameIcon } from "@/components/steward/game-icon"
import { StackDetails, type StackDetailsProps } from "@/components/steward/stack-details"
import { Button } from "@/components/ui/button"
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogTitle,
  ResponsiveDialogTrigger,
} from "@/components/ui/responsive-dialog"
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip"

function slots(from: number, to: number): number[] {
  return Array.from({ length: to - from }, (_, index) => from + index)
}

/** Paper's slots of a player's inventory: 39 the helmet down to 36 the boots, then 40 the offhand. */
export const ARMOUR = [39, 38, 37, 36, 40]
export const MAIN = slots(9, 36)
export const HOTBAR = slots(0, 9)
export const ENDER_CHEST = slots(0, 27)

/** Returns whether `stack` or any contained item matches the lowercased filter `needle`. */
export function matchesItem(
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

/** Interactive inventory slot tile with hover tooltip and inspection popover or phone sheet. */
export function StackSlot({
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
        list ? "min-h-10 gap-2 px-2 text-left" : "aspect-square justify-center tap-target",
        match === true && "border-primary",
        match === false && "text-muted-foreground opacity-60 focus-visible:opacity-100",
      )}
    >
      <GameIcon
        icons={icons}
        item={gameKey(stack.item)}
        size={24}
        className={cn(!list && stack.amount > 1 && "-translate-x-0.5 -translate-y-0.5")}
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
        <span aria-hidden className="absolute right-0.5 bottom-0.5 rounded-sm bg-secondary px-0.5 text-badge tnum">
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
            className="w-full text-destructive-text hover:text-destructive-text"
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
export function SlotGrid({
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
      <h3 className="text-caption text-muted-foreground">{label}</h3>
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
                    "flex aspect-square items-center justify-center rounded-sm border border-border bg-card text-badge font-medium text-muted-foreground select-none",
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
