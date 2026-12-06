import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { act, cleanup, renderHook, waitFor } from "@testing-library/react"
import type { ReactNode } from "react"
import { toast } from "sonner"
import { afterEach, describe, expect, it, vi } from "vitest"

import { clearDraft, draftRevision, draftValue, setDraftValue } from "@/lib/drafts"
import { keys } from "@/lib/query-keys"
import { configSaved, words } from "@/lib/query-fixtures"
import { documentOf } from "@/lib/setting-fixtures"
import { unreadFile, type GroupId } from "@/lib/setting-groups"
import type { JsonObject } from "@/lib/setting-rules"
import { combined, useSettingGroup } from "@/lib/use-setting-group"

const ID = "smp/deaths-and-graves"
const BOARDS = "smp/boards"
const WALLS = "smp/custom-border"
const STEWARD = "steward/steward"

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } })
}

function backend(put: (body: unknown) => Response | Promise<Response>, id: GroupId = ID, held?: JsonObject) {
  const url = `/api/setting-groups/${id}`
  const puts: unknown[] = []
  vi.stubGlobal(
    "fetch",
    vi.fn<(url: string, init?: { method?: string; body?: string }) => Promise<Response>>(async (asked, init) => {
      if (asked !== url) throw new Error(`the hook asked for ${asked}, which this test did not expect`)
      if (init?.method !== "PUT") return json(documentOf(id, held))
      const body: unknown = JSON.parse(init.body ?? "null")
      puts.push(body)
      return put(body)
    }),
  )
  return puts
}

function mountGroup<G extends GroupId>(id: G) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
  const wrapper = ({ children }: { children: ReactNode }) => (
    <QueryClientProvider client={client}>{children}</QueryClientProvider>
  )
  return renderHook(() => useSettingGroup(id), { wrapper })
}

function mount() {
  return mountGroup(ID)
}

afterEach(() => {
  cleanup()
  clearDraft(ID)
  clearDraft(BOARDS)
  clearDraft(WALLS)
  clearDraft(STEWARD)
  vi.unstubAllGlobals()
})

describe("useSettingGroup", () => {
  it("holds a changed value in the draft, marks it as differing from its default and drops it when set back", async () => {
    backend(() => json(configSaved(documentOf(ID))))
    const { result } = mount()
    await waitFor(() => expect(result.current.loading).toBe(false))
    expect(result.current.get("death-penalty")).toBe(5)
    expect(result.current.differs("death-penalty")).toBe(false)

    act(() => result.current.set("death-penalty", 8))
    expect(result.current.get("death-penalty")).toBe(8)
    expect(result.current.changes).toBe(1)
    expect(result.current.differs("death-penalty")).toBe(true)

    act(() => result.current.reset("death-penalty"))
    expect(result.current.changes).toBe(0)
    expect(result.current.differs("death-penalty")).toBe(false)
  })

  it("saves only the changed values as their types with the revision it read, then clears the draft", async () => {
    const puts = backend(() => json(configSaved(documentOf(ID, { "death-penalty": 8 }, "r2"))))
    const { result } = mount()
    await waitFor(() => expect(result.current.loading).toBe(false))

    act(() => result.current.set("death-penalty", 8))
    act(() => result.current.save())

    await waitFor(() => expect(result.current.changes).toBe(0))
    expect(puts).toEqual([{ revision: "r1", changes: { "death-penalty": 8 } }])
  })

  it("saves a draft restored without a revision against the revision it first read, so a later save conflicts", async () => {
    let revision = "r1"
    const puts: unknown[] = []
    vi.stubGlobal(
      "fetch",
      vi.fn<(url: string, init?: { method?: string; body?: string }) => Promise<Response>>(async (_asked, init) => {
        if (init?.method !== "PUT") return json(documentOf(ID, {}, revision))
        puts.push(JSON.parse(init.body ?? "null"))
        return json(configSaved(documentOf(ID, { "death-penalty": 8 }, "r9")))
      }),
    )
    setDraftValue(ID, "death-penalty", 8)
    expect(draftRevision(ID)).toBeUndefined()
    const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
    const { result } = renderHook(() => useSettingGroup(ID), {
      wrapper: ({ children }: { children: ReactNode }) => (
        <QueryClientProvider client={client}>{children}</QueryClientProvider>
      ),
    })
    await waitFor(() => expect(result.current.loading).toBe(false))
    expect(draftRevision(ID)).toBe("r1")

    revision = "r2"
    await act(() => client.invalidateQueries({ queryKey: keys.config(ID) }))
    await waitFor(() => expect(result.current.document?.revision).toBe("r2"))
    act(() => result.current.save())

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(puts).toEqual([{ revision: "r1", changes: { "death-penalty": 8 } }])
  })

  it("names the control of a rule the browser checks, and one SaveBar leads to it", async () => {
    backend(() => json(configSaved(documentOf(ID))))
    const { result } = mount()
    await waitFor(() => expect(result.current.loading).toBe(false))

    act(() => result.current.set("death-penalty", -1))

    expect(result.current.errorAt("death-penalty")).toBe("Default death penalty must not be negative.")
    const bar = combined([result.current])
    expect(bar.errorField).toBe(`${ID}:death-penalty`)
    expect(bar.error).toBe("Default death penalty must not be negative.")
  })

  it("puts a refused save's rule on the field it names until the draft changes", async () => {
    backend(() =>
      json(
        {
          error: "Not saved.",
          code: "SETTINGS_REFUSED",
          refusal: { setting: "death-causes-listed", entries: [0], rule: "KNOWN", value: "minecraft:nothing" },
        },
        422,
      ),
    )
    const { result } = mount()
    await waitFor(() => expect(result.current.loading).toBe(false))

    act(() => result.current.set("death-causes-listed", ["minecraft:nothing"]))
    act(() => result.current.save())

    await waitFor(() => expect(result.current.errors).toHaveLength(1))
    expect(result.current.errors[0]?.id).toBe(`${ID}:death-causes-listed`)
    expect(result.current.changes).toBe(1)

    act(() => result.current.set("death-causes-listed", ["minecraft:lava"]))
    expect(result.current.errors).toEqual([])
  })

  it("never marks an added list record's field as differing and never corrupts the list when reset", async () => {
    backend(() => json(configSaved(documentOf(BOARDS))), BOARDS)
    const { result } = mountGroup(BOARDS)
    await waitFor(() => expect(result.current.loading).toBe(false))

    const existing = result.current.get("boards")
    const added = { kind: "AURA", world: "nordtal", x: 12, y: 64, z: -8, yaw: 0 }
    const addedIndex = existing.length
    act(() => result.current.write("boards", [...existing, added]))
    expect(result.current.differs(`boards.${addedIndex}.x`)).toBe(false)

    act(() => result.current.reset(`boards.${addedIndex}.x`))
    expect(Array.isArray(result.current.get("boards"))).toBe(true)
    expect(result.current.get("boards")).toEqual([...existing, added])
  })

  it("resets a nested list-record field that has a default through the list leaf without writing a non-leaf key", async () => {
    const puts = backend(() => json(configSaved(documentOf(WALLS))), WALLS)
    const { result } = mountGroup(WALLS)
    await waitFor(() => expect(result.current.loading).toBe(false))

    const firstWorld = result.current.defaults.worlds[0]
    if (firstWorld === undefined) return
    act(() => result.current.write("worlds.0.enabled", !firstWorld.enabled))
    expect(result.current.differs("worlds.0.enabled")).toBe(true)

    act(() => result.current.reset("worlds.0.enabled"))
    expect(Array.isArray(result.current.get("worlds"))).toBe(true)
    expect(result.current.get("worlds")[0]?.enabled).toBe(firstWorld.enabled)
    expect(result.current.changes).toBe(0)
    expect(puts).toEqual([])
  })

  it("keeps edits typed while a save is in flight", async () => {
    let finish: ((response: Response) => void) | undefined
    backend(
      () =>
        new Promise<Response>((resolve) => {
          finish = resolve
        }),
    )
    const { result } = mount()
    await waitFor(() => expect(result.current.loading).toBe(false))

    act(() => result.current.set("death-penalty", 8))
    act(() => result.current.save())
    await waitFor(() => expect(result.current.saving).toBe(true))

    act(() => result.current.set("death-penalty", 9))
    act(() => result.current.set("grave-max-age-hours", 48))

    act(() => finish?.(json(configSaved(documentOf(ID, { "death-penalty": 8 }, "r2")))))
    await waitFor(() => expect(result.current.saving).toBe(false))

    expect(result.current.get("death-penalty")).toBe(9)
    expect(result.current.get("grave-max-age-hours")).toBe(48)
    expect(result.current.changes).toBe(2)
  })

  it("surfaces a non-refusal save failure without blocking a retry", async () => {
    let fail = true
    const puts = backend(() =>
      fail ? json({ error: "Bad gateway." }, 502) : json(configSaved(documentOf(ID, { "death-penalty": 8 }, "r2"))),
    )
    const { result } = mount()
    await waitFor(() => expect(result.current.loading).toBe(false))

    act(() => result.current.set("death-penalty", 8))
    act(() => result.current.save())
    await waitFor(() => expect(result.current.saveError).toBe("Bad gateway."))

    const bar = combined([result.current])
    expect(bar.error).toBeNull()
    expect(bar.saveError).toBe("Bad gateway.")

    fail = false
    act(() => result.current.save())
    await waitFor(() => expect(result.current.changes).toBe(0))
    expect(puts).toHaveLength(2)
  })

  it("drops a draft value reverted back to the stored value during a failed save", async () => {
    let finish: ((response: Response) => void) | undefined
    backend(
      () =>
        new Promise<Response>((resolve) => {
          finish = resolve
        }),
    )
    const { result } = mount()
    await waitFor(() => expect(result.current.loading).toBe(false))

    act(() => result.current.set("death-penalty", 8))
    act(() => result.current.save())
    await waitFor(() => expect(result.current.saving).toBe(true))

    // Revert back to the stored value (5) while the save is in flight.
    act(() => result.current.set("death-penalty", 5))
    act(() => finish?.(json({ error: "Bad gateway." }, 502)))
    await waitFor(() => expect(result.current.saving).toBe(false))

    expect(result.current.get("death-penalty")).toBe(5)
    expect(result.current.changes).toBe(0)
  })

  it("reports environment-overridden paths from the loaded document", async () => {
    const doc = { ...documentOf(ID), environment: ["death-penalty"] }
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => json(doc)),
    )
    const { result } = mount()
    await waitFor(() => expect(result.current.loading).toBe(false))

    expect(result.current.environmentOverridden("death-penalty")).toBe(true)
    expect(result.current.environmentOverridden("grave-max-age-hours")).toBe(false)
  })

  it("scopes changes, errors, save, and discard to visible paths without touching hidden draft keys", async () => {
    const puts = backend(
      () => json(configSaved(documentOf(STEWARD, { update: { at: "03:30", days: ["SUNDAY"] } }, "r2"))),
      STEWARD,
      { "http-timeout-seconds": 15, update: { at: "", days: ["SUNDAY"] } },
    )
    setDraftValue(STEWARD, "http-timeout-seconds", -5)

    const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
    const wrapper = ({ children }: { children: ReactNode }) => (
      <QueryClientProvider client={client}>{children}</QueryClientProvider>
    )
    const { result } = renderHook(() => useSettingGroup(STEWARD, { paths: ["update.at", "update.days"] }), { wrapper })
    await waitFor(() => expect(result.current.loading).toBe(false))

    expect(result.current.changes).toBe(0)
    expect(result.current.errors).toEqual([])
    expect(result.current.batchPayload()).toBeNull()

    act(() => result.current.set("update.at", "03:30"))
    expect(result.current.changes).toBe(1)
    expect(result.current.batchPayload()?.request.changes).toEqual({ "update.at": "03:30" })

    act(() => result.current.discard())
    expect(result.current.changes).toBe(0)
    expect(draftValue(STEWARD, "update.at")).toBeUndefined()
    expect(draftValue(STEWARD, "http-timeout-seconds")).toBe(-5)

    act(() => result.current.set("update.at", "03:30"))
    act(() => result.current.save())
    await waitFor(() => expect(result.current.changes).toBe(0))
    expect(puts).toEqual([{ revision: "r1", changes: { "update.at": "03:30" } }])
    expect(draftValue(STEWARD, "http-timeout-seconds")).toBe(-5)
  })

  it("never prunes hidden draft entries when a scoped single or batch save fails", async () => {
    let finish: ((response: Response) => void) | undefined
    backend(
      () =>
        new Promise<Response>((resolve) => {
          finish = resolve
        }),
      STEWARD,
      { "http-timeout-seconds": 15, update: { at: "", days: ["SUNDAY"] } },
    )
    setDraftValue(STEWARD, "http-timeout-seconds", 15)

    const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
    const wrapper = ({ children }: { children: ReactNode }) => (
      <QueryClientProvider client={client}>{children}</QueryClientProvider>
    )
    const { result } = renderHook(() => useSettingGroup(STEWARD, { paths: ["update.at", "update.days"] }), { wrapper })
    await waitFor(() => expect(result.current.loading).toBe(false))

    act(() => result.current.set("update.at", "03:30"))
    act(() => result.current.save())
    await waitFor(() => expect(result.current.saving).toBe(true))

    act(() => result.current.set("update.at", ""))
    act(() => finish?.(json({ error: "Bad gateway." }, 502)))
    await waitFor(() => expect(result.current.saving).toBe(false))

    expect(draftValue(STEWARD, "update.at")).toBeUndefined()
    expect(draftValue(STEWARD, "http-timeout-seconds")).toBe(15)

    act(() => result.current.set("update.at", "03:30"))
    const payload = result.current.batchPayload()
    expect(payload).not.toBeNull()
    act(() => result.current.onBatchStarted(payload!.snapshot))
    act(() => result.current.set("update.at", ""))
    act(() => result.current.onBatchError(new Error("Bad gateway.")))

    expect(draftValue(STEWARD, "update.at")).toBeUndefined()
    expect(draftValue(STEWARD, "http-timeout-seconds")).toBe(15)
  })

  it("surfaces a server refusal for an off-panel field in saveError instead of dropping it", async () => {
    backend(
      () =>
        json(
          {
            error: "Not saved.",
            code: "SETTINGS_REFUSED",
            refusal: { setting: "http-timeout-seconds", entries: [], rule: "POSITIVE", value: null },
          },
          422,
        ),
      STEWARD,
      { "http-timeout-seconds": 15, update: { at: "", days: ["SUNDAY"] } },
    )

    const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
    const wrapper = ({ children }: { children: ReactNode }) => (
      <QueryClientProvider client={client}>{children}</QueryClientProvider>
    )
    const { result } = renderHook(() => useSettingGroup(STEWARD, { paths: ["update.at", "update.days"] }), { wrapper })
    await waitFor(() => expect(result.current.loading).toBe(false))

    act(() => result.current.set("update.at", "03:30"))
    act(() => result.current.save())

    await waitFor(() => expect(result.current.saveError).toBeTruthy())
    expect(result.current.errors).toEqual([])
    expect(result.current.saveError).not.toBe("Not saved.")
    const bar = combined([result.current])
    expect(bar.saveError).toBe(result.current.saveError)

    act(() => result.current.set("update.at", "04:00"))
    expect(result.current.saveError).toBeNull()
  })

  it("still clears the draft and announces the save when unmounted mid-save", async () => {
    const info = vi.spyOn(toast, "info")
    let finish: ((response: Response) => void) | undefined
    backend(
      () =>
        new Promise<Response>((resolve) => {
          finish = resolve
        }),
    )
    const { result, unmount } = mount()
    await waitFor(() => expect(result.current.loading).toBe(false))

    act(() => result.current.set("death-penalty", 8))
    act(() => result.current.save())
    await waitFor(() => expect(result.current.saving).toBe(true))

    unmount()
    finish?.(
      json({
        document: documentOf(ID, { "death-penalty": 8 }, "r2"),
        reload: { status: "RESTART_REQUIRED", message: words("Restart smp.") },
      }),
    )

    await waitFor(() => expect(draftValue(ID, "death-penalty")).toBeUndefined())
    expect(info).toHaveBeenCalledWith("One setting saved.", { description: "Restart smp." })
    info.mockRestore()
  })

  it("clears a stale single-save error when a batch save starts", async () => {
    backend(() => json({ error: "Single save failed." }, 502))
    const { result } = mount()
    await waitFor(() => expect(result.current.loading).toBe(false))

    act(() => result.current.set("death-penalty", 8))
    act(() => result.current.save())
    await waitFor(() => expect(result.current.saveError).toBe("Single save failed."))

    const payload = result.current.batchPayload()
    expect(payload).not.toBeNull()
    act(() => result.current.onBatchStarted(payload!.snapshot))
    expect(result.current.saveError).toBeNull()

    act(() => result.current.onBatchError(new Error("Batch save failed.")))
    expect(result.current.saveError).toBe("Batch save failed.")
  })

  it("prunes failed save drafts against the latest cached stored values instead of stale ones", async () => {
    let finish: ((response: Response) => void) | undefined
    backend(
      () =>
        new Promise<Response>((resolve) => {
          finish = resolve
        }),
    )
    const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
    const wrapper = ({ children }: { children: ReactNode }) => (
      <QueryClientProvider client={client}>{children}</QueryClientProvider>
    )
    const { result } = renderHook(() => useSettingGroup(ID), { wrapper })
    await waitFor(() => expect(result.current.loading).toBe(false))

    act(() => result.current.set("death-penalty", 8))
    act(() => result.current.save())
    await waitFor(() => expect(result.current.saving).toBe(true))

    // Cache moves to 9 before the slow 409 returns, while the user edits the draft to 5.
    client.setQueryData(keys.config(ID), documentOf(ID, { "death-penalty": 9 }, "r2"))
    act(() => result.current.set("death-penalty", 5))
    act(() => finish?.(json({ error: "Conflict." }, 409)))
    await waitFor(() => expect(result.current.saving).toBe(false))

    expect(draftValue(ID, "death-penalty")).toBe(5)
    expect(result.current.get("death-penalty")).toBe(5)
    expect(result.current.changes).toBe(1)

    // Same check for batch error pruning against updated cache.
    const payload = result.current.batchPayload()
    expect(payload).not.toBeNull()
    act(() => result.current.onBatchStarted(payload!.snapshot))
    const onBatchError = result.current.onBatchError
    client.setQueryData(keys.config(ID), documentOf(ID, { "death-penalty": 10 }, "r3"))
    act(() => result.current.set("death-penalty", 9))
    act(() => onBatchError(new Error("Conflict.")))

    expect(draftValue(ID, "death-penalty")).toBe(9)
    expect(result.current.get("death-penalty")).toBe(9)
  })

  it("filters out and clears environment-pinned unreadFile entries", async () => {
    const doc = { ...documentOf(ID), environment: ["death-penalty"] }
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => json(doc)),
    )
    setDraftValue(unreadFile(ID), "row-0:death-penalty", {
      text: "12.5",
      problem: "Must be a whole number.",
      path: "death-penalty",
    })
    const { result } = mount()
    await waitFor(() => expect(result.current.loading).toBe(false))

    expect(result.current.errors).toEqual([])
    expect(result.current.errorAt("death-penalty")).toBeUndefined()
    expect(result.current.unreadDraft("row-0:death-penalty")).toBeUndefined()
    await waitFor(() => expect(draftValue(unreadFile(ID), "row-0:death-penalty")).toBeUndefined())
    clearDraft(unreadFile(ID))
  })
})
