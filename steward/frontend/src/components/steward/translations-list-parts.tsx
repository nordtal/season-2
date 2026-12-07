import type { ReactNode } from "react"

import { Hint } from "@/components/steward/status"
import { SERVICE_ICON, TERM_ICON } from "@/components/steward/term-icons"
import type { ItemStatusFlags } from "@/components/steward/translations-list"
import type { TextGroup } from "@/lib/text-places"
import { choice, t } from "@/lib/texts"
import { cn } from "@/lib/utils"

/** Vertical breathing clearance next to section headers and at the bottom of the virtual list. */
export const SECTION_GAP = 4
/** Vertical gap between adjacent item rows in the virtual list. */
export const ROW_GAP = 2

/** Computes cumulative top offsets and total scroll height for virtualised section and item rows. */
export function computeRowLayout(
  rows: readonly { kind: "section" | "item" }[],
  rowHeight: number,
): { rowTops: number[]; totalHeight: number } {
  const rowTops: number[] = []
  let y = 0
  for (let index = 0; index < rows.length; index++) {
    rowTops.push(y)
    y += rowHeight
    if (index < rows.length - 1) {
      y += rows[index].kind === "section" || rows[index + 1].kind === "section" ? SECTION_GAP : ROW_GAP
    } else {
      y += SECTION_GAP
    }
  }
  return { rowTops, totalHeight: y }
}

/** Binary search for the last row index whose top offset is at or before `offset`. */
export function indexAtOffset(tops: readonly number[], offset: number): number {
  if (tops.length === 0) return 0
  let low = 0
  let high = tops.length - 1
  while (low < high) {
    const mid = (low + high + 1) >> 1
    if (tops[mid] <= offset) low = mid
    else high = mid - 1
  }
  return low
}

/** Highlights case-insensitive query occurrences inside a single-line title. */
export function Highlighted({ text, query }: { text: string; query: string }) {
  const needle = query.trim()
  if (!needle) return <>{text}</>
  const lower = text.toLowerCase()
  const lowerNeedle = needle.toLowerCase()
  const parts: ReactNode[] = []
  let cursor = 0
  let matchIndex = lower.indexOf(lowerNeedle, cursor)
  while (matchIndex >= 0) {
    if (matchIndex > cursor) parts.push(text.slice(cursor, matchIndex))
    parts.push(
      <mark key={matchIndex} className="rounded-sm bg-control-hover px-0.5 font-medium text-foreground">
        {text.slice(matchIndex, matchIndex + needle.length)}
      </mark>,
    )
    cursor = matchIndex + needle.length
    matchIndex = lower.indexOf(lowerNeedle, cursor)
  }
  if (cursor < text.length) parts.push(text.slice(cursor))
  return <>{parts}</>
}

/** Renders the service or surface icon beside a translation group or mixed-surface row. */
export function SurfaceIcon({ surface }: { surface: TextGroup }) {
  const Icon =
    surface === "GAME"
      ? SERVICE_ICON.smp
      : surface === "DISCORD"
        ? SERVICE_ICON["discord-bot"]
        : surface === "STEWARD"
          ? SERVICE_ICON.steward
          : TERM_ICON.item
  return <Icon aria-hidden className="size-3 text-muted-foreground" />
}

/** Trailing status dots summarising draft, fallback, missing, identical and changed states on a row. */
export function StatusDots({ flags }: { flags: ItemStatusFlags }) {
  const dots: { key: string; label: string; color: string }[] = []
  if (flags.draft) {
    dots.push({
      key: "draft",
      label: t("steward.texts.status", { status: choice("DRAFT") }),
      color: "bg-primary",
    })
  }
  if (flags.fallenBack) {
    dots.push({
      key: "fallen-back",
      label: t("steward.texts.status", { status: choice("FALLEN_BACK") }),
      color: "bg-destructive",
    })
  }
  if (flags.missing) {
    dots.push({
      key: "missing",
      label: t("steward.texts.status", { status: choice("MISSING") }),
      color: "bg-warning",
    })
  }
  if (flags.identical) {
    dots.push({
      key: "identical",
      label: t("steward.texts.status", { status: choice("IDENTICAL") }),
      color: "bg-muted-foreground",
    })
  }
  if (flags.changed && !flags.draft && !flags.fallenBack) {
    dots.push({
      key: "changed",
      label: t("steward.texts.status", { status: choice("CHANGED") }),
      color: "bg-muted-foreground",
    })
  }
  if (dots.length === 0) return null
  return (
    <span className="flex shrink-0 items-center gap-1">
      {dots.map((dot) => (
        <Hint key={dot.key} tip={dot.label}>
          <span role="img" aria-label={dot.label} className={cn("size-2 rounded-full", dot.color)} />
        </Hint>
      ))}
    </span>
  )
}
