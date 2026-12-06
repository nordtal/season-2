import { PlugsIcon } from "@/components/ui/icons"
import { TERM_ICON } from "@/components/steward/term-icons"
import type { ReactNode } from "react"

import { ApiError, errorMessage } from "@/lib/api"
import { EmptyState } from "@/components/steward/empty-state"
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert"
import { Button } from "@/components/ui/button"
import { Skeleton } from "@/components/ui/skeleton"
import { t } from "@/lib/texts"
export { Skeleton, SkeletonText } from "@/components/ui/skeleton"

/** A failure names the service that is down, taken from `ApiError.where`. */

export function Loading({ rows = 5, label }: { rows?: number; label?: string }) {
  return (
    <div className="flex flex-col gap-2" role="status" aria-busy="true">
      <span className="sr-only">{label ?? t("steward.failure.loading")}</span>
      {Array.from({ length: rows }, (_, index) => (
        <Skeleton key={index} className="h-row w-full" />
      ))}
    </div>
  )
}

export function Empty({ title, note, action }: { title: string; note?: string; action?: ReactNode }) {
  return <EmptyState title={title} note={note} action={action} />
}

function redundantDetail(error: unknown, detail: string | undefined): boolean {
  if (!detail) return true
  const trimmed = detail.trim()
  if (trimmed === "") return true
  const message = errorMessage(error).trim()
  if (trimmed === message) return true
  try {
    const parsed: unknown = JSON.parse(trimmed)
    if (
      typeof parsed === "object" &&
      parsed !== null &&
      "error" in parsed &&
      typeof parsed.error === "string" &&
      parsed.error.trim() === message
    ) {
      return true
    }
  } catch {
    // Non-JSON detail stays visible.
  }
  return false
}

/** `write` is set where an action failed rather than a read, so the heading does not speak of loading. */
export function Failure({ error, onRetry, write }: { error: unknown; onRetry?: () => void; write?: boolean }) {
  const api = error instanceof ApiError ? error : null
  const docker = api?.where === "docker"
  const agentSilent = api?.where === "steward-agent" && (!api.status || api.status >= 502)
  const Icon = docker || agentSilent ? PlugsIcon : TERM_ICON.warning
  const showDetail = !redundantDetail(error, api?.detail)

  return (
    <Alert variant="destructive">
      <Icon aria-hidden />
      <AlertTitle>
        {docker
          ? t("steward.failure.docker-silent")
          : agentSilent
            ? t("steward.failure.agent-silent")
            : write
              ? t("steward.failure.not-done")
              : t("steward.failure.not-loaded")}
      </AlertTitle>
      <AlertDescription className="flex min-w-0 flex-col items-start gap-2">
        <p>
          {errorMessage(error)}
          {api?.status ? ` ${t("steward.failure.http", { status: api.status })}` : null}
        </p>
        {showDetail && api?.detail ? (
          /**
           * `whitespace-pre-wrap` is set because a server's detail is one long line that a phone would cut off.
           */
          <pre className="max-h-32 w-full overflow-auto rounded-sm border border-border bg-muted px-2 py-1 text-xs break-words whitespace-pre-wrap text-muted-foreground">
            {api.detail}
          </pre>
        ) : null}
        {onRetry ? (
          <Button type="button" variant="outline" size="sm" onClick={onRetry}>
            {t("steward.failure.try-again")}
          </Button>
        ) : null}
      </AlertDescription>
    </Alert>
  )
}

type QueryLike<T> = {
  data: T | undefined
  error: unknown
  isPending: boolean
  fetchStatus?: "fetching" | "paused" | "idle"
  refetch?: () => void
  dataUpdatedAt?: number
}

export const TRANSIENT_GRACE_MS = 60_000

/** Those errors usually come from a redeploy or restart. After a minute the failure shows. */
export function transient(query: QueryLike<unknown>, now = Date.now()): boolean {
  const error = query.error
  if (!(error instanceof ApiError) || ![502, 503, 504].includes(error.status)) return false
  if (query.data === undefined || !query.dataUpdatedAt) return false
  return now - query.dataUpdatedAt < TRANSIENT_GRACE_MS
}

/**
 * Both branches render the child bare, because a wrapper in only one of them would remount the child when the answer arrives.
 */
export function QueryState<T>(
  props: {
    query: QueryLike<T>
    empty?: { title: string; note?: string; action?: ReactNode }
    isEmpty?: (data: T) => boolean
  } & (
    | {
        rows: number
        children: (data: T) => ReactNode
      }
    | {
        rows?: undefined
        children: (data: T | undefined) => ReactNode
      }
  ),
) {
  const { query, empty, isEmpty } = props

  if (query.isPending && query.fetchStatus === "idle") {
    return <Empty title={t("steward.failure.not-requested")} />
  }
  if (query.error && !transient(query)) return <Failure error={query.error} onRetry={query.refetch} />
  if (query.isPending || query.data === undefined) {
    if (props.rows === undefined) return <>{props.children(undefined)}</>
    return <Loading rows={props.rows} />
  }
  if (empty && isEmpty?.(query.data)) return <Empty title={empty.title} note={empty.note} action={empty.action} />
  return <>{props.children(query.data)}</>
}
