import { InfoIcon, PuzzlePieceIcon } from "@/components/ui/icons"
import {
  cloneElement,
  createContext,
  isValidElement,
  use,
  useId,
  useState,
  type FocusEvent,
  type PointerEvent,
  type ReactElement,
  type ReactNode,
} from "react"

import { GameIcon } from "@/components/steward/game-icon"
import { EnchantmentBadges, ItemLines } from "@/components/steward/game-item"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Badge } from "@/components/ui/badge"
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogTitle,
  ResponsiveDialogTrigger,
} from "@/components/ui/responsive-dialog"
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip"
import type { GameIcons } from "@/lib/api"
import type { ItemDetails } from "@/lib/item-data"
import type { ResolvedGameReference } from "@/lib/references"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import { useTier } from "@/lib/viewport"

const GENERIC_ICON = {
  statistic: TERM_ICON.statistic,
  advancement: TERM_ICON.advancement,
  block: PuzzlePieceIcon,
} as const

/** Coordinates keyboard focus across sibling reference triggers so pointer hover never clobbers keyboard inspection. */
export const InspectFocusContext = createContext<{
  focused: string | undefined
  setFocused: (id: string | undefined) => void
  openId: string | undefined
  setOpenId: (id: string | undefined) => void
} | null>(null)

export function InspectFocusScope({ children }: { children: ReactNode }) {
  const [focused, setFocused] = useState<string>()
  const [openId, setOpenId] = useState<string>()
  return <InspectFocusContext value={{ focused, setFocused, openId, setOpenId }}>{children}</InspectFocusContext>
}

/** Small neutral badge showing a non-vanilla namespace. Returns nothing for vanilla or missing namespaces. */
export function NamespaceBadge({ namespace, className }: { namespace?: string; className?: string }) {
  if (!namespace || namespace === "minecraft") return null
  return (
    <Badge
      variant="secondary"
      className={cn("h-4 shrink-0 px-1.5 font-mono text-badge font-normal text-muted-foreground", className)}
    >
      {namespace}
    </Badge>
  )
}

/** Draws a resolved game reference's sprite, confirmed-unknown warning glyph, or neutral registry glyph. */
export function ReferenceMark({
  resolved,
  icons,
  size = 20,
  className,
}: {
  resolved: Pick<ResolvedGameReference, "status" | "icon" | "registry">
  icons: GameIcons | undefined
  size?: number
  className?: string
}) {
  if (resolved.status === "unknown") {
    return (
      <span
        aria-hidden
        className={cn("inline-flex shrink-0 items-center justify-center text-warning", className)}
        style={{ width: size, height: size }}
      >
        <TERM_ICON.warning className="size-4/5" />
      </span>
    )
  }
  if (resolved.icon !== undefined && icons !== undefined) {
    return <GameIcon icons={icons} item={resolved.icon} size={size} className={className} />
  }
  const Generic =
    resolved.registry === "statistic"
      ? GENERIC_ICON.statistic
      : resolved.registry === "advancement"
        ? GENERIC_ICON.advancement
        : resolved.registry === "block"
          ? GENERIC_ICON.block
          : TERM_ICON.item
  return (
    <span
      aria-hidden
      className={cn("inline-flex shrink-0 items-center justify-center text-muted-foreground", className)}
      style={{ width: size, height: size }}
    >
      <Generic className="size-7/10" />
    </span>
  )
}

/** Shared full inspection body for any Minecraft reference or captured item across hover, focus, touch and picker Details. */
export function ReferenceDetailsBody({
  resolved,
  icons,
  itemDetails,
  extra,
  className,
}: {
  resolved: ResolvedGameReference
  icons: GameIcons | undefined
  itemDetails?: ItemDetails
  extra?: ReactNode
  className?: string
}) {
  const showBaseName =
    resolved.baseName !== "" && resolved.baseName !== resolved.label && resolved.baseName !== resolved.raw
  const hasItemDetails =
    itemDetails !== undefined && (itemDetails.enchantments.length > 0 || itemDetails.lines.length > 0)
  return (
    <div className={cn("flex min-w-0 flex-col gap-2 text-left", className)}>
      <div className="flex flex-col gap-1.5">
        <div className="flex items-center gap-2.5">
          <div className="flex size-8 shrink-0 items-center justify-center rounded-sm border border-border bg-control">
            <ReferenceMark resolved={resolved} icons={icons} size={24} />
          </div>
          <div className="flex min-w-0 flex-1 flex-col gap-0.5">
            <div className="flex flex-wrap items-center gap-1.5">
              <span className="wrap-anywhere text-body font-medium text-foreground">{resolved.label}</span>
              <NamespaceBadge namespace={resolved.namespace} />
            </div>
            {showBaseName ? (
              <span className="wrap-anywhere text-caption text-muted-foreground">{resolved.baseName}</span>
            ) : null}
          </div>
        </div>
        {resolved.raw ? (
          <span className="break-all font-mono text-caption text-muted-foreground">{resolved.raw}</span>
        ) : null}
      </div>

      {resolved.status === "unknown" && resolved.warning ? (
        <p className="flex items-start gap-1.5 text-caption text-warning">
          <TERM_ICON.warning aria-hidden className="mt-0.5 size-3.5 shrink-0" />
          <span className="wrap-anywhere">{resolved.warning}</span>
        </p>
      ) : null}

      {resolved.entry?.description ? (
        <p className="wrap-anywhere text-caption text-muted-foreground">{resolved.entry.description}</p>
      ) : null}

      {hasItemDetails ? (
        <div className="flex flex-col gap-1.5 border-t border-border pt-2">
          <EnchantmentBadges enchantments={itemDetails.enchantments} className="justify-start" />
          <ItemLines lines={itemDetails.lines} />
        </div>
      ) : null}

      {extra}
    </div>
  )
}

type TriggerHandlers = {
  onFocus?: (event: FocusEvent<HTMLElement>) => void
  onBlur?: (event: FocusEvent<HTMLElement>) => void
  onPointerEnter?: (event: PointerEvent<HTMLElement>) => void
  onPointerMove?: (event: PointerEvent<HTMLElement>) => void
  onPointerLeave?: (event: PointerEvent<HTMLElement>) => void
}

/**
 * Shared hover, focus and touch trigger that opens {@link ReferenceDetailsBody} without clobbering keyboard focus
 * when the pointer moves over another item.
 */
export function ReferenceInspectTrigger({
  resolved,
  icons,
  itemDetails,
  label,
  trigger,
  align = "start",
  className,
}: {
  resolved: ResolvedGameReference
  icons: GameIcons | undefined
  itemDetails?: ItemDetails
  /** Accessible name for the default info button when `trigger` is omitted. */
  label?: string
  /** Optional custom trigger button element; defaults to a compact Info button. */
  trigger?: ReactElement<TriggerHandlers>
  align?: "start" | "center" | "end"
  className?: string
}) {
  const id = useId()
  const tier = useTier()
  const scope = use(InspectFocusContext)
  const [localOpen, setLocalOpen] = useState(false)
  const [hovered, setHovered] = useState(false)
  const [localFocused, setLocalFocused] = useState(false)

  const open = scope ? scope.openId === id : localOpen
  const setOpen = (next: boolean) => {
    if (scope) scope.setOpenId(next ? id : scope.openId === id ? undefined : scope.openId)
    else setLocalOpen(next)
    if (next) setHovered(false)
  }

  const otherFocused = scope !== null && scope.focused !== undefined && scope.focused !== id
  const anyOpen = scope !== null ? scope.openId !== undefined : localOpen
  const previewOpen = !anyOpen && (localFocused || (hovered && !otherFocused))

  const detailsLabel = label ?? t("steward.settings.details-for", { name: resolved.label || resolved.raw })
  const body = <ReferenceDetailsBody resolved={resolved} icons={icons} itemDetails={itemDetails} />

  const handlers: TriggerHandlers = {
    onFocus: (event) => {
      trigger?.props.onFocus?.(event)
      setLocalFocused(true)
      scope?.setFocused(id)
    },
    onBlur: (event) => {
      trigger?.props.onBlur?.(event)
      setLocalFocused(false)
      if (scope?.focused === id) scope.setFocused(undefined)
    },
    onPointerEnter: (event) => {
      trigger?.props.onPointerEnter?.(event)
      if (otherFocused || anyOpen) {
        event.preventDefault()
        return
      }
      setHovered(true)
    },
    onPointerMove: (event) => {
      trigger?.props.onPointerMove?.(event)
      if (otherFocused || anyOpen) event.preventDefault()
    },
    onPointerLeave: (event) => {
      trigger?.props.onPointerLeave?.(event)
      setHovered(false)
    },
  }

  const button = isValidElement(trigger) ? (
    cloneElement(trigger, handlers)
  ) : (
    <button
      type="button"
      aria-label={detailsLabel}
      {...handlers}
      className={cn(
        "inline-flex size-6 shrink-0 items-center justify-center rounded-sm text-muted-foreground outline-none pointer-coarse:min-h-control pointer-coarse:min-w-control hover:bg-control-hover hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring",
        className,
      )}
    >
      <InfoIcon aria-hidden className="size-3.5" />
    </button>
  )

  if (tier === "phone") {
    return (
      <ResponsiveDialog open={open} onOpenChange={setOpen}>
        <ResponsiveDialogTrigger asChild>{button}</ResponsiveDialogTrigger>
        <ResponsiveDialogContent className="overflow-y-auto" aria-describedby={undefined}>
          <ResponsiveDialogTitle className="sr-only">{detailsLabel}</ResponsiveDialogTitle>
          {body}
        </ResponsiveDialogContent>
      </ResponsiveDialog>
    )
  }

  return (
    <Popover open={open} onOpenChange={setOpen}>
      <Tooltip
        open={previewOpen}
        onOpenChange={(next) => {
          if (!next) {
            setHovered(false)
            return
          }
          if (!otherFocused && !anyOpen) setHovered(true)
        }}
      >
        <TooltipTrigger asChild>
          <PopoverTrigger asChild>{button}</PopoverTrigger>
        </TooltipTrigger>
        <TooltipContent
          sideOffset={4}
          className="pointer-events-auto max-h-(--radix-tooltip-content-available-height) max-w-xs overflow-y-auto p-3"
        >
          {body}
        </TooltipContent>
      </Tooltip>
      <PopoverContent
        align={align}
        aria-label={detailsLabel}
        className="max-h-(--radix-popover-content-available-height) w-72 overflow-y-auto p-3"
      >
        {body}
      </PopoverContent>
    </Popover>
  )
}
