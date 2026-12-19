import { keepPreviousData, useQuery } from "@tanstack/react-query"

import { api, type IdentityLookup, type PersonIdentity } from "@/lib/api"
import { SECOND, keys } from "@/lib/query-keys"

export type PersonLookupKind = "discord" | "minecraft"

const MAX_BATCH_SIZE = 50
const IDENTITY_STALE_TIME = 5 * 60 * SECOND
const DISCORD_ID = /^\d{1,32}$/
const UUID = /^([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}|[0-9a-f]{32})$/i

export function plainUuid(uuid: string): string {
  return uuid.replace(/-/g, "").toLowerCase()
}

function isValidLookupId(kind: PersonLookupKind, id: string): boolean {
  return kind === "discord" ? DISCORD_ID.test(id) : UUID.test(id)
}

type PendingLookup = {
  kind: PersonLookupKind
  id: string
  resolve: (identity: PersonIdentity | null) => void
  reject: (error: unknown) => void
}

let queue: PendingLookup[] = []
let flushScheduled = false

function flushQueue() {
  flushScheduled = false
  const pending = queue
  queue = []
  if (pending.length === 0) return

  const byKey = new Map<string, PendingLookup[]>()
  const entries: Array<{ kind: PersonLookupKind; id: string; key: string }> = []
  for (const request of pending) {
    const normalized = request.kind === "minecraft" ? plainUuid(request.id) : request.id
    const key = `${request.kind}:${normalized}`
    const existing = byKey.get(key)
    if (existing) {
      existing.push(request)
    } else {
      byKey.set(key, [request])
      entries.push({ kind: request.kind, id: request.id, key })
    }
  }

  for (let start = 0; start < entries.length; start += MAX_BATCH_SIZE) {
    const chunk = entries.slice(start, start + MAX_BATCH_SIZE)
    void runChunk(chunk, byKey)
  }
}

async function runChunk(
  chunk: Array<{ kind: PersonLookupKind; id: string; key: string }>,
  byKey: Map<string, PendingLookup[]>,
) {
  const discordIds: string[] = []
  const mcUuids: string[] = []
  for (const entry of chunk) {
    if (entry.kind === "discord") discordIds.push(entry.id)
    else mcUuids.push(entry.id)
  }
  const params = new URLSearchParams()
  if (discordIds.length > 0) params.set("discord", discordIds.join(","))
  if (mcUuids.length > 0) params.set("mc", mcUuids.join(","))

  try {
    const response = await api<IdentityLookup>(`/api/people/lookup?${params}`)
    const byDiscord = new Map<string, PersonIdentity>()
    const byMinecraft = new Map<string, PersonIdentity>()
    for (const item of response.items) {
      byDiscord.set(item.discordId, item)
      if (item.minecraftUuid !== undefined) {
        byMinecraft.set(plainUuid(item.minecraftUuid), item)
      }
    }
    for (const entry of chunk) {
      const match =
        entry.kind === "discord" ? (byDiscord.get(entry.id) ?? null) : (byMinecraft.get(plainUuid(entry.id)) ?? null)
      for (const waiter of byKey.get(entry.key) ?? []) {
        waiter.resolve(match)
      }
    }
  } catch (error) {
    for (const entry of chunk) {
      for (const waiter of byKey.get(entry.key) ?? []) {
        waiter.reject(error)
      }
    }
  }
}

function enqueueLookup(kind: PersonLookupKind, id: string): Promise<PersonIdentity | null> {
  if (!isValidLookupId(kind, id)) return Promise.resolve(null)
  return new Promise<PersonIdentity | null>((resolve, reject) => {
    queue.push({ kind, id, resolve, reject })
    if (!flushScheduled) {
      flushScheduled = true
      queueMicrotask(flushQueue)
    }
  })
}

/** Resolves one person identity through a microtask batcher decoupled from `Topic.PEOPLE`. */
export function usePersonIdentity(kind: PersonLookupKind, id: string | undefined, enabled = true) {
  const trimmed = (id ?? "").trim()
  const cacheId = kind === "minecraft" ? plainUuid(trimmed) : trimmed
  return useQuery({
    queryKey: keys.personIdentity(kind, cacheId),
    queryFn: () => enqueueLookup(kind, trimmed),
    staleTime: IDENTITY_STALE_TIME,
    refetchOnWindowFocus: false,
    enabled: enabled && trimmed !== "",
  })
}

/** Searches compact person identities server-side for pickers without loading the full roster. */
export function usePersonSearch(q: string, enabled = true) {
  const trimmed = q.trim()
  return useQuery({
    queryKey: keys.personSearch(trimmed),
    queryFn: () => api<IdentityLookup>(`/api/people/lookup?q=${encodeURIComponent(trimmed)}&limit=20`),
    select: (data) => data.items,
    staleTime: 60 * SECOND,
    refetchOnWindowFocus: false,
    placeholderData: keepPreviousData,
    enabled,
  })
}
