import { useEffect, useSyncExternalStore } from "react"

/**
 * The services whose saved settings or plugin files wait for a restart, with when each was saved, kept in
 * `sessionStorage` so a reload still shows them. A service that started after the save has applied it.
 */
const STORAGE_KEY = "steward.restart-pending.v1"

const listeners = new Set<() => void>()
let marks: Readonly<Record<string, string>> = read()

function read(): Record<string, string> {
  if (typeof window === "undefined") return {}
  try {
    const parsed: unknown = JSON.parse(window.sessionStorage.getItem(STORAGE_KEY) ?? "{}")
    if (typeof parsed !== "object" || parsed === null) return {}
    return Object.fromEntries(
      Object.entries(parsed).filter((entry): entry is [string, string] => typeof entry[1] === "string"),
    )
  } catch {
    return {}
  }
}

function write(next: Record<string, string>) {
  marks = next
  try {
    window.sessionStorage.setItem(STORAGE_KEY, JSON.stringify(next))
  } catch {
    // Storage may be full or off. The mark still holds for this tab.
  }
  for (const listener of listeners) listener()
}

/** Marks `service` as waiting for a restart from now. */
export function markRestartPending(service: string, at: Date = new Date()) {
  write({ ...marks, [service]: at.toISOString() })
}

function clearRestartPending(service: string) {
  if (!(service in marks)) return
  const { [service]: _, ...rest } = marks
  write(rest)
}

/** Whether `service` waits for a restart: it has a mark, and it has not started since. */
export function restartPending(mark: string | undefined, startedAt: string | undefined): boolean {
  if (mark === undefined) return false
  return startedAt === undefined || Date.parse(startedAt) <= Date.parse(mark)
}

/** Whether `service` waits for a restart, and drops the mark once the service started after it. */
export function useRestartPending(service: string, startedAt: string | undefined): boolean {
  const mark = useSyncExternalStore(
    (listener) => {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    () => marks[service],
  )
  const pending = restartPending(mark, startedAt)
  useEffect(() => {
    if (mark !== undefined && !pending) clearRestartPending(service)
  }, [mark, pending, service])
  return pending
}
