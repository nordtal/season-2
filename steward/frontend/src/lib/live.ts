import { useEffect } from "react"
import { useQueryClient, type Query, type QueryClient } from "@tanstack/react-query"

import { api, ApiError, rememberCsrf, type Me } from "@/lib/api"
import type { Topic } from "@/lib/api.gen"
import { setDraftAccount } from "@/lib/drafts"
import { followStream } from "@/lib/event-stream"
import { keys } from "@/lib/query-keys"

export type { Topic }

export const RECONCILE = 60_000

/**
 * Revalidates the shared shell session against `/api/me`.
 * Returns true only when session loss or missing verification is confirmed, leaving transient errors on retry.
 */
export async function revalidateSession(client: QueryClient): Promise<boolean> {
  try {
    const me = await api<Me>("/api/me")
    rememberCsrf(me.csrf)
    setDraftAccount(me.signedIn ? me.id : undefined)
    client.setQueryData(keys.me, me)
    return !me.signedIn || !me.verified
  } catch (error) {
    if (error instanceof ApiError && error.isSignedOut) {
      setDraftAccount(undefined)
      void client.invalidateQueries({ queryKey: keys.me })
      return true
    }
    return false
  }
}

/**
 * Returns the options that make a query live: read again when one of its topics changes, and once a minute anyway.
 */
export function live(...topics: Topic[]) {
  return { meta: { topics }, refetchInterval: RECONCILE } as const
}

function topicsOf(query: Query): readonly unknown[] {
  const topics: unknown = query.meta?.topics
  return Array.isArray(topics) ? topics : []
}

const topicListeners = new Map<Topic, Set<() => void>>()
const reconnectListeners = new Set<() => void>()

/** Subscribes to live change notifications for a single topic outside TanStack Query. */
export function onLiveTopic(topic: Topic, listener: () => void): () => void {
  let set = topicListeners.get(topic)
  if (!set) {
    set = new Set()
    topicListeners.set(topic, set)
  }
  set.add(listener)
  return () => {
    set?.delete(listener)
  }
}

/** Subscribes to live stream reconnects after an interruption. */
export function onLiveReconnect(listener: () => void): () => void {
  reconnectListeners.add(listener)
  return () => {
    reconnectListeners.delete(listener)
  }
}

export function announce(client: ReturnType<typeof useQueryClient>, topic: Topic) {
  void client.invalidateQueries({ predicate: (query) => topicsOf(query).includes(topic) })
  const listeners = topicListeners.get(topic)
  if (listeners) {
    for (const listener of listeners) listener()
  }
}

function isTopicChange(value: unknown): value is { topic: Topic } {
  return typeof value === "object" && value !== null && "topic" in value && typeof value.topic === "string"
}

/**
 * Holds the one live stream while somebody is signed in. Every reconnect reads every live query again, because a change may have passed while the stream was down.
 */
export function useLiveStream(enabled: boolean) {
  const client = useQueryClient()
  useEffect(() => {
    if (!enabled || typeof EventSource === "undefined") return undefined
    let first = true
    return followStream("/api/live", {
      events: {
        change: (data) => {
          const parsed: unknown = JSON.parse(data)
          if (isTopicChange(parsed)) announce(client, parsed.topic)
        },
      },
      opened: () => {
        if (!first) {
          void client.invalidateQueries({ predicate: (query) => topicsOf(query).length > 0 })
          for (const listener of reconnectListeners) listener()
        }
        first = false
      },
      sessionEnded: () => {
        void revalidateSession(client)
      },
      opaqueError: () => revalidateSession(client),
    })
  }, [client, enabled])
}
