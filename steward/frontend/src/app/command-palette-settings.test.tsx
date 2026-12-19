import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

import { CommandPalette } from "@/app/command-palette"
import { resetDrafts, setDraftValue } from "@/lib/drafts"
import {
  useConfigs,
  useDocuments,
  useMessageExamples,
  useMessageSyntax,
  useMessageTexts,
  usePluginFilesOf,
  useRunsPage,
  useServices,
  useTopology,
  useTranslationBlocks,
  useTranslationSearch,
} from "@/lib/queries"
import { usePaymentsPage, usePeoplePage } from "@/lib/queries-access"
import { useAnnouncements } from "@/lib/queries-announcements"
import { useNpcs } from "@/lib/queries-npcs"
import { NETWORK_MAP, queryResult } from "@/lib/query-fixtures"
import { locationOf } from "@/lib/setting-fixtures"
import { leafPaths, nodeAt, settingGroup } from "@/lib/setting-groups"

const navigateSpy = vi.fn<(options: Record<string, unknown>) => void>()
vi.mock("@tanstack/react-router", () => ({ useNavigate: () => navigateSpy }))

vi.mock("@/lib/queries", () => ({
  useRunsPage: vi.fn<typeof useRunsPage>(),
  useConfigs: vi.fn<typeof useConfigs>(),
  useMessageTexts: vi.fn<typeof useMessageTexts>(),
  useTopology: vi.fn<typeof useTopology>(),
  useServices: vi.fn<typeof useServices>(),
  usePluginFilesOf: vi.fn<typeof usePluginFilesOf>(),
  useTranslationBlocks: vi.fn<typeof useTranslationBlocks>(),
  useTranslationSearch: vi.fn<typeof useTranslationSearch>(),
  useDocuments: vi.fn<typeof useDocuments>(),
  useMessageSyntax: vi.fn<typeof useMessageSyntax>(),
  useMessageExamples: vi.fn<typeof useMessageExamples>(),
}))

vi.mock("@/lib/queries-npcs", () => ({ useNpcs: vi.fn<typeof useNpcs>() }))
vi.mock("@/lib/queries-access", () => ({
  usePeoplePage: vi.fn<typeof usePeoplePage>(),
  usePaymentsPage: vi.fn<typeof usePaymentsPage>(),
}))
vi.mock("@/lib/queries-announcements", () => ({ useAnnouncements: vi.fn<typeof useAnnouncements>() }))

beforeEach(() => {
  vi.mocked(useRunsPage).mockReturnValue(queryResult({ items: [], next: undefined, offset: 0 }))
  vi.mocked(usePeoplePage).mockReturnValue(
    queryResult({ items: [], total: 0, adminNames: {}, revocableBranchSizes: {}, openPaymentDeadlines: {} }),
  )
  vi.mocked(usePaymentsPage).mockReturnValue(
    queryResult({
      items: [],
      total: 0,
      totals: { openCount: 0, overdueCount: 0, paidCount: 0, paidCents: 0, donationCents: 0, requestedCents: 0 },
    }),
  )
  vi.mocked(useAnnouncements).mockReturnValue(
    queryResult({ drafts: [], sent: [], templates: [], languages: ["en"], defaultChannels: {}, globals: {} }),
  )
  vi.mocked(useNpcs).mockReturnValue(queryResult([]))
  vi.mocked(useConfigs).mockReturnValue(queryResult([]))
  vi.mocked(useMessageTexts).mockReturnValue(
    queryResult({ texts: [], globals: [], languages: [], colours: {}, places: {}, uses: {}, revisions: {} }),
  )
  vi.mocked(useTopology).mockReturnValue(queryResult(NETWORK_MAP))
  vi.mocked(useServices).mockReturnValue(
    queryResult({ services: [], drift: { checkedAt: "2026-10-19T00:00:00Z", reached: true, unverifiable: [] } }),
  )
  vi.mocked(usePluginFilesOf).mockReturnValue([])
  vi.mocked(useTranslationBlocks).mockReturnValue(queryResult({ blocks: [], languages: ["en", "de"] }))
  vi.mocked(useTranslationSearch).mockReturnValue(queryResult([]))
  vi.mocked(useDocuments).mockReturnValue(queryResult({ documents: [], globals: {}, languages: ["en", "de"] }))
  vi.mocked(useMessageSyntax).mockReturnValue(queryResult({ tones: {}, kinds: {} }))
  vi.mocked(useMessageExamples).mockReturnValue(queryResult({}))
})

afterEach(() => {
  cleanup()
  resetDrafts()
  navigateSpy.mockClear()
})

describe("CommandPalette - settings filters and unsaved drafts", () => {
  it("lists every unsaved settings draft first and opens its exact tab, file and field", async () => {
    setDraftValue("smp/border", "start-border-diameter", 400)
    render(<CommandPalette />)
    fireEvent.keyDown(document.body, { key: "k", ctrlKey: true })

    const group = await screen.findByRole("group", { name: "Unsaved (1)" })
    fireEvent.click(within(group).getByText("Border"))
    expect(navigateSpy).toHaveBeenCalledWith({
      to: "/services/$name",
      params: { name: "smp" },
      search: { tab: "settings", file: "topic:border", field: "smp/border:start-border-diameter" },
    })
  })

  it("opens an unsaved plugin file draft directly on the service settings tab", async () => {
    setDraftValue("plugin:smp:LuckPerms/config.yml", "text", "a: 1")
    render(<CommandPalette />)
    fireEvent.keyDown(document.body, { key: "k", ctrlKey: true })

    const group = await screen.findByRole("group", { name: "Unsaved (1)" })
    fireEvent.click(within(group).getByText("LuckPerms/config.yml"))
    expect(navigateSpy).toHaveBeenCalledWith({
      to: "/services/$name",
      params: { name: "smp" },
      search: { tab: "settings", file: "plugin:smp:LuckPerms/config.yml" },
    })
  })

  it("lists more than 30 changed settings without silently truncating is:changed", async () => {
    const ids = ["steward/alerts", "steward/web", "smp/border", "hunger-games/config", "smp/worlds"] as const
    let total = 0
    const groups = ids.map((id) => {
      const schema = settingGroup(id).schema
      const overrides: Record<string, unknown> = {}
      for (const path of leafPaths(schema)) {
        const node = nodeAt(schema, path)
        if (!node || node.secret) continue
        overrides[path] = "changed"
        total += 1
      }
      return locationOf(id, overrides)
    })
    expect(total).toBeGreaterThan(30)
    vi.mocked(useConfigs).mockReturnValue(queryResult(groups))

    render(<CommandPalette />)
    fireEvent.keyDown(document.body, { key: "k", ctrlKey: true })
    const input = await waitFor(() => screen.getByPlaceholderText("Search pages, runs, settings…"))
    fireEvent.change(input, { target: { value: "is:changed" } })

    const rows = Array.from(document.querySelectorAll('[cmdk-item][data-value^="setting-"]'))
    expect(rows.length).toBe(total)
  })

  it("lists more than 30 environment-pinned settings without silently truncating is:env", async () => {
    const ids = ["steward/alerts", "steward/web", "smp/border", "hunger-games/config", "smp/worlds"] as const
    let total = 0
    const groups = ids.map((id) => {
      const schema = settingGroup(id).schema
      const environment: string[] = []
      const environmentOverrides: Record<string, { variable: string; value: unknown }> = {}
      for (const path of leafPaths(schema)) {
        const node = nodeAt(schema, path)
        if (!node || node.secret) continue
        environment.push(path)
        environmentOverrides[path] = { variable: `NORDTAL_${total}`, value: "pinned" }
        total += 1
      }
      return { ...locationOf(id), environment, environmentOverrides }
    })
    expect(total).toBeGreaterThan(30)
    vi.mocked(useConfigs).mockReturnValue(queryResult(groups))

    render(<CommandPalette />)
    fireEvent.keyDown(document.body, { key: "k", ctrlKey: true })
    const input = await waitFor(() => screen.getByPlaceholderText("Search pages, runs, settings…"))
    fireEvent.change(input, { target: { value: "is:env" } })

    const rows = Array.from(document.querySelectorAll('[cmdk-item][data-value^="setting-"]'))
    expect(rows.length).toBe(total)
  })

  it("offers an overflow link to Settings index when more than 30 settings match", async () => {
    const ids = ["steward/alerts", "steward/web", "smp/border", "hunger-games/config", "smp/worlds"] as const
    const groups = ids.map((id) => locationOf(id))
    vi.mocked(useConfigs).mockReturnValue(queryResult(groups))

    render(<CommandPalette />)
    fireEvent.keyDown(document.body, { key: "k", ctrlKey: true })
    const input = await waitFor(() => screen.getByPlaceholderText("Search pages, runs, settings…"))
    fireEvent.change(input, { target: { value: "e" } })

    const overflow = await screen.findByText(/Show all \d+ settings in Settings index/)
    fireEvent.click(overflow)

    expect(navigateSpy).toHaveBeenCalledWith({
      to: "/system",
      search: { tab: "index", q: "e", state: undefined, view: "fields" },
    })
  })

  it("carries the state filter when jumping from is:changed overflow to Settings index", async () => {
    const ids = ["steward/alerts", "steward/web", "smp/border", "hunger-games/config", "smp/worlds"] as const
    const groups = ids.map((id) => {
      const schema = settingGroup(id).schema
      const overrides: Record<string, unknown> = {}
      for (const path of leafPaths(schema)) {
        const node = nodeAt(schema, path)
        if (!node || node.secret) continue
        overrides[path] = "changed"
      }
      return locationOf(id, overrides)
    })
    vi.mocked(useConfigs).mockReturnValue(queryResult(groups))

    render(<CommandPalette />)
    fireEvent.keyDown(document.body, { key: "k", ctrlKey: true })
    const input = await waitFor(() => screen.getByPlaceholderText("Search pages, runs, settings…"))
    fireEvent.change(input, { target: { value: "is:changed" } })

    const overflow = await screen.findByText(/Show all \d+ settings in Settings index/)
    fireEvent.click(overflow)

    expect(navigateSpy).toHaveBeenCalledWith({
      to: "/system",
      search: { tab: "index", q: undefined, state: "changed", view: "fields" },
    })
  })
})
