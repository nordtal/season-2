import type { ReactNode } from "react"
import type { GameIcons } from "@/lib/api"
import { cn } from "@/lib/utils"

const CELL = 32

/** Short two-letter fallback monogram derived from a Minecraft item id when no sprite sheet entry exists. */
function fallbackGlyph(item: string): string {
  const path = item.includes(":") ? item.slice(item.indexOf(":") + 1) : item
  const parts = path.split(/[_\s-]+/).filter(Boolean)
  if (parts.length >= 2) return (parts[0][0] + parts[1][0]).toUpperCase()
  return path.slice(0, 2).toUpperCase()
}

/** Draws the item sprite from the atlas, or a readable two-letter fallback monogram when no sprite exists. */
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
  return (
    <span
      aria-hidden
      data-icon-fallback={item}
      className={cn(
        "inline-flex shrink-0 items-center justify-center font-mono text-badge leading-none text-muted-foreground select-none",
        className,
      )}
      style={{ width: size, height: size }}
    >
      {fallbackIcon ?? (item ? fallbackGlyph(item) : null)}
    </span>
  )
}
