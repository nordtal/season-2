import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react"
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

import { CommandPalette } from "@/app/command-palette"
import type { Run } from "@/lib/api"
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

vi.mock("@/lib/queries-npcs", () => ({
  useNpcs: vi.fn<typeof useNpcs>(),
}))

vi.mock("@/lib/queries-access", () => ({
  usePeoplePage: vi.fn<typeof usePeoplePage>(),
  usePaymentsPage: vi.fn<typeof usePaymentsPage>(),
}))

vi.mock("@/lib/queries-announcements", () => ({
  useAnnouncements: vi.fn<typeof useAnnouncements>(),
}))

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
    queryResult({
      services: [],
      drift: { checkedAt: "2026-10-19T00:00:00Z", reached: true, unverifiable: [] },
    }),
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

function run(over: Partial<Run> = {}): Run {
  return {
    id: 18,
    scope: [],
    recordedServices: [],
    kind: "LIVE_SWAP",
    status: "PENDING",
    actorKind: "HOST",
    actorId: "",
    steps: [],
    summary: { saved: 0, services: 0, artefacts: 0, notes: [] },
    requested: "2026-09-16T04:45:00Z",
    scheduledFor: "2026-09-16T04:45:00Z",
    countdownEnd: "2026-09-16T04:45:00Z",
    moving: [],
    ...over,
  }
}

async function search(query: string) {
  render(<CommandPalette />)
  fireEvent.keyDown(document.body, { key: "k", ctrlKey: true })
  const input = await waitFor(() => {
    const field = screen.queryByPlaceholderText("Search pages, runs, settings…")
    if (field === null) throw new Error("expected search input")
    return field
  })
  fireEvent.change(input, { target: { value: query } })
}

describe("CommandPalette - run search enum parity", () => {
  it("finds a pending run by its PENDING status enum name and LIVE_SWAP kind enum name", async () => {
    vi.mocked(useRunsPage).mockReturnValue(
      queryResult({ items: [run({ id: 18, kind: "LIVE_SWAP", status: "PENDING" })], next: undefined, offset: 0 }),
    )

    await search("pending")
    expect(screen.queryByText(/Run #18/)).not.toBeNull()

    cleanup()
    await search("live_swap")
    expect(screen.queryByText(/Run #18/)).not.toBeNull()
  })
})
