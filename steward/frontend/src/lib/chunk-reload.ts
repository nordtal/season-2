export const CHUNK_RELOAD_KEY = "steward.chunk-reload"
export const CHUNK_RELOAD_COOLDOWN_MS = 30_000

type ReloadOptions = {
  storage?: Pick<Storage, "getItem" | "setItem">
  reload?: () => void
  target?: Pick<EventTarget, "addEventListener" | "removeEventListener">
  now?: () => number
}

/**
 * Reloads once per cooldown window when Vite reports a stale chunk hash after a release, preventing reload loops while letting long-lived tabs recover across later deploys.
 */
export function installChunkReloadGuard(options: ReloadOptions = {}): () => void {
  const target = options.target ?? window
  const reload = options.reload ?? (() => window.location.reload())
  const now = options.now ?? (() => Date.now())
  const listener = (event: Event) => {
    let storage: Pick<Storage, "getItem" | "setItem"> | undefined = options.storage
    if (!storage) {
      try {
        storage = window.sessionStorage
      } catch {
        return
      }
    }
    const timestamp = now()
    try {
      const previous = storage.getItem(CHUNK_RELOAD_KEY)
      if (previous !== null) {
        const elapsed = timestamp - Number(previous)
        if (Number.isFinite(elapsed) && elapsed >= 0 && elapsed < CHUNK_RELOAD_COOLDOWN_MS) return
      }
      storage.setItem(CHUNK_RELOAD_KEY, String(timestamp))
    } catch {
      return
    }
    event.preventDefault()
    reload()
  }
  target.addEventListener("vite:preloadError", listener)
  return () => target.removeEventListener("vite:preloadError", listener)
}
