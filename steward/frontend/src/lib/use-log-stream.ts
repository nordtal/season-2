import { useEffect, useState } from "react"

import { followStream } from "@/lib/event-stream"
import { t } from "@/lib/texts"

export const STEPS = [1000, 5000, 10000] as const
export const DEFAULT_LIMIT = STEPS[0]

/** How long a new connection may stay silent before its empty answer replaces the old lines. */
const REFILL_GRACE = 500

/** The pause after which a new connection's history counts as complete, so it shows at once and not line by line. */
const HISTORY_QUIET = 150

/** The longest a new connection's history is held back, so a busy log still shows. */
const HISTORY_LIMIT = 2000

export type LogEntry = {
  /** React needs it as a key, and the line's own text never serves. */
  seq: number
  kind: "line" | "run" | "end"
  text: string
}

export type LogStream = {
  entries: LogEntry[]
  failure: string | null
  stopped: boolean
  /**
   * The first `seq` that arrived after the connection's history, so a line from `liveFrom` on is new. A reconnect
   * moves it on, so a replayed line never counts as new.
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

/**
 * Follows the live log of one service, which Steward reads over the Docker socket. A connection's history applies
 * at once when it pauses, later entries once per frame, and a stopped container ends cleanly with `eof`.
 *
 * shortcut: the end of the history is a pause in the stream and not a mark Steward sends, so a history that pauses
 * longer than `HISTORY_QUIET` shows in parts and its rest counts as new; replace it with a history boundary from the
 * agent's log stream.
 */
export function useLogStream(service: string, limit: number = DEFAULT_LIMIT, active = true): LogStream {
  const [entries, setEntries] = useState<LogEntry[]>([])
  const [failure, setFailure] = useState<string | null>(null)
  const [stopped, setStopped] = useState(false)
  const [liveFrom, setLiveFrom] = useState(Number.POSITIVE_INFINITY)

  /** Cleared during render, so the old lines never show under a new name. */
  const [lastService, setLastService] = useState(service)
  if (lastService !== service) {
    setLastService(service)
    setEntries([])
    setFailure(null)
    setStopped(false)
    setLiveFrom(Number.POSITIVE_INFINITY)
  }

  useEffect(() => {
    if (!service) return undefined
    let grace: ReturnType<typeof setTimeout> | undefined
    /** Set from a connection's opening until its history is complete. */
    let settling = false
    let settleStart = 0
    let cancelFrame: (() => void) | null = null
    let sequence = 0
    let pending: LogEntry[] = []
    let lastStamp: string | null = null
    /** Set for a new connection's first flush when it did not ask with `since`, replacing the window. */
    let refill = false
    let askedSince = false

    const flush = () => {
      cancelFrame = null
      const batch = pending
      const replace = refill
      pending = []
      refill = false
      clearTimeout(grace)
      setEntries((previous) => {
        const next = replace ? batch : previous.concat(batch)
        return next.length > limit ? next.slice(next.length - limit) : next
      })
    }

    const settle = () => {
      settling = false
      flush()
      setLiveFrom(sequence)
    }

    const queue = (kind: LogEntry["kind"]) => (text: string) => {
      if (kind === "line") {
        const match = STAMP_PREFIX.exec(text)
        if (match) lastStamp = match[1]
      }
      pending.push({ seq: sequence++, kind, text })
      if (settling) {
        clearTimeout(grace)
        grace = setTimeout(settle, Math.max(0, Math.min(HISTORY_QUIET, settleStart + HISTORY_LIMIT - Date.now())))
        return
      }
      cancelFrame ??= nextFrame(flush)
    }

    const buildUrl = () => {
      const base = `/api/services/${encodeURIComponent(service)}/logs?tail=${limit}`
      if (active && lastStamp) {
        askedSince = true
        return `${base}&since=${encodeURIComponent(lastStamp)}`
      }
      askedSince = false
      return base
    }

    const stop = followStream(buildUrl, {
      events: { line: queue("line"), run: queue("run"), end: queue("end") },
      opened: () => {
        pending = []
        setStopped(false)
        refill = !askedSince
        settling = true
        settleStart = Date.now()
        clearTimeout(grace)
        grace = setTimeout(settle, refill ? REFILL_GRACE : HISTORY_QUIET)
      },
      eof: () => {
        clearTimeout(grace)
        settling = false
        if (pending.length > 0) flush()
        setStopped(true)
      },
      broke: () => {
        clearTimeout(grace)
        if (settling && pending.length > 0) flush()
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
  }, [service, limit, active])

  return { entries, failure, stopped, liveFrom }
}
