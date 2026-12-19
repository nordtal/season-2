import { lazy, Suspense, type ComponentProps } from "react"

import { Stat } from "@/components/steward/stat"
import { Skeleton } from "@/components/ui/skeleton"
import type { MetricChart as MetricChartImpl } from "@/components/steward/metric-chart"

const LazyMetricChart = lazy(() =>
  import("@/components/steward/metric-chart").then((mod) => ({ default: mod.MetricChart })),
)

/** Lazy wrapper around `MetricChart` so pages render immediately while recharts loads in its own chunk. */
export function MetricChart(props: ComponentProps<typeof MetricChartImpl>) {
  const height = props.height ?? 40
  const collapsedEmpty = props.collapse === true && props.points !== undefined && props.points.length === 0
  const fallback = (
    <div className={props.className ?? "flex min-w-0 flex-col gap-1.5"}>
      {props.label === undefined ? null : (
        <Stat
          label={props.label}
          value={props.value}
          hint={props.hint}
          className={props.statClassName}
          valueClassName={props.valueClassName}
        />
      )}
      {collapsedEmpty ? null : <Skeleton style={{ height }} className="w-full rounded-md" />}
    </div>
  )
  return (
    <Suspense fallback={fallback}>
      <LazyMetricChart {...props} />
    </Suspense>
  )
}
