import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react"
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

import { CommandPalette } from "@/app/command-palette"
import { useConfigs, usePluginFilesOf, useRuns, useServices, useTopology, useTranslationSearch } from "@/lib/queries"
import { usePaymentsPage, usePeoplePage } from "@/lib/queries-access"
import { useAnnouncements } from "@/lib/queries-announcements"
import { useNpcs } from "@/lib/queries-npcs"
import { NETWORK_MAP, queryResult } from "@/lib/query-fixtures"

const navigateSpy = vi.fn<(options: Record<string, unknown>) => void>()
vi.mock("@tanstack/react-router", () => ({ useNavigate: () => navigateSpy }))
vi.mock("@/app/translation-hits", () => ({ TranslationHits: () => null }))

vi.mock("@/lib/queries", () => ({
  useRuns: vi.fn<typeof useRuns>(),
  useConfigs: vi.fn<typeof useConfigs>(),
  useTopology: vi.fn<typeof useTopology>(),
  useServices: vi.fn<typeof useServices>(),
  usePluginFilesOf: vi.fn<typeof usePluginFilesOf>(),
  useTranslationSearch: vi.fn<typeof useTranslationSearch>(),
}))

vi.mock("@/lib/queries-npcs", () => ({ useNpcs: vi.fn<typeof useNpcs>() }))
vi.mock("@/lib/queries-access", () => ({
  usePeoplePage: vi.fn<typeof usePeoplePage>(),
  usePaymentsPage: vi.fn<typeof usePaymentsPage>(),
}))
vi.mock("@/lib/queries-announcements", () => ({ useAnnouncements: vi.fn<typeof useAnnouncements>() }))

beforeEach(() => {
  navigateSpy.mockReset()
  vi.mocked(useRuns).mockReturnValue(queryResult([]))
  vi.mocked(usePeoplePage).mockReturnValue(
    queryResult({ items: [], total: 0, adminNames: {}, revocableBranchSizes: {}, openPaymentDeadlines: {} }),
  )
  vi.mocked(useAnnouncements).mockReturnValue(
    queryResult({ drafts: [], sent: [], templates: [], languages: ["en"], defaultChannels: {}, globals: {} }),
  )
  vi.mocked(useNpcs).mockReturnValue(queryResult([]))
  vi.mocked(useConfigs).mockReturnValue(queryResult([]))
  vi.mocked(useTopology).mockReturnValue(queryResult(NETWORK_MAP))
  vi.mocked(useServices).mockReturnValue(
    queryResult({ services: [], drift: { checkedAt: "2026-09-20T10:00:00Z", reached: true, unverifiable: [] } }),
  )
  vi.mocked(usePluginFilesOf).mockReturnValue([])
  vi.mocked(useTranslationSearch).mockReturnValue(queryResult([]))
})

afterEach(() => {
  cleanup()
})

describe("CommandPalette - payment hit metadata", () => {
  it("shows person name, formatted amount, and status beside a payment reference", async () => {
    vi.mocked(usePaymentsPage).mockReturnValue(
      queryResult({
        items: [
          {
            id: "pay-1",
            reference: "NT-ABC1",
            discordId: "123",
            discordDisplayName: "Mika",
            days: 30,
            amountCents: 500,
            donationCents: 0,
            status: "OPEN",
            created: "2026-09-20T10:00:00Z",
            expires: "2026-09-27T10:00:00Z",
          },
        ],
        total: 1,
        totals: { openCount: 1, overdueCount: 0, paidCount: 0, paidCents: 0, donationCents: 0, requestedCents: 500 },
      }),
    )

    render(<CommandPalette />)
    fireEvent.keyDown(document.body, { key: "k", ctrlKey: true })
    const input = await waitFor(() => document.querySelector<HTMLInputElement>("[cmdk-input]")!)
    fireEvent.change(input, { target: { value: "NT-ABC1" } })

    expect(await screen.findByText("NT-ABC1")).toBeTruthy()
    const metadata = screen.getByText(/Mika • €5\.00 • open/)
    expect(metadata).toBeTruthy()
    expect(metadata.closest('[data-slot="command-shortcut"]')).toBeNull()
    expect(metadata.className).not.toMatch(/\bhidden\b/)
  })
})
