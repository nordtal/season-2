import { cleanup, fireEvent, render, screen, within } from "@testing-library/react"
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

import { CommandPalette } from "@/app/command-palette"
import {
  useConfigs,
  usePluginFilesOf,
  useRunsPage,
  useServices,
  useTopology,
  useTranslationSearch,
} from "@/lib/queries"
import { usePaymentsPage, usePeoplePage } from "@/lib/queries-access"
import { useAnnouncements } from "@/lib/queries-announcements"
import { useNpcs } from "@/lib/queries-npcs"
import { NETWORK_MAP, queryResult } from "@/lib/query-fixtures"

const navigateSpy = vi.fn<(options: Record<string, unknown>) => void>()
vi.mock("@tanstack/react-router", () => ({ useNavigate: () => navigateSpy }))
vi.mock("@/app/translation-hits", () => ({ TranslationHits: () => null }))

vi.mock("@/lib/queries", () => ({
  useRunsPage: vi.fn<typeof useRunsPage>(),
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
  vi.mocked(useRunsPage).mockReturnValue(queryResult({ items: [], next: undefined, offset: 0 }))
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
  vi.unstubAllGlobals()
})

describe.each([
  { width: 1440, slot: "dialog-content" },
  { width: 390, slot: "drawer-content" },
])("CommandPalette payment hits at $width px", ({ width, slot }) => {
  it("shows each detail in reading order and opens the payment reference", async () => {
    vi.stubGlobal("innerWidth", width)
    vi.mocked(usePaymentsPage).mockReturnValue(
      queryResult({
        items: [
          {
            id: "pay-1",
            reference: "NT-ABC1",
            discordId: "123",
            discordDisplayName: "Mika | Builder",
            days: 30,
            amountCents: 500,
            donationCents: 0,
            status: "OPEN",
            cancellationPending: false,
            created: "2026-09-20T10:00:00Z",
            expires: "2026-09-27T10:00:00Z",
          },
          {
            id: "pay-2",
            reference: "NT-ABC2",
            discordId: "456",
            days: 30,
            amountCents: 500,
            matchedCents: 725,
            donationCents: 0,
            status: "PAID",
            cancellationPending: false,
            created: "2026-09-20T10:00:00Z",
            expires: "2026-09-27T10:00:00Z",
          },
        ],
        total: 2,
        totals: { openCount: 1, overdueCount: 0, paidCount: 1, paidCents: 725, donationCents: 0, requestedCents: 1000 },
      }),
    )

    render(<CommandPalette />)
    fireEvent.keyDown(document.body, { key: "k", ctrlKey: true })
    const dialog = await screen.findByRole("dialog")
    expect(dialog.dataset.slot).toBe(slot)
    fireEvent.change(within(dialog).getByRole("combobox"), { target: { value: "nt-abc" } })

    const named = await within(dialog).findByRole("option", { name: /NT-ABC1/ })
    for (const value of ["NT-ABC1", "Mika | Builder", "€5.00", "open"]) {
      expect(within(named).getByText(value)).toBeTruthy()
    }
    expect(within(dialog).getByRole("option", { name: "NT-ABC1 Mika | Builder €5.00 open" })).toBe(named)
    expect(named.textContent?.replace("Mika | Builder", "")).not.toMatch(/[•·|]| - /)

    const unnamed = within(dialog).getByRole("option", { name: "NT-ABC2 €7.25 paid" })
    for (const value of ["NT-ABC2", "€7.25", "paid"]) {
      expect(within(unnamed).getByText(value)).toBeTruthy()
    }
    expect(unnamed.textContent).not.toMatch(/[•·|]| - /)

    expect(usePaymentsPage).toHaveBeenLastCalledWith({ q: "nt-abc", limit: 10 }, true)
    fireEvent.click(unnamed)
    expect(navigateSpy).toHaveBeenCalledWith({ to: "/payments", search: { q: "NT-ABC2" } })
  })
})
