import { useContext, useEffect, useState } from "react"
import { QueryClientContext } from "@tanstack/react-query"

import { followStream } from "@/lib/event-stream"
import { revalidateSession } from "@/lib/live"
import { t } from "@/lib/texts"

export const STEPS = [1000, 5000, 10000] as const
export const DEFAULT_LIMIT = STEPS[0]

/** Fallback wait for legacy streams that emit no explicit `meta` / `boundary` events. */
const LEGACY_REFILL_GRACE = 500
const LEGACY_HISTORY_QUIET = 150
const LEGACY_HISTORY_LIMIT = 2000

export type LogEntry = {
  /** React needs it as a key, and the line's own text never serves. */
  seq: number
  kind: "line" | "run" | "end"
  text: string
  cursor?: string
}

export type LogStream = {
  entries: LogEntry[]
  failure: string | null
  stopped: boolean
  /** Non-null when the agent refilled after a container restart, recreation or unreplayable gap. */
  gap: string | null
  /** Non-null when the server confirmed the session ended and stopped reconnecting. */
  sessionEnded: string | null
  /** Active stream generation reported by the agent's `meta` event. */
  generation: string | null
  /** True once the initial history or replay boundary has been committed. */
  ready: boolean
  /**
   * The first `seq` that arrived after the connection's history boundary, so a line from `liveFrom` on is new.
   */
  liveFrom: number
}

const nextFrame: (callback: () => void) => () => void =
  typeof requestAnimationFrame === "function"
    ? (callback) => {
        const id = requestAnimationFrame(callback)
        return () => cancelAnimationFrame(id)
      }
    : (callback) => {
        const id = setTimeout(callback, 16)
        return () => clearTimeout(id)
      }

const STAMP_PREFIX = /^(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?Z)\s/

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value)
}

function parseJsonObject(raw: string): Record<string, unknown> | null {
  try {
    const parsed: unknown = JSON.parse(raw)
    return isRecord(parsed) ? parsed : null
  } catch {
    return null
  }
}

function stringField(obj: Record<string, unknown> | null, key: string): string | undefined {
  const value = obj?.[key]
  return typeof value === "string" ? value : undefined
}

function booleanField(obj: Record<string, unknown> | null, key: string): boolean {
  return obj?.[key] === true
}

/**
 * Follows the live log of one service with explicit `meta` and `boundary` framing from `steward-agent`.
 * Commits resume generation and occurrence cursor only when each batch is accepted into state.
 */
export function useLogStream(service: string, limit: number = DEFAULT_LIMIT, active = true): LogStream {
  const queryClient = useContext(QueryClientContext)
  const [entries, setEntries] = useState<LogEntry[]>([])
  const [failure, setFailure] = useState<string | null>(null)
  const [stopped, setStopped] = useState(false)
  const [gap, setGap] = useState<string | null>(null)
  const [sessionEnded, setSessionEnded] = useState<string | null>(null)
  const [generation, setGeneration] = useState<string | null>(null)
  const [ready, setReady] = useState(false)
  const [liveFrom, setLiveFrom] = useState(Number.POSITIVE_INFINITY)

  /** Cleared during render, so the old lines never show under a new name. */
  const [lastService, setLastService] = useState(service)
  if (lastService !== service) {
    setLastService(service)
    setEntries([])
    setFailure(null)
    setStopped(false)
    setGap(null)
    setSessionEnded(null)
    setGeneration(null)
    setReady(false)
    setLiveFrom(Number.POSITIVE_INFINITY)
  }

  useEffect(() => {
    if (!service) return undefined
    let grace: ReturnType<typeof setTimeout> | undefined
    let settling = false
    let settleStart = 0
    let hasMeta = false
    let cancelFrame: (() => void) | null = null
    let sequence = 0
    let pending: LogEntry[] = []
    let pendingCursor: string | null = null
    let pendingStamp: string | null = null
    let activeGeneration: string | null = null
    let activeGapReason: string | null = null
    let resumeGeneration: string | null = null
    let resumeCursor: string | null = null
    let resumeStamp: string | null = null
    let refill = false
    let askedResume = false

    const flush = (commitResume = true) => {
      cancelFrame = null
      const batch = pending
      const replace = refill
      const batchCursor = pendingCursor
      const batchStamp = pendingStamp
      pending = []
      pendingCursor = null
      pendingStamp = null
      refill = false
      clearTimeout(grace)
      setEntries((previous) => {
        const next = replace ? batch : previous.concat(batch)
        return next.length > limit ? next.slice(next.length - limit) : next
      })
      if (commitResume) {
        if (activeGeneration) resumeGeneration = activeGeneration
        if (batchCursor) resumeCursor = batchCursor
        if (batchStamp) resumeStamp = batchStamp
      }
    }

    const settle = (verified = true) => {
      settling = false
      flush(true)
      setReady(true)
      setLiveFrom(verified ? sequence : Number.POSITIVE_INFINITY)
    }

    const onMeta = (raw: string) => {
      const payload = parseJsonObject(raw)
      hasMeta = true
      clearTimeout(grace)
      const gen = stringField(payload, "generation")
      if (gen) {
        activeGeneration = gen
        setGeneration(gen)
      }
      refill = stringField(payload, "mode") !== "replay"
      if (booleanField(payload, "gap")) {
        activeGapReason = stringField(payload, "reason") ?? "restarted"
        setGap(activeGapReason)
      } else {
        activeGapReason = null
        setGap(null)
      }
    }

    const onBoundary = (raw: string) => {
      const payload = parseJsonObject(raw)
      clearTimeout(grace)
      if (booleanField(payload, "gap")) {
        setGap(activeGapReason ?? "gap")
      }
      const verified = payload ? payload.verified !== false : true
      settle(verified)
    }

    const queue = (kind: LogEntry["kind"]) => (text: string, id?: string) => {
      if (kind === "line") {
        if (id) pendingCursor = id
        const match = STAMP_PREFIX.exec(text)
        if (match) pendingStamp = match[1]
      }
      pending.push(id ? { seq: sequence++, kind, text, cursor: id } : { seq: sequence++, kind, text })
      if (settling) {
        if (!hasMeta) {
          clearTimeout(grace)
          grace = setTimeout(
            settle,
            Math.max(0, Math.min(LEGACY_HISTORY_QUIET, settleStart + LEGACY_HISTORY_LIMIT - Date.now())),
          )
        }
        return
      }
      cancelFrame ??= nextFrame(() => flush(true))
    }

    const buildUrl = () => {
      const base = `/api/services/${encodeURIComponent(service)}/logs?tail=${limit}`
      if (active && resumeGeneration && resumeCursor) {
        askedResume = true
        return `${base}&generation=${encodeURIComponent(resumeGeneration)}&cursor=${encodeURIComponent(resumeCursor)}`
      }
      if (active && resumeStamp) {
        askedResume = true
        return `${base}&since=${encodeURIComponent(resumeStamp)}`
      }
      askedResume = false
      return base
    }

    const stop = followStream(buildUrl, {
      events: {
        meta: onMeta,
        boundary: onBoundary,
        line: queue("line"),
        run: queue("run"),
        end: queue("end"),
      },
      opened: () => {
        pending = []
        pendingCursor = null
        pendingStamp = null
        hasMeta = false
        setStopped(false)
        setSessionEnded(null)
        refill = !askedResume
        settling = true
        settleStart = Date.now()
        clearTimeout(grace)
        grace = setTimeout(settle, refill ? LEGACY_REFILL_GRACE : LEGACY_HISTORY_QUIET)
      },
      eof: () => {
        clearTimeout(grace)
        settling = false
        if (pending.length > 0) flush(true)
        setReady(true)
        setStopped(true)
      },
      sessionEnded: (message) => {
        clearTimeout(grace)
        settling = false
        const sentence = message || t("steward.service-page.session-ended")
        setSessionEnded(sentence)
        setFailure(sentence)
        if (queryClient) void revalidateSession(queryClient)
      },
      opaqueError: queryClient ? () => revalidateSession(queryClient) : undefined,
      broke: () => {
        clearTimeout(grace)
        if (settling && pending.length > 0 && !hasMeta) flush(true)
        settling = false
      },
      failing: (said) => setFailure(said ?? t("steward.failure.log-lost")),
      recovered: () => setFailure(null),
    })
    return () => {
      stop()
      clearTimeout(grace)
      cancelFrame?.()
    }
  }, [service, limit, active, queryClient])

  return { entries, failure, stopped, gap, sessionEnded, generation, ready, liveFrom }
}
