import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

import { CommandPalette } from "@/app/command-palette"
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
    queryResult({
      texts: [],
      globals: [],
      languages: [],
      colours: {},
      places: {},
      uses: {},
      revisions: {},
    }),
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
  navigateSpy.mockClear()
})

async function search(query: string) {
  render(<CommandPalette />)
  fireEvent.keyDown(document.body, { key: "k", ctrlKey: true })
  const input = await waitFor(() => screen.getByPlaceholderText("Search pages, runs, settings…"))
  fireEvent.change(input, { target: { value: query } })
}

describe("CommandPalette - setting ownership badges", () => {
  it("shows Provisioning and Release defaults badges on owned settings without decorative separators", async () => {
    vi.mocked(useConfigs).mockReturnValue(
      queryResult([locationOf("steward/web"), locationOf("smp/nametags"), locationOf("proxy/gate")]),
    )

    await search("public url")
    const publicUrl = await screen.findByRole("option", { name: /Public URL/ })
    expect(within(publicUrl).getByText("Provisioning")).toBeTruthy()
    expect(publicUrl.textContent).not.toMatch(/[·•›|]/)

    cleanup()
    await search("own name tag")
    const showToSelf = await screen.findByRole("option", { name: /Own name tag/ })
    expect(within(showToSelf).getByText("Release defaults")).toBeTruthy()
    expect(showToSelf.textContent).not.toMatch(/[·•›|]/)

    cleanup()
    await search("playtime flush")
    const flush = await screen.findByRole("option", { name: /Playtime flush interval/ })
    expect(within(flush).getByText("Release defaults")).toBeTruthy()
  })
})
