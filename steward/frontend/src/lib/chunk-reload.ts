export const CHUNK_RELOAD_KEY = "steward.chunk-reload"

type ReloadOptions = {
  storage?: Pick<Storage, "getItem" | "setItem">
  reload?: () => void
  target?: Pick<EventTarget, "addEventListener" | "removeEventListener">
}

/**
 * Reloads once when Vite reports a stale chunk hash after a release, guarded by sessionStorage to prevent loops.
 */
export function installChunkReloadGuard(options: ReloadOptions = {}): () => void {
  const target = options.target ?? window
  const reload = options.reload ?? (() => window.location.reload())
  const listener = (event: Event) => {
    let storage: Pick<Storage, "getItem" | "setItem"> | undefined = options.storage
    if (!storage) {
      try {
        storage = window.sessionStorage
      } catch {
        return
      }
    }
    try {
      if (storage.getItem(CHUNK_RELOAD_KEY) === "1") return
      storage.setItem(CHUNK_RELOAD_KEY, "1")
    } catch {
      return
    }
    event.preventDefault()
    reload()
  }
  target.addEventListener("vite:preloadError", listener)
  return () => target.removeEventListener("vite:preloadError", listener)
}
