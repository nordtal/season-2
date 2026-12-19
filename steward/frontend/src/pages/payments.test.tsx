import { cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { PaymentsPage, PaymentsTable } from "@/pages/payments"
import { clearDraft, draftValue, setDraftValue } from "@/lib/drafts"
import { changesOf, configSaved } from "@/lib/query-fixtures"
import { documentOf } from "@/lib/setting-fixtures"
import { asInput } from "@/lib/test-elements"
import { toast } from "sonner"
import { assertElement, backend, draw, requestBody, rowFor } from "@/pages/access.fixtures"

afterEach(() => {
  cleanup()
  clearDraft("network/prices")
  clearDraft("steward/steward")
  vi.unstubAllGlobals()
})

describe("PaymentsPage - settle as a row action", () => {
  const OPEN_PAYMENT = {
    id: "p1",
    reference: "AB12CD",
    discordId: "214906139328839681",
    days: 30,
    amountCents: 500,
    donationCents: 0,
    status: "OPEN",
    created: "2026-09-01T00:00:00Z",
    expires: new Date(Date.now() + 60 * 60 * 1000).toISOString(),
  }
  it("shows the amount booked in the Paid amount KPI", async () => {
    const paid = { ...OPEN_PAYMENT, status: "PAID", amountCents: 2200, matchedCents: 2100 }
    vi.stubGlobal("fetch", backend({ payments: () => [paid] }))
    draw(<PaymentsPage />)

    const label = await screen.findByText("Paid amount")
    const stat = assertElement(label.parentElement?.parentElement ?? null, "the paid amount stat")
    expect(await within(stat).findByText("€21.00")).toBeTruthy()
  })

  it("explains a zero Paid amount when paid requests have no recorded matched amount", async () => {
    const paid = { ...OPEN_PAYMENT, status: "PAID", amountCents: 500, matchedCents: 0 }
    vi.stubGlobal("fetch", backend({ payments: () => [paid] }))
    draw(<PaymentsPage />)

    const label = await screen.findByText("Paid amount")
    const stat = assertElement(label.parentElement?.parentElement ?? null, "the paid amount stat")
    expect(await within(stat).findByText("€0.00")).toBeTruthy()
    expect(within(stat).getByText("No bank or manual amount recorded")).toBeTruthy()
  })

  it("offers Settle on an open request", async () => {
    vi.stubGlobal("fetch", backend({ payments: () => [OPEN_PAYMENT] }))
    draw(<PaymentsPage />)

    const row = await rowFor("AB12CD")
    expect(within(row).getByRole("button", { name: /settle/i })).toBeTruthy()
  })

  it("sends the row's own reference, with no picker to get wrong", async () => {
    const fetched = backend({ payments: () => [OPEN_PAYMENT] })
    vi.stubGlobal("fetch", fetched)
    const success = vi.spyOn(toast, "success")
    draw(<PaymentsPage />)

    const row = await rowFor("AB12CD")
    fireEvent.click(within(row).getByRole("button", { name: /settle/i }))
    const dialog = await screen.findByRole("alertdialog")
    expect(within(dialog).getByText("30 days")).toBeTruthy()
    expect(within(dialog).getByText("€5.00")).toBeTruthy()
    expect(await within(dialog).findByText("Ally")).toBeTruthy()
    const action = within(dialog).getByRole("button", { name: "Settle payment" })
    expect(action.hasAttribute("disabled")).toBe(true)
    fireEvent.change(within(dialog).getByLabelText(/reason|note/i), {
      target: { value: "Cash received at the meetup" },
    })
    fireEvent.click(action)

    // Booked by Steward in one answer, with no bot request to wait for.
    await waitFor(() => {
      const call = fetched.mock.calls.find(([url]) => url === "/api/access/settle")
      expect(call).toBeTruthy()
    })
    const call = fetched.mock.calls.find(([url]) => url === "/api/access/settle")!
    expect(requestBody(call[1])).toEqual({
      reference: "AB12CD",
      receivedCents: 500,
      note: "Cash received at the meetup",
    })
    await waitFor(() => expect(success).toHaveBeenCalledWith("AB12CD settled", expect.anything()))
    expect(fetched.mock.calls.some(([url]) => url.startsWith("/api/commands/"))).toBe(false)
  })

  it("cancels the confirmed open request and refreshes the table", async () => {
    let payment = OPEN_PAYMENT
    const base = backend({ payments: () => [payment] })
    const fetch = vi.fn<(url: string, init?: RequestInit) => Promise<Response>>(async (url, init) => {
      if (url !== "/api/payments/cancel") return base(url, init)
      expect(requestBody(init)).toEqual({ reference: OPEN_PAYMENT.reference })
      payment = { ...payment, status: "CANCELLED" }
      return Response.json({ outcome: "CANCELLED" })
    })
    vi.stubGlobal("fetch", fetch)
    draw(<PaymentsPage />)

    const row = await rowFor(OPEN_PAYMENT.reference)
    const actions = assertElement(row.querySelector("td:last-child"), "the actions cell")
    expect(actions.classList.contains("@rows:min-w-52")).toBe(true)
    fireEvent.click(within(row).getByRole("button", { name: "Cancel request" }))
    const dialog = await screen.findByRole("alertdialog")
    expect(within(dialog).getByText(/AB12CD will close/)).toBeTruthy()
    expect(fetch.mock.calls.some(([url]) => url === "/api/payments/cancel")).toBe(false)
    expect(within(dialog).getByRole("button", { name: "Keep open" })).toBeTruthy()
    fireEvent.click(within(dialog).getByRole("button", { name: "Cancel request" }))
    await within(row).findByText("cancelled")
    expect(actions.classList.contains("@rows:min-w-52")).toBe(true)
    expect(within(row).queryByRole("button", { name: "Cancel request" })).toBeNull()
  })

  it("sends a new sort to the server without a cursor from the old order", async () => {
    const rows = Array.from({ length: 51 }, (_, index) => ({
      ...OPEN_PAYMENT,
      id: String(index),
      reference: `NT-${index}`,
    }))
    const fetch = backend({ payments: () => rows })
    vi.stubGlobal("fetch", fetch)
    draw(<PaymentsPage />)

    fireEvent.click(await screen.findByRole("button", { name: "Next" }))
    await waitFor(() => expect(fetch.mock.calls.some(([url]) => url.includes("after=50"))).toBe(true))
    fireEvent.click(screen.getByRole("button", { name: "Amount" }))
    await waitFor(() => {
      const url = fetch.mock.calls.at(-1)?.[0]
      expect(url).toContain("sort=amount&dir=desc")
      expect(url).not.toContain("after=")
    })
  })

  it("recovers a rejected cursor without clearing the payment lookup or filters", async () => {
    const base = backend({ payments: () => [OPEN_PAYMENT] })
    const fetch = vi.fn<(url: string, init?: RequestInit) => Promise<Response>>(async (url, init) =>
      url.includes("after=invalid")
        ? Response.json({ error: "invalid payments query parameters" }, { status: 400 })
        : base(url, init),
    )
    vi.stubGlobal("fetch", fetch)
    const { router } = draw(<PaymentsPage />, "/?q=AB12CD&status=OPEN&sort=amount&after=invalid&page=3")

    expect(await screen.findByText("Showing the first page.")).toBeTruthy()
    expect(await rowFor("AB12CD")).toBeTruthy()
    expect(router.history.location.search).toBe("?q=AB12CD&status=OPEN&sort=amount")
    expect(
      fetch.mock.calls.some(([url]) => {
        const params = new URL(url, "http://localhost").searchParams
        return (
          params.get("q") === "AB12CD" &&
          params.get("status") === "OPEN" &&
          params.get("view") === "active" &&
          params.get("sort") === "amount" &&
          params.get("dir") === "asc" &&
          !params.has("after")
        )
      }),
    ).toBe(true)
  })

  it("labels the donation as included in the total amount in the settle dialog", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        payments: () => [{ ...OPEN_PAYMENT, amountCents: 2000, donationCents: 500 }],
      }),
    )
    draw(<PaymentsPage />)

    const row = await rowFor("AB12CD")
    fireEvent.click(within(row).getByRole("button", { name: /settle/i }))
    const dialog = await screen.findByRole("alertdialog")
    expect(within(dialog).getByText("€20.00 (incl. €5.00 donation)")).toBeTruthy()
  })

  it("shows an inline amount error in the settle dialog when the entered amount is invalid", async () => {
    vi.stubGlobal("fetch", backend({ payments: () => [OPEN_PAYMENT] }))
    draw(<PaymentsPage />)

    const row = await rowFor("AB12CD")
    fireEvent.click(within(row).getByRole("button", { name: /settle/i }))
    const dialog = await screen.findByRole("alertdialog")
    const amountInput = within(dialog).getByLabelText("Amount received")
    fireEvent.change(within(dialog).getByLabelText(/reason|note/i), {
      target: { value: "Cash received" },
    })
    fireEvent.change(amountInput, { target: { value: "not-a-number" } })

    const problem = within(dialog).getByRole("alert")
    expect(problem.textContent).toBeTruthy()
    expect(amountInput.getAttribute("aria-describedby")).toBe(problem.id)
    expect(within(dialog).getByRole("button", { name: "Settle payment" }).hasAttribute("disabled")).toBe(true)

    fireEvent.change(amountInput, { target: { value: "5.00" } })
    expect(within(dialog).queryByRole("alert")).toBeNull()
    expect(within(dialog).getByRole("button", { name: "Settle payment" }).hasAttribute("disabled")).toBe(false)
  })

  // jsdom has no layout, so this checks the class that would cause the wrap.
  it("keeps Tab and Settle on one line instead of letting them wrap", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        payments: () => [{ ...OPEN_PAYMENT, shareUrl: "https://bunq.me/xyz" }],
      }),
    )
    draw(<PaymentsPage />)

    const tab = await screen.findByRole("link", { name: /payment link/i })
    const actions = assertElement(tab.parentElement, "the actions container")
    expect(actions.className).not.toMatch(/flex-wrap/)
  })
})

describe("PaymentsPage - one column for each field", () => {
  const PAID_PAYMENT = {
    id: "p2",
    reference: "QX7Z2M",
    discordId: "214906139328839681",
    days: 90,
    amountCents: 1300,
    donationCents: 200,
    status: "PAID",
    shareUrl: "https://bunq.me/abc",
    created: "2026-09-20T17:45:00Z",
    expires: "2026-10-04T17:45:00Z",
    settled: "2026-09-21T09:03:00Z",
  }

  it("keeps Paid as a column of its own, with no copy under the status", async () => {
    vi.stubGlobal("fetch", backend({ payments: () => [PAID_PAYMENT] }))
    draw(<PaymentsPage />)

    const row = await rowFor("QX7Z2M")
    const paidCell = assertElement(row.querySelector('td[data-label="Paid"]'), "the Paid cell")
    expect(assertElement(paidCell.querySelector("time"), "the paid time").getAttribute("datetime")).toBe(
      "2026-09-21T09:03:00Z",
    )
    const statusCell = assertElement(row.querySelector('td[data-label="Status"]'), "the Status cell")
    expect(statusCell.querySelector("time")).toBeNull()
  })

  it("shows the date over the clock, so Deadline stays narrow", async () => {
    vi.stubGlobal("fetch", backend({ payments: () => [PAID_PAYMENT] }))
    draw(<PaymentsPage />)

    const row = await rowFor("QX7Z2M")
    const deadline = assertElement(row.querySelector('td[data-label="Deadline"] time'), "the deadline")
    expect(deadline.children).toHaveLength(2)
  })
})

/** Every column is a field, so folding `Created` and `Donation` keeps the width at 1440px. */
describe("PaymentsPage - the column budget fits the card at 1440px", () => {
  it("keeps the declared header widths under 1152px (72rem), the measured card width", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        payments: () => [
          {
            id: "p1",
            reference: "AB12CD",
            discordId: "214906139328839681",
            days: 30,
            amountCents: 500,
            donationCents: 0,
            status: "OPEN",
            created: "2026-09-01T00:00:00Z",
            expires: "2026-09-20T00:00:00Z",
          },
        ],
      }),
    )
    draw(<PaymentsPage />)

    await screen.findByText("AB12CD")
    const headers = screen.getAllByRole("columnheader")
    const remWidths = headers.map((header) => {
      const match = header.className.match(/w-\[(\d+(?:\.\d+)?)rem\]/)
      return match ? Number.parseFloat(match[1]) : 0
    })
    const total = remWidths.reduce((sum, width) => sum + width, 0)

    expect(total).toBeLessThan(72)
  })
})

describe("PaymentsPage - the figures wrap cleanly and skip /api/people", () => {
  it("draws Open, Paid and Requested with no separator to hang at a line's end and no sentence under them", async () => {
    const fetch = backend({
      payments: () => [
        {
          id: "p2",
          reference: "QX7Z2M",
          discordId: "214906139328839681",
          days: 90,
          amountCents: 1300,
          donationCents: 200,
          status: "PAID",
          created: "2026-09-20T17:45:00Z",
          expires: "2026-10-04T17:45:00Z",
          settled: "2026-09-21T09:03:00Z",
        },
      ],
    })
    vi.stubGlobal("fetch", fetch)
    draw(<PaymentsPage />)

    const figures = assertElement(
      (await screen.findByText("Paid amount")).closest("div")?.parentElement ?? null,
      "the figures row",
    )
    expect(figures.querySelector("[data-slot='separator']")).toBeNull()
    expect(figures.querySelector("p")).toBeNull()
    const asked = fetch.mock.calls.map(([url]) => url)
    expect(asked.some((url) => url.startsWith("/api/people"))).toBe(false)
  })

  it("renders one overdue badge for overdue open requests, omits the empty-tab dash beside Settle, and shows counts", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        payments: () => [
          {
            id: "p-late",
            reference: "NT-LATE01",
            discordId: "214906139328839681",
            days: 30,
            amountCents: 500,
            donationCents: 0,
            status: "OPEN",
            created: "2026-08-01T00:00:00Z",
            expires: "2026-08-15T00:00:00Z",
          },
        ],
      }),
    )
    draw(<PaymentsPage />)

    const row = await rowFor("NT-LATE01")
    const statusCell = assertElement(row.querySelector('td[data-label="Status"]'), "the Status cell")
    expect(statusCell.querySelectorAll('[data-slot="status-badge"]')).toHaveLength(1)
    expect(statusCell.textContent).toBe("overdue")
    const actionsCell = assertElement(row.querySelector("td:last-child"), "the actions cell")
    expect(within(actionsCell).getByRole("button", { name: "Settle payment" })).toBeTruthy()
    expect(within(actionsCell).getByRole("button", { name: "Cancel request" })).toBeTruthy()
    expect(actionsCell.getAttribute("data-phone")).toBe("wide")
    expect(screen.getByText("1 payment request")).toBeTruthy()
  })

  it("omits the actions cell on phone cards when a closed payment has no bunq tab", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        payments: () => [
          {
            id: "p-closed",
            reference: "NT-CLOSED",
            discordId: "214906139328839681",
            days: 30,
            amountCents: 500,
            donationCents: 0,
            status: "EXPIRED",
            created: "2026-08-01T00:00:00Z",
            expires: "2026-08-15T00:00:00Z",
          },
        ],
      }),
    )
    draw(<PaymentsPage />)

    const row = await rowFor("NT-CLOSED")
    const actionsCell = assertElement(row.querySelector("td:last-child"), "the actions cell")
    expect(actionsCell.getAttribute("data-phone")).toBe("off")
  })

  it("places Person wide on Payments cards and pairs Days with Status when person is omitted", async () => {
    const paid = {
      id: "p-paid",
      reference: "QX7Z2M",
      discordId: "214906139328839681",
      days: 90,
      amountCents: 1300,
      donationCents: 0,
      status: "PAID" as const,
      created: "2026-09-20T17:45:00Z",
      expires: "2026-10-04T17:45:00Z",
      settled: "2026-09-21T09:03:00Z",
    }
    vi.stubGlobal("fetch", backend({ payments: () => [paid] }))
    draw(<PaymentsPage />)

    const row = await rowFor("QX7Z2M")
    expect(row.querySelector('td[data-label="Person"]')?.getAttribute("data-phone")).toBe("wide")
    expect(row.querySelector('td[data-label="Days"]')?.getAttribute("style")).toContain("--phone-line: 3")
    expect(row.querySelector('td[data-label="Status"]')?.getAttribute("style")).toContain("--phone-line: 3")

    cleanup()
    draw(<PaymentsTable payments={[paid]} now={Date.parse("2026-09-25T00:00:00Z")} person={false} />)
    const compactRow = await rowFor("QX7Z2M")
    expect(compactRow.querySelector('td[data-label="Person"]')).toBeNull()
    expect(compactRow.querySelector('td[data-label="Status"]')?.getAttribute("style")).toContain("--phone-line: 2")
    expect(compactRow.querySelector('td[data-label="Days"]')?.getAttribute("style")).toContain("--phone-line: 2")
  })
})

describe("PaymentsPage - scoped payment settings panel", () => {
  it("ignores unrelated steward/steward drafts on dirty state, save, and discard", async () => {
    const base = backend({ payments: () => [] })
    const stewardDoc = documentOf(
      "steward/steward",
      { "http-timeout-seconds": 15, bunq: { "poll-interval-seconds": 60, "recent-payment-count": 50 } },
      "rev-1",
    )
    const pricesDoc = documentOf("network/prices", {}, "rev-1")
    let sent: unknown

    vi.stubGlobal(
      "fetch",
      vi.fn<(url: string, init?: RequestInit) => Promise<Response>>(async (url, init) => {
        if (url === "/api/setting-groups/network/prices") {
          return new Response(JSON.stringify(pricesDoc), {
            status: 200,
            headers: { "Content-Type": "application/json" },
          })
        }
        if (url === "/api/setting-groups/steward/steward") {
          if (init?.method === "PUT") {
            sent = requestBody(init)
            return new Response(JSON.stringify(configSaved(stewardDoc)), {
              status: 200,
              headers: { "Content-Type": "application/json" },
            })
          }
          return new Response(JSON.stringify(stewardDoc), {
            status: 200,
            headers: { "Content-Type": "application/json" },
          })
        }
        return base(url, init)
      }),
    )

    setDraftValue("steward/steward", "http-timeout-seconds", 45)
    draw(<PaymentsPage />, "/payments?tab=settings")

    const panel = within(await screen.findByRole("region", { name: "Prices & bunq" }))
    const pollInput = asInput(await panel.findByLabelText(/^Payment check interval/))
    expect(panel.queryByRole("button", { name: "Save" })).toBeNull()

    fireEvent.change(pollInput, { target: { value: "90" } })
    fireEvent.click(panel.getByRole("button", { name: "Discard" }))
    expect(draftValue("steward/steward", "http-timeout-seconds")).toBe(45)
    expect(draftValue("steward/steward", "bunq.poll-interval-seconds")).toBeUndefined()

    fireEvent.change(pollInput, { target: { value: "90" } })
    fireEvent.click(panel.getByRole("button", { name: "Save" }))

    await waitFor(() => expect(sent).toBeTruthy())
    expect(changesOf(sent)).toEqual({ "bunq.poll-interval-seconds": 90 })
    expect(draftValue("steward/steward", "http-timeout-seconds")).toBe(45)
  })

  it("highlights the poll interval when opened with ?tab=settings and field", async () => {
    const stewardDoc = documentOf(
      "steward/steward",
      { "http-timeout-seconds": 15, bunq: { "poll-interval-seconds": 60, "recent-payment-count": 50 } },
      "rev-1",
    )
    const base = backend({ payments: () => [] })
    vi.stubGlobal(
      "fetch",
      vi.fn<(url: string, init?: RequestInit) => Promise<Response>>(async (url, init) => {
        if (url === "/api/setting-groups/network/prices")
          return Response.json(documentOf("network/prices", {}, "rev-1"))
        if (url === "/api/setting-groups/steward/steward") return Response.json(stewardDoc)
        return base(url, init)
      }),
    )
    const { router } = draw(
      <PaymentsPage />,
      "/payments?tab=settings&field=steward%2Fsteward%3Abunq.poll-interval-seconds",
    )

    const poll = asInput(await screen.findByLabelText(/^Payment check interval/))
    await waitFor(() => expect(router.state.location.search).toMatchObject({ tab: "settings" }))
    expect(router.state.location.search).toMatchObject({ field: "steward/steward:bunq.poll-interval-seconds" })
    await waitFor(() => expect(poll.closest("[data-field-highlight]")).not.toBeNull())
  })
})
