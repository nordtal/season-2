import type { ReactNode } from "react"
import { TERM_ICON } from "@/components/steward/term-icons"
import type { GameIcons } from "@/lib/api"
import { cn } from "@/lib/utils"

const CELL = 32

/** Draws the item sprite from the atlas, or a neutral item icon when no sprite exists. */
export function GameIcon({
  icons,
  item,
  size = 24,
  fallbackIcon,
  className,
}: {
  icons: GameIcons | undefined
  item: string | undefined
  size?: number
  fallbackIcon?: ReactNode
  className?: string
}) {
  const slot = icons && item !== undefined ? icons.slots[item] : undefined
  const scale = size / CELL
  if (icons && slot !== undefined) {
    return (
      <span
        aria-hidden
        data-icon={item}
        className={cn("inline-block shrink-0 [image-rendering:pixelated]", className)}
        style={{
          width: size,
          height: size,
          backgroundImage: `url(${icons.url})`,
          backgroundSize: `${icons.columns * CELL * scale}px auto`,
          backgroundPosition: `-${(slot % icons.columns) * size}px -${Math.floor(slot / icons.columns) * size}px`,
        }}
      />
    )
  }
  const glyphSize = Math.max(12, Math.round(size * 0.72))
  return (
    <span
      aria-hidden
      data-icon-fallback={item}
      className={cn("inline-flex shrink-0 items-center justify-center text-muted-foreground select-none", className)}
      style={{ width: size, height: size }}
    >
      {fallbackIcon ?? (item ? <TERM_ICON.item aria-hidden style={{ width: glyphSize, height: glyphSize }} /> : null)}
    </span>
  )
}
