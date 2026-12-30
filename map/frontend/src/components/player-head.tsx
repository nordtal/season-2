import { useState } from "react"
import type { LivePlayer } from "@/lib/types"

export interface PlayerHeadProps {
  player: Pick<LivePlayer, "id" | "name">
  size: 16 | 24
  className?: string
}

/** Renders a player avatar head image with an initial badge fallback when loading fails. */
export function PlayerHead({ player, size, className }: PlayerHeadProps) {
  const url = `/api/map/heads/${encodeURIComponent(player.id)}.png`
  const [failedUrl, setFailedUrl] = useState<string | null>(null)
  const failed = failedUrl === url

  if (failed) {
    const initial = player.name.trim().slice(0, 1).toUpperCase() || "?"
    const fallbackClass = size === 16 ? "map-head-fallback map-head-fallback-sm" : "map-head-fallback"
    return (
      <span className={className ? `${fallbackClass} ${className}` : fallbackClass} aria-hidden="true">
        {initial}
      </span>
    )
  }

  const imgClass = size === 16 ? "map-head map-head-compact" : "map-head"
  return (
    <img
      className={className ? `${imgClass} ${className}` : imgClass}
      src={url}
      alt=""
      width={size}
      height={size}
      onError={() => setFailedUrl(url)}
    />
  )
}
