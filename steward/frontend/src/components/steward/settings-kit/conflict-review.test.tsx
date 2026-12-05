import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { ConflictReview, type ConflictItem } from "@/components/steward/settings-kit/conflict-review"
import { NumberSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { ConfigDocument, GameData } from "@/lib/api"
import { clearDraft, draftRevision, draftValue, setDraftValue } from "@/lib/drafts"
import { words } from "@/lib/query-fixtures"
import { useSettingGroup } from "@/lib/use-setting-group"

const GAME: GameData = { version: "26.2", datapacks: [], registries: {}, tags: {}, worlds: {} }

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } })
}

function doc(over: Partial<ConfigDocument>): ConfigDocument {
  return {
    service: "smp",
    name: "tunnel-miner",
    path: "smp/tunnel-miner",
    label: "tunnel-miner",
    live: true,
    readable: true,
    writable: true,
    revision: "rev-1",
    values: {},
    overriddenPaths: [],
    environment: [],
    environmentOverrides: {},
    ...over,
  }
}

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  clearDraft("smp/tunnel-miner")
})

function EnvForm() {
  const group = useSettingGroup("smp/tunnel-miner")
  return (
    <SettingsWorkspace title="Gameplay" groups={[group]}>
      <NumberSetting group={group} path="time-factor" />
    </SettingsWorkspace>
  )
}

const conflictAt = (path: string, draft: number): ConflictItem => ({
  groupId: "smp/tunnel-miner",
  revision: "rev-2",
  path,
  latest: 1,
  draft,
})
const drawReview = (conflicts: ConflictItem[]) => (
  <ConflictReview
    conflicts={conflicts}
    open
    onOpenChange={() => {}}
    triggerRef={{ current: null }}
    fallbackFocusIds={[]}
  />
)

describe("ConflictReview", () => {
  it("blocks a save on a stale draft until the conflict review applies the draft onto the latest revision", async () => {
    setDraftValue("smp/tunnel-miner", "time-factor", 0.5, "rev-1")
    const sent: unknown[] = []
    vi.stubGlobal(
      "fetch",
      vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
        const url = typeof input === "string" ? input : input instanceof URL ? input.pathname : input.url
        if (url === "/api/setting-groups/smp/tunnel-miner") {
          if (init?.method === "PUT") {
            sent.push(typeof init.body === "string" ? JSON.parse(init.body) : init.body)
            const saved = doc({ revision: "rev-3", values: { "time-factor": 0.5 } })
            return Promise.resolve(json({ document: saved, reload: { status: "APPLIED", message: words("Applied.") } }))
          }
          return Promise.resolve(json(doc({ revision: "rev-2", values: { "time-factor": 0.25 } })))
        }
        return Promise.resolve(json(GAME))
      }),
    )
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={queryClient}>
        <EnvForm />
      </QueryClientProvider>,
    )

    const review = await screen.findByRole("button", { name: "Review conflict" })
    expect(screen.getByRole("button", { name: "Save" })).toHaveProperty("disabled", true)
    fireEvent.click(review)
    const item = await screen.findByRole("region", { name: "Mining time multiplier" })
    expect(item.textContent).toContain("0.25")
    expect(item.textContent).toContain("0.5")
    fireEvent.click(screen.getByRole("button", { name: "Apply my draft" }))

    await waitFor(() => expect(screen.queryByRole("button", { name: "Review conflict" })).toBeNull())
    expect(draftValue("smp/tunnel-miner", "time-factor")).toBe(0.5)
    const save = screen.getByRole("button", { name: "Save" })
    expect(save).toHaveProperty("disabled", false)
    fireEvent.click(save)
    await waitFor(() => expect(sent).toEqual([{ revision: "rev-2", changes: { "time-factor": 0.5 } }]))
  })

  it("offers the conflict review once a save is refused because someone saved first", async () => {
    setDraftValue("smp/tunnel-miner", "time-factor", 0.5, "rev-1")
    let revision = "rev-1"
    vi.stubGlobal(
      "fetch",
      vi.fn((_input: RequestInfo | URL, init?: RequestInit) => {
        if (init?.method === "PUT") {
          revision = "rev-2"
          return Promise.resolve(json({ error: "Someone saved first." }, 409))
        }
        const values = revision === "rev-1" ? {} : { "time-factor": 0.25 }
        return Promise.resolve(json(doc({ revision, values })))
      }),
    )
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
    render(
      <QueryClientProvider client={queryClient}>
        <EnvForm />
      </QueryClientProvider>,
    )

    const save = await screen.findByRole("button", { name: "Save" })
    await waitFor(() => expect(save).toHaveProperty("disabled", false))
    fireEvent.click(save)

    fireEvent.click(await screen.findByRole("button", { name: "Review conflict" }))
    const item = await screen.findByRole("region", { name: "Mining time multiplier" })
    expect(item.textContent).toContain("0.25")
    expect(item.textContent).toContain("0.5")
  })

  it("drops a stale draft when the conflict review keeps the latest saved value", async () => {
    setDraftValue("smp/tunnel-miner", "time-factor", 0.5, "rev-1")
    vi.stubGlobal(
      "fetch",
      vi.fn(() => Promise.resolve(json(doc({ revision: "rev-2", values: { "time-factor": 0.25 } })))),
    )
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={queryClient}>
        <EnvForm />
      </QueryClientProvider>,
    )

    fireEvent.click(await screen.findByRole("button", { name: "Review conflict" }))
    fireEvent.click(await screen.findByRole("button", { name: "Use latest saved" }))

    await waitFor(() => expect(draftValue("smp/tunnel-miner", "time-factor")).toBeUndefined())
    expect(screen.queryByRole("button", { name: "Review conflict" })).toBeNull()
    expect(screen.getByDisplayValue("0.25")).toBeTruthy()
    await waitFor(() => expect(document.activeElement).toBe(screen.getByRole("heading", { name: "Gameplay" })))
  })

  it("asks again about a setting edited after its draft was applied", () => {
    setDraftValue("smp/tunnel-miner", "time-factor", 0.5, "rev-1")
    setDraftValue("smp/tunnel-miner", "range", 4, "rev-1")
    const { rerender } = render(drawReview([conflictAt("time-factor", 0.5), conflictAt("range", 4)]))
    fireEvent.click(screen.getAllByRole("button", { name: "Apply my draft" })[0])
    expect(screen.getAllByRole("button", { name: "Apply my draft" })).toHaveLength(1)

    rerender(drawReview([conflictAt("time-factor", 0.75), conflictAt("range", 4)]))
    expect(screen.getAllByRole("button", { name: "Apply my draft" })).toHaveLength(2)
    fireEvent.click(screen.getAllByRole("button", { name: "Apply my draft" })[1])
    expect(draftRevision("smp/tunnel-miner")).toBe("rev-1")
  })
})
