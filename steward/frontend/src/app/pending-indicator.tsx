import { Link } from "@tanstack/react-router"
import { useMemo } from "react"

import { DraftDot } from "@/components/steward/draft-dot"
import { Hint } from "@/components/steward/status"
import { CaretRightIcon, ClockCountdownIcon } from "@/components/ui/icons"
import { draftPlaces } from "@/lib/draft-scope"
import { useAllDrafts } from "@/lib/drafts"
import { useServices } from "@/lib/queries"
import { pendingRestartServices } from "@/lib/restart-pending"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

const ICON_LINK =
  "relative flex size-control min-h-control shrink-0 items-center justify-center rounded-md text-foreground transition-colors duration-(--duration-base) ease-out hover:bg-control focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"

/** Counts unsaved local draft places and services currently waiting for a container restart. */
export function usePendingCounts(): { drafts: number; restarts: number; total: number } {
  const allDrafts = useAllDrafts()
  const services = useServices()
  const drafts = useMemo(() => draftPlaces(allDrafts).length, [allDrafts])
  const restarts = useMemo(() => pendingRestartServices(services.data?.services).length, [services.data])
  return { drafts, restarts, total: drafts + restarts }
}

function pendingSummaryParts(drafts: number, restarts: number): string[] {
  const parts: string[] = []
  if (drafts > 0) parts.push(t("steward.pending.indicator-drafts", { count: drafts }))
  if (restarts > 0) parts.push(t("steward.pending.indicator-restarts", { count: restarts }))
  return parts
}

function IndicatorTip({ drafts, restarts }: { drafts: number; restarts: number }) {
  const parts = pendingSummaryParts(drafts, restarts)
  return (
    <span className="flex flex-col gap-0.5">
      <span className="font-medium">{t("steward.pending.indicator-label")}</span>
      {parts.map((part) => (
        <span key={part} className="text-muted-foreground">
          {part}
        </span>
      ))}
    </span>
  )
}

/** Sidebar slot above the account menu that appears whenever drafts or pending restarts exist. */
export function SidebarPendingIndicator({ collapsed, onFollow }: { collapsed: boolean; onFollow: () => void }) {
  const { drafts, restarts, total } = usePendingCounts()
  if (total === 0) return null

  const parts = pendingSummaryParts(drafts, restarts)
  const label = `${t("steward.pending.indicator-label")}: ${parts.join(", ")}`

  if (collapsed) {
    return (
      <div
        data-slot="pending-indicator"
        className="flex shrink-0 justify-center border-t border-sidebar-border px-3 py-2 pointer-coarse:px-2"
      >
        <Hint side="right" tip={<IndicatorTip drafts={drafts} restarts={restarts} />}>
          <Link to="/system" search={{ tab: "pending" }} onClick={onFollow} aria-label={label} className={ICON_LINK}>
            <ClockCountdownIcon className="size-3" aria-hidden />
            <span
              aria-hidden
              className={cn(
                "absolute top-1.5 right-1.5 size-1.5 rounded-full",
                restarts > 0 ? "bg-warning" : "bg-primary",
              )}
            />
          </Link>
        </Hint>
      </div>
    )
  }

  return (
    <div
      data-slot="pending-indicator"
      className="shrink-0 border-t border-sidebar-border px-3 py-2 pointer-coarse:px-2"
    >
      <Link
        to="/system"
        search={{ tab: "pending" }}
        onClick={onFollow}
        aria-label={label}
        className="flex min-h-control w-full items-center gap-2 rounded-md px-2 py-1.5 text-caption font-medium text-foreground transition-colors duration-(--duration-base) ease-out hover:bg-control focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
      >
        <span className="flex min-w-0 flex-1 flex-wrap items-center gap-x-2 gap-y-0.5">
          {drafts > 0 ? (
            <span className="inline-flex items-center gap-1.5 text-primary-text tnum">
              <DraftDot label="" />
              <span>{t("steward.pending.indicator-drafts", { count: drafts })}</span>
            </span>
          ) : null}
          {restarts > 0 ? (
            <span className="inline-flex items-center gap-1.5 text-warning tnum">
              <span aria-hidden className="size-1.5 shrink-0 rounded-full bg-warning" />
              <span>{t("steward.pending.indicator-restarts", { count: restarts })}</span>
            </span>
          ) : null}
        </span>
        <CaretRightIcon className="size-3 shrink-0 text-muted-foreground" aria-hidden />
      </Link>
    </div>
  )
}

/** Compact phone bottom-bar button beside Search that opens the global pending review tab. */
export function PhonePendingIndicator({ onFollow }: { onFollow: () => void }) {
  const { drafts, restarts, total } = usePendingCounts()
  if (total === 0) return null

  const parts = pendingSummaryParts(drafts, restarts)
  const label = `${t("steward.pending.indicator-label")}: ${parts.join(", ")}`

  return (
    <Hint side="top" tip={<IndicatorTip drafts={drafts} restarts={restarts} />}>
      <Link
        to="/system"
        search={{ tab: "pending" }}
        onClick={onFollow}
        aria-label={label}
        data-slot="pending-indicator"
        className={ICON_LINK}
      >
        <ClockCountdownIcon className="size-3" aria-hidden />
        <span
          aria-hidden
          className={cn("absolute top-1.5 right-1.5 size-1.5 rounded-full", restarts > 0 ? "bg-warning" : "bg-primary")}
        />
      </Link>
    </Hint>
  )
}
