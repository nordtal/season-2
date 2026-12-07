import type { ReactNode } from "react"
import { cn } from "@/lib/utils"

import { Skeleton, SkeletonText } from "@/components/ui/skeleton"
import { AlertDot } from "@/components/steward/status"
import type { Alert } from "@/lib/api"

/** A number alone, signed, grouped in thousands or with decimals, and nothing else: no word, no unit, no date. */
const BARE_NUMBER = /^[+\u2212-]?\d+(?:[.,\s]\d{3})*(?:[.,]\d+)?$/u

/** Returns whether the value is a bare figure without a word, unit or date. */
export function standsAlone(value: ReactNode): boolean {
  return typeof value === "number" || (typeof value === "string" && BARE_NUMBER.test(value) && /\d/.test(value))
}

/** Whether a string value reads as a bare figure or simple quantity (number, currency, percent or bytes). */
function isFigure(value: ReactNode): boolean {
  if (typeof value === "number") return true
  if (typeof value !== "string") return false
  return standsAlone(value) || /^[+\u2212\-€$£]?\d[\d.,\s]*(?:\s*(?:%|€|\$|£|[KMGTP]i?B|B))?$/u.test(value.trim())
}

/**
 * Without `value` it shows the label and a bar where the number will be, so nothing moves when the number arrives.
 */
export function Stat({
  label,
  value,
  hint,
  tone,
  className,
  valueClassName,
}: {
  label: string
  value?: ReactNode
  hint?: ReactNode
  tone?: "ok" | "warn" | "down"
  className?: string
  valueClassName?: string
}) {
  const figure = value === undefined || isFigure(value)
  const plainText = typeof value === "string" || typeof value === "number"
  return (
    <div data-slot="stat" className={cn("flex min-w-0 flex-col gap-0.5", className)}>
      <span className="text-caption font-medium text-muted-foreground">{label}</span>
      <span
        className={cn(
          "min-w-0 max-w-full font-semibold tnum",
          plainText && "truncate",
          figure ? "text-figure" : "text-heading",
          tone === "warn" && "text-warning",
          tone === "down" && "text-destructive-text",
          valueClassName,
        )}
      >
        {value === undefined ? <SkeletonText width="short" className="h-lh" /> : value}
      </span>
      {hint ? <span className="text-caption text-muted-foreground">{hint}</span> : null}
    </div>
  )
}

export function UsageBar({
  used,
  total,
  warnAt = 80,
  dangerAt = 90,
}: {
  used?: number
  total?: number
  warnAt?: number
  dangerAt?: number
}) {
  if (used === undefined || total === undefined) {
    return <Skeleton className="h-1.5 w-full rounded-full" />
  }
  const share = total > 0 ? Math.min(100, (used / total) * 100) : 0
  const tone = share >= dangerAt ? "bg-destructive" : share >= warnAt ? "bg-warning" : "bg-muted-foreground/45"
  return (
    <div
      className="h-1.5 w-full overflow-hidden rounded-full bg-secondary"
      role="meter"
      aria-valuenow={Math.round(share)}
      aria-valuemin={0}
      aria-valuemax={100}
    >
      <div
        className={cn("h-full rounded-full transition-[width] duration-500 ease-out", tone)}
        style={{ width: `${share}%` }}
      />
    </div>
  )
}

/**
 * A framed figure: label with optional alert dot, Inter tabular figure at one shared height and baseline, a detail
 * line, and an optional 28 px slot for a curve, bar or cue, so every card on a grid aligns. Without `value` the figure
 * waits as a skeleton.
 */
export function SummaryCard({
  label,
  value,
  detail,
  tone,
  alerts,
  curve,
  interactive = false,
}: {
  label: string
  value?: ReactNode
  detail?: ReactNode
  tone?: "ok" | "warn" | "down"
  alerts?: readonly Alert[]
  curve: ReactNode
  interactive?: boolean
}) {
  const hasAlerts = Boolean(alerts && alerts.length > 0)
  const figure = value === undefined || isFigure(value)
  return (
    <div
      data-stat-card=""
      className={cn(
        "flex h-full min-w-0 flex-col rounded-lg border border-border bg-card p-3",
        interactive && "transition-colors group-hover:border-input",
      )}
    >
      <div className="flex h-4 items-center justify-between gap-2">
        <span className="truncate text-caption font-medium text-muted-foreground">{label}</span>
        {hasAlerts && alerts ? <AlertDot alerts={alerts} tip /> : null}
      </div>
      <span
        data-stat-figure=""
        className={cn(
          "mt-1 flex min-h-8 items-baseline truncate font-semibold tnum",
          figure ? "text-figure" : "text-heading",
          tone === "warn" && "text-warning",
          tone === "down" && "text-destructive-text",
        )}
      >
        {value === undefined ? <SkeletonText width="short" className="h-6" /> : value}
      </span>
      <span className="mt-0.5 min-h-4 text-caption text-muted-foreground">{detail ?? "\u00A0"}</span>
      {curve ? <div className="mt-2 flex min-h-8 w-full items-end">{curve}</div> : null}
    </div>
  )
}
