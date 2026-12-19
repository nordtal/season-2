import { lazy, Suspense, type ComponentProps } from "react"

import { Skeleton } from "@/components/ui/skeleton"
import type { MetricChart as MetricChartImpl } from "@/components/steward/metric-chart"

const LazyMetricChart = lazy(() =>
  import("@/components/steward/metric-chart").then((mod) => ({ default: mod.MetricChart })),
)

/** Lazy wrapper around `MetricChart` so pages render immediately while recharts loads in its own chunk. */
export function MetricChart(props: ComponentProps<typeof MetricChartImpl>) {
  return (
    <Suspense fallback={<Skeleton style={{ height: props.height ?? 40 }} className="w-full rounded-md" />}>
      <LazyMetricChart {...props} />
    </Suspense>
  )
}
