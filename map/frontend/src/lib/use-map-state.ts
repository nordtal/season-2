import { useCallback, useEffect, useRef, useState } from "react"
import type { LivePlayer, WorldDocument } from "./types"
import { isLivePlayerList, isWorldDocument } from "./types"

export interface MapStateOptions {
  onUnauthorized?: () => void
}

export interface MapStateResult {
  status: "loading" | "ready" | "error"
  world: WorldDocument | null
  players: LivePlayer[]
  reload: () => void
}

const DISCONNECT_CLEAR_MS = 30_000
const RECONNECT_BASE_MS = 1000
const RECONNECT_MAX_MS = 30_000

/** Normalizes optional nullable fields omitted by Gson serialization at the final border tier. */
export function normalizeWorldDocument(doc: WorldDocument): WorldDocument {
  return {
    ...doc,
    border: doc.border ?? null,
    nextBorder: doc.nextBorder ?? null,
    progress: doc.progress ?? null,
    icons: doc.icons ?? null,
  }
}

/** Loads the Overworld document and applies live world and player events over SSE with automatic reconnect. */
export function useMapState(options?: MapStateOptions): MapStateResult {
  const onUnauthorized = options?.onUnauthorized
  const onUnauthorizedRef = useRef(onUnauthorized)
  useEffect(() => {
    onUnauthorizedRef.current = onUnauthorized
  }, [onUnauthorized])

  const [status, setStatus] = useState<"loading" | "ready" | "error">("loading")
  const [world, setWorld] = useState<WorldDocument | null>(null)
  const [players, setPlayers] = useState<LivePlayer[]>([])
  const staleTimerRef = useRef<number | null>(null)
  const reconnectTimerRef = useRef<number | null>(null)
  const controllerRef = useRef<AbortController | null>(null)

  const fetchWorld = useCallback(() => {
    controllerRef.current?.abort()
    const controller = new AbortController()
    controllerRef.current = controller

    void fetch("/api/map/world", { cache: "no-store", signal: controller.signal })
      .then(async (response) => {
        if (response.status === 401 || response.status === 403) {
          onUnauthorizedRef.current?.()
          throw new Error(`HTTP ${response.status}`)
        }
        if (!response.ok) {
          throw new Error(`HTTP ${response.status}`)
        }
        const raw: unknown = await response.json()
        if (!isWorldDocument(raw)) {
          throw new Error("Invalid world payload")
        }
        return normalizeWorldDocument(raw)
      })
      .then((doc) => {
        if (controller.signal.aborted) return
        setWorld(doc)
        setStatus("ready")
      })
      .catch(() => {
        if (controller.signal.aborted) return
        setStatus((current) => (current === "ready" ? "ready" : "error"))
      })
  }, [])

  const reload = useCallback(() => {
    setStatus((current) => (current === "ready" ? "ready" : "loading"))
    fetchWorld()
  }, [fetchWorld])

  useEffect(() => {
    fetchWorld()
    return () => {
      controllerRef.current?.abort()
    }
  }, [fetchWorld])

  useEffect(() => {
    if (status !== "ready" || typeof EventSource === "undefined") {
      return undefined
    }

    let disposed = false
    let activeSource: EventSource | null = null
    let reconnectAttempt = 0
    let checkedAuthThisDisconnect = false

    const clearStaleTimer = () => {
      if (staleTimerRef.current !== null) {
        window.clearTimeout(staleTimerRef.current)
        staleTimerRef.current = null
      }
    }

    const clearReconnectTimer = () => {
      if (reconnectTimerRef.current !== null) {
        window.clearTimeout(reconnectTimerRef.current)
        reconnectTimerRef.current = null
      }
    }

    const markHealthy = () => {
      reconnectAttempt = 0
      checkedAuthThisDisconnect = false
      clearStaleTimer()
      clearReconnectTimer()
    }

    const onWorld = (event: Event) => {
      if (!(event instanceof MessageEvent) || typeof event.data !== "string") {
        return
      }
      markHealthy()
      try {
        const parsed: unknown = JSON.parse(event.data)
        if (isWorldDocument(parsed)) {
          setWorld(normalizeWorldDocument(parsed))
        }
      } catch {
        // Ignore malformed SSE frames.
      }
    }

    const onPlayers = (event: Event) => {
      if (!(event instanceof MessageEvent) || typeof event.data !== "string") {
        return
      }
      markHealthy()
      try {
        const parsed: unknown = JSON.parse(event.data)
        if (isLivePlayerList(parsed)) {
          setPlayers(parsed)
        }
      } catch {
        // Ignore malformed SSE frames.
      }
    }

    const scheduleReconnect = () => {
      if (disposed || reconnectTimerRef.current !== null) {
        return
      }
      const delay = Math.min(RECONNECT_BASE_MS * 2 ** reconnectAttempt, RECONNECT_MAX_MS)
      reconnectAttempt += 1
      reconnectTimerRef.current = window.setTimeout(() => {
        reconnectTimerRef.current = null
        checkedAuthThisDisconnect = false
        connect()
      }, delay)
    }

    const connect = () => {
      if (disposed) return
      activeSource?.close()
      const source = new EventSource("/api/map/live")
      activeSource = source

      source.addEventListener("open", markHealthy)
      source.addEventListener("world", onWorld)
      source.addEventListener("players", onPlayers)
      source.addEventListener("error", () => {
        if (disposed || activeSource !== source) {
          return
        }
        if (!checkedAuthThisDisconnect) {
          checkedAuthThisDisconnect = true
          onUnauthorizedRef.current?.()
        }
        if (staleTimerRef.current === null) {
          staleTimerRef.current = window.setTimeout(() => {
            setPlayers([])
            staleTimerRef.current = null
          }, DISCONNECT_CLEAR_MS)
        }
        if (source.readyState === EventSource.CLOSED) {
          source.close()
          activeSource = null
          scheduleReconnect()
        }
      })
    }

    connect()

    return () => {
      disposed = true
      clearStaleTimer()
      clearReconnectTimer()
      activeSource?.close()
      activeSource = null
    }
  }, [status])

  return { status, world, players, reload }
}
