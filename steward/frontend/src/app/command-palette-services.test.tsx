import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react"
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
import { usePeoplePage, usePaymentsPage } from "@/lib/queries-access"
import { useAnnouncements } from "@/lib/queries-announcements"
import { useNpcs } from "@/lib/queries-npcs"
import { NETWORK_MAP, pendingQueryResult, queryResult } from "@/lib/query-fixtures"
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
  vi.mocked(useMessageTexts).mockReturnValue(
    queryResult({ texts: [], globals: [], languages: [], colours: {}, places: {}, uses: {}, revisions: {} }),
  )
  vi.mocked(useTopology).mockReturnValue(queryResult(NETWORK_MAP))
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

describe("CommandPalette configured service filtering", () => {
  it("omits settings whose service is not in the configured service list for search and is:changed", async () => {
    vi.mocked(useServices).mockReturnValue(
      queryResult({
        services: [
          {
            service: "smp",
            containerId: "c",
            state: "running",
            hasConsole: true,
            group: "game",
            inTopology: true,
            drift: "UP_TO_DATE",
            hasPlugins: false,
          },
        ],
        drift: { checkedAt: "2026-10-19T00:00:00Z", reached: true, unverifiable: [] },
      }),
    )
    vi.mocked(useConfigs).mockReturnValue(
      queryResult([
        locationOf("smp/distances", { "view-distance": 8 }),
        locationOf("discord-bot/access", { "donor-role": "Donor" }),
      ]),
    )

    render(<CommandPalette />)
    fireEvent.keyDown(document.body, { key: "k", ctrlKey: true })
    const input = await waitFor(() => screen.getByPlaceholderText("Search pages, runs, settings…"))

    fireEvent.change(input, { target: { value: "donor" } })
    expect(screen.queryByText("Donor role")).toBeNull()

    fireEvent.change(input, { target: { value: "is:changed" } })
    expect(await screen.findByText("View distance")).toBeTruthy()
    expect(screen.queryByText("Donor role")).toBeNull()
  })

  it("holds back service settings while /api/services is still loading", async () => {
    vi.mocked(useServices).mockReturnValue(pendingQueryResult())
    vi.mocked(useConfigs).mockReturnValue(queryResult([locationOf("discord-bot/access", { "donor-role": "Donor" })]))

    render(<CommandPalette />)
    fireEvent.keyDown(document.body, { key: "k", ctrlKey: true })
    const input = await waitFor(() => screen.getByPlaceholderText("Search pages, runs, settings…"))

    fireEvent.change(input, { target: { value: "is:changed" } })
    expect(screen.queryByText("Donor role")).toBeNull()
  })
})
