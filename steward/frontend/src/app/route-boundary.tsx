import type { ErrorComponentProps } from "@tanstack/react-router"

import { PAGE_GAP } from "@/app/frames"
import { Failure, Skeleton, SkeletonText } from "@/components/steward/query-state"
import { t } from "@/lib/texts"

/** Skeleton shell shown while a lazy route chunk is still loading past the pending threshold. */
export function RoutePending() {
  return (
    <div className={`flex flex-col ${PAGE_GAP.standard}`} role="status" aria-busy="true">
      <span className="sr-only">{t("steward.failure.loading")}</span>
      <div className="flex min-h-page-head items-center border-b border-border pb-3">
        <SkeletonText className="text-title" width="medium" />
      </div>
      <div className="flex flex-col gap-3">
        <Skeleton className="h-24 w-full rounded-lg" />
        <Skeleton className="h-40 w-full rounded-lg" />
      </div>
    </div>
  )
}

function isChunkLoadError(error: unknown): boolean {
  if (!(error instanceof Error)) return false
  return /Failed to fetch dynamically imported module|Importing a module script failed|error loading dynamically imported module|Unable to preload CSS/i.test(
    error.message,
  )
}

/** Fallback rendered when a lazy route chunk or route component throws, offering a direct reload or retry. */
export function RouteChunkError({ error, reset }: ErrorComponentProps) {
  const onRetry = isChunkLoadError(error) ? () => window.location.reload() : reset
  return (
    <div className={`flex flex-col ${PAGE_GAP.standard}`}>
      <Failure error={error} onRetry={onRetry} />
    </div>
  )
}
