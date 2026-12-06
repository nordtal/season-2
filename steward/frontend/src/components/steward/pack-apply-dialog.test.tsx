import { useState } from "react"
import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { PackStatus } from "@/lib/api"
import { urlOf } from "@/lib/query-fixtures"
import { PackApplyDialog } from "@/components/steward/pack-apply-dialog"

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } })
}

const SHA_1 = "1111111111111111111111111111111111111111"
const SHA_2 = "2222222222222222222222222222222222222222"
const MAP_SHA = "3333333333333333333333333333333333333333"

function statusOf(pubId: number, sha1: string, eligible = true): PackStatus {
  return {
    main: { publicationId: pubId, sha1, url: `https://pack/${sha1}.zip`, legacy: false },
    map: { publicationId: 99, sha1: MAP_SHA, url: `https://pack/${MAP_SHA}.zip`, legacy: false },
    apply: { eligible, reasons: eligible ? [] : ["SMP_NOT_RUNNING"] },
    retry: { eligible: false, reasons: ["NO_FAILED_BUILD"] },
    unresolvedOffers: [],
    countdownSeconds: 30,
  }
}

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe("PackApplyDialog", () => {
  it("submits exact main publication and handles live replacement before fresh confirmation", async () => {
    let current = statusOf(1, SHA_1)
    let firstPost = true
    const posted: unknown[] = []

    vi.stubGlobal(
      "fetch",
      vi.fn<typeof fetch>(async (input, init) => {
        const url = urlOf(input)
        if (url === "/api/pack") return json(current)
        if (url === "/api/updates" && init?.method === "POST") {
          posted.push(JSON.parse(typeof init.body === "string" ? init.body : "{}"))
          if (firstPost) {
            firstPost = false
            current = statusOf(2, SHA_2)
            return json({ error: "changed", code: "PACK_CHANGED" }, 409)
          }
          return json({ id: 55, kind: "LIVE_SWAP", status: "PENDING" }, 202)
        }
        return json({}, 404)
      }),
    )

    const onOpenChange = vi.fn<(open: boolean) => void>()
    const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
    render(
      <QueryClientProvider client={client}>
        <PackApplyDialog open onOpenChange={onOpenChange} />
      </QueryClientProvider>,
    )

    expect(await screen.findByText(SHA_1)).toBeTruthy()
    expect(screen.getByText("The current map pack is offered with it.")).toBeTruthy()
    expect(screen.getByText("Players cannot move while the resource pack loads.")).toBeTruthy()

    // First confirm gets 409 PACK_CHANGED: dialog stays open, updates to SHA_2, announces change.
    fireEvent.click(screen.getByRole("button", { name: "Apply to SMP" }))
    expect(
      await screen.findByText("The published resource pack changed. Confirm the new pack to continue."),
    ).toBeTruthy()
    expect(await screen.findByText(SHA_2)).toBeTruthy()
    expect(onOpenChange).not.toHaveBeenCalledWith(false)

    // Fresh confirm submits exact SHA_2 and closes dialog.
    fireEvent.click(screen.getByRole("button", { name: "Apply to SMP" }))
    await waitFor(() => expect(onOpenChange).toHaveBeenCalledWith(false))
    expect(posted).toEqual([
      { kind: "LIVE_SWAP", packPublicationId: 1, packSha1: SHA_1 },
      { kind: "LIVE_SWAP", packPublicationId: 2, packSha1: SHA_2 },
    ])
  })

  it("closes and restores focus to the page heading when eligibility is lost while open", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn<typeof fetch>(async (input) => {
        if (urlOf(input) === "/api/pack") return json(statusOf(1, SHA_1, false))
        return json({}, 404)
      }),
    )

    const onOpenChange = vi.fn<(open: boolean) => void>()
    function Harness() {
      const [open, setOpen] = useState(true)
      return (
        <>
          <main>
            <h1>SMP</h1>
          </main>
          <PackApplyDialog
            open={open}
            onOpenChange={(next) => {
              onOpenChange(next)
              setOpen(next)
            }}
          />
        </>
      )
    }

    const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
    render(
      <QueryClientProvider client={client}>
        <Harness />
      </QueryClientProvider>,
    )

    await waitFor(() => expect(onOpenChange).toHaveBeenCalledWith(false))
    await waitFor(() => expect(document.activeElement?.tagName).toBe("H1"))
  })
})
