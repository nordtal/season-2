import type { ReactNode } from "react"
import { cn } from "@/lib/utils"

import { Skeleton, SkeletonText } from "@/components/ui/skeleton"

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
  return (
    <div className={cn("flex min-w-0 flex-col gap-0.5", className)}>
      <span className="text-caption font-medium font-heading text-muted-foreground">{label}</span>
      <span
        className={cn(
          "truncate font-semibold tnum",
          figure ? "text-figure" : "text-heading",
          tone === "warn" && "text-warning",
          tone === "down" && "text-destructive",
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
