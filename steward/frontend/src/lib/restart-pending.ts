import { useEffect, useSyncExternalStore } from "react"

import { api, type Service } from "@/lib/api"

/**
 * The services whose saved settings or plugin files wait for a restart, each with the container start it saw at the
 * save, kept in `sessionStorage` so a reload still shows them. A service whose container start differs has applied it.
 * The marks compare the server's own start times only, so a browser clock that runs late or early never clears one.
 */
const STORAGE_KEY = "steward.restart-pending.v2"

/** The mark of a save whose container start is not read yet. The next start the page sees becomes its start. */
export const START_UNKNOWN = "?"

/** The mark of a save while the container did not run. Any start after it applies the save. */
const NOT_RUNNING = ""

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

function setMark(service: string, startedAt: string) {
  write({ ...marks, [service]: startedAt })
}

/**
 * Marks `service` as waiting for a restart, and reads the container start it runs on now from the server. A mark whose
 * read fails keeps waiting for the next start the page sees.
 */
export function markRestartPending(service: string) {
  setMark(service, START_UNKNOWN)
  api<Service>(`/api/services/${encodeURIComponent(service)}`)
    .then((current) => {
      if (marks[service] === START_UNKNOWN) setMark(service, current.startedAt ?? NOT_RUNNING)
    })
    .catch(() => undefined)
}

function clearRestartPending(service: string) {
  if (!(service in marks)) return
  const { [service]: _, ...rest } = marks
  write(rest)
}

/** Whether a service waits for a restart: it has a mark, and its container start is still the one the mark saw. */
export function restartPending(mark: string | undefined, startedAt: string | undefined): boolean {
  if (mark === undefined) return false
  if (mark === START_UNKNOWN || startedAt === undefined) return true
  return startedAt === mark
}

/** Whether `service` waits for a restart, and drops the mark once its container started again. */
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
    if (mark === START_UNKNOWN && startedAt !== undefined) setMark(service, startedAt)
    else if (mark !== undefined && !pending) clearRestartPending(service)
  }, [mark, pending, service, startedAt])
  return pending
}
