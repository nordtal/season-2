import { describe, expect, it, vi } from "vitest"

import { CHUNK_RELOAD_COOLDOWN_MS, CHUNK_RELOAD_KEY, installChunkReloadGuard } from "@/lib/chunk-reload"

function memoryStorage(): Storage {
  const map = new Map<string, string>()
  return {
    get length() {
      return map.size
    },
    clear: () => map.clear(),
    getItem: (key) => map.get(key) ?? null,
    key: (index) => [...map.keys()][index] ?? null,
    removeItem: (key) => {
      map.delete(key)
    },
    setItem: (key, value) => {
      map.set(key, value)
    },
  }
}

describe("installChunkReloadGuard", () => {
  it("reloads once within the cooldown window and recovers again after the cooldown elapses", () => {
    const target = new EventTarget()
    const storage = memoryStorage()
    const reload = vi.fn<() => void>()
    let clock = 1_000_000
    const uninstall = installChunkReloadGuard({ target, storage, reload, now: () => clock })

    const first = new Event("vite:preloadError", { cancelable: true })
    target.dispatchEvent(first)

    expect(first.defaultPrevented).toBe(true)
    expect(storage.getItem(CHUNK_RELOAD_KEY)).toBe("1000000")
    expect(reload).toHaveBeenCalledTimes(1)

    clock += CHUNK_RELOAD_COOLDOWN_MS - 1
    const second = new Event("vite:preloadError", { cancelable: true })
    target.dispatchEvent(second)

    expect(second.defaultPrevented).toBe(false)
    expect(reload).toHaveBeenCalledTimes(1)

    clock += 1
    const third = new Event("vite:preloadError", { cancelable: true })
    target.dispatchEvent(third)

    expect(third.defaultPrevented).toBe(true)
    expect(storage.getItem(CHUNK_RELOAD_KEY)).toBe(String(1_000_000 + CHUNK_RELOAD_COOLDOWN_MS))
    expect(reload).toHaveBeenCalledTimes(2)

    uninstall()
  })

  it("stops listening after uninstall", () => {
    const target = new EventTarget()
    const storage = memoryStorage()
    const reload = vi.fn<() => void>()
    const uninstall = installChunkReloadGuard({ target, storage, reload })
    uninstall()

    const event = new Event("vite:preloadError", { cancelable: true })
    target.dispatchEvent(event)

    expect(event.defaultPrevented).toBe(false)
    expect(reload).not.toHaveBeenCalled()
  })

  it("does not reload when sessionStorage throws", () => {
    const target = new EventTarget()
    const reload = vi.fn<() => void>()
    const brokenStorage = {
      getItem: () => {
        throw new Error("storage blocked")
      },
      setItem: () => {
        throw new Error("storage blocked")
      },
    }
    const uninstall = installChunkReloadGuard({ target, storage: brokenStorage, reload })

    const event = new Event("vite:preloadError", { cancelable: true })
    target.dispatchEvent(event)

    expect(event.defaultPrevented).toBe(false)
    expect(reload).not.toHaveBeenCalled()

    uninstall()
  })
})
