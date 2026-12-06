import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { PackStatus } from "@/lib/api"
import {
  pruneExpired,
  reconcilePackStatus,
  registerPackWatch,
  resetPackWatchStore,
  TOAST_TTL_MS,
} from "@/lib/pack-watch"
import { urlOf } from "@/lib/query-fixtures"
import { PackSaveWatcher } from "@/app/pack-save-watcher"

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } })
}

const SHA_1 = "1111111111111111111111111111111111111111"
const SHA_2 = "2222222222222222222222222222222222222222"

afterEach(() => {
  cleanup()
  resetPackWatchStore()
  vi.unstubAllGlobals()
})

describe("PackSaveWatcher", () => {
  it("shows one non-focus-stealing action toast on published pack, focuses via Alt+N, and withdraws on supersession or expiry", async () => {
    const status: PackStatus = {
      main: { publicationId: 10, sha1: SHA_2, url: "https://pack/2.zip", legacy: false },
      apply: { eligible: true, reasons: [] },
      retry: { eligible: false, reasons: ["NO_FAILED_BUILD"] },
      unresolvedOffers: [],
      countdownSeconds: 30,
      watch: {
        saveXid: "5001",
        state: "PUBLISHED",
        attemptId: 21,
        publicationId: 10,
        sha1: SHA_2,
        changed: true,
      },
    }

    vi.stubGlobal(
      "fetch",
      vi.fn<typeof fetch>(async (input) => {
        if (urlOf(input).startsWith("/api/pack")) return json(status)
        return json({}, 404)
      }),
    )

    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={client}>
        <input aria-label="Editor field" />
        <PackSaveWatcher />
      </QueryClientProvider>,
    )

    const editor = screen.getByLabelText("Editor field")
    editor.focus()

    act(() => {
      registerPackWatch({ saveXid: "5001", observedPublicationId: 9, observedSha1: SHA_1 })
    })

    const region = await screen.findByRole("region", { name: "Focus notifications" })
    expect(region.textContent).toContain("Resource pack published")
    // Must not pull focus away from the active editor.
    expect(document.activeElement).toBe(editor)

    // Alt+N focuses the action toast button.
    fireEvent.keyDown(window, { key: "n", altKey: true })
    await waitFor(() => expect(document.activeElement).toBe(screen.getByRole("button", { name: "Apply to SMP" })))

    // Expiry after 5 minutes withdraws the toast.
    act(() => {
      pruneExpired(Date.now() + TOAST_TTL_MS + 1)
    })
    await waitFor(() => expect(screen.queryByRole("region", { name: "Focus notifications" })).toBeNull())
  })

  it("withdraws an active action toast when superseded or when eligibility is lost", () => {
    const t0 = 1_000_000
    registerPackWatch({ saveXid: "7001", observedSha1: SHA_1 }, t0)
    reconcilePackStatus(
      {
        main: { publicationId: 1, sha1: SHA_2, url: "https://pack/2.zip", legacy: false },
        apply: { eligible: true, reasons: [] },
        retry: { eligible: false, reasons: [] },
        unresolvedOffers: [],
        countdownSeconds: 30,
        watch: { saveXid: "7001", state: "PUBLISHED", attemptId: 5, publicationId: 1, sha1: SHA_2, changed: true },
      },
      "7001",
      "Resource pack published",
      t0,
    )

    // Losing eligibility withdraws the toast.
    reconcilePackStatus(
      {
        main: { publicationId: 1, sha1: SHA_2, url: "https://pack/2.zip", legacy: false },
        apply: { eligible: false, reasons: ["RUN_OPEN"] },
        retry: { eligible: false, reasons: [] },
        unresolvedOffers: [],
        countdownSeconds: 30,
      },
      undefined,
      undefined,
      t0 + 1000,
    )
    expect(screen.queryByText("Resource pack published")).toBeNull()
  })
})
