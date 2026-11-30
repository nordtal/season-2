import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { act, cleanup, renderHook, waitFor } from "@testing-library/react"
import type { ReactNode } from "react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { clearDraft } from "@/lib/drafts"
import { configSaved } from "@/lib/query-fixtures"
import { documentOf } from "@/lib/setting-fixtures"
import { combined, useSettingGroup } from "@/lib/use-setting-group"

const ID = "smp/deaths-and-graves"
const URL = `/api/setting-groups/${ID}`

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } })
}

function backend(put: (body: unknown) => Response) {
  const puts: unknown[] = []
  vi.stubGlobal(
    "fetch",
    vi.fn<(url: string, init?: { method?: string; body?: string }) => Promise<Response>>(async (url, init) => {
      if (url !== URL) throw new Error(`the hook asked for ${url}, which this test did not expect`)
      if (init?.method !== "PUT") return json(documentOf(ID))
      const body: unknown = JSON.parse(init.body ?? "null")
      puts.push(body)
      return put(body)
    }),
  )
  return puts
}

function mount() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
  const wrapper = ({ children }: { children: ReactNode }) => (
    <QueryClientProvider client={client}>{children}</QueryClientProvider>
  )
  return renderHook(() => useSettingGroup(ID), { wrapper })
}

afterEach(() => {
  cleanup()
  clearDraft(ID)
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

  it("names the control of a rule the browser checks, and one SaveBar leads to it", async () => {
    backend(() => json(configSaved(documentOf(ID))))
    const { result } = mount()
    await waitFor(() => expect(result.current.loading).toBe(false))

    act(() => result.current.set("death-penalty", -1))

    expect(result.current.errorAt("death-penalty")).toBe("Death penalty must not be negative.")
    const bar = combined([result.current])
    expect(bar.errorField).toBe(`${ID}:death-penalty`)
    expect(bar.error).toBe("Death penalty must not be negative.")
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
    expect(result.current.errors[0]?.id).toBe(`${ID}:death-causes-listed.0`)
    expect(result.current.changes).toBe(1)

    act(() => result.current.set("death-causes-listed", ["minecraft:lava"]))
    expect(result.current.errors).toEqual([])
  })
})
