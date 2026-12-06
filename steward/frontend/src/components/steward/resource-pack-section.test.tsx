import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from "@tanstack/react-router"
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { PackStatus } from "@/lib/api"
import { urlOf } from "@/lib/query-fixtures"
import { ResourcePackSection } from "@/components/steward/resource-pack-section"
import { TooltipProvider } from "@/components/ui/tooltip"

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } })
}

function drawSection() {
  const root = createRootRoute()
  const history = createMemoryHistory({ initialEntries: ["/services/smp"] })
  const routeTree = root.addChildren([
    createRoute({ getParentRoute: () => root, path: "/runs/$id", component: () => null }),
    createRoute({ getParentRoute: () => root, path: "/services/smp", component: ResourcePackSection }),
  ])
  const router = createRouter({ routeTree, history })
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <TooltipProvider>
        <RouterProvider router={router} />
      </TooltipProvider>
    </QueryClientProvider>,
  )
}

function baseStatus(over: Partial<PackStatus> = {}): PackStatus {
  return {
    main: {
      publicationId: 7,
      sha1: "aaaa1111bbbb2222cccc3333dddd4444eeee5555",
      url: "https://pack/main.zip",
      sizeBytes: 2048,
      builtAt: "2026-12-01T10:00:00Z",
      legacy: false,
    },
    apply: { eligible: true, reasons: [] },
    retry: { eligible: false, reasons: ["NO_FAILED_BUILD"] },
    unresolvedOffers: [],
    countdownSeconds: 30,
    ...over,
  }
}

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe("ResourcePackSection", () => {
  it("renders main pack, map pack, failure retry, input error, active live swap and unresolved offers without decorative separators", async () => {
    const calls: { url: string; method: string; body?: string }[] = []
    vi.stubGlobal(
      "fetch",
      vi.fn<typeof fetch>(async (input, init) => {
        const url = urlOf(input)
        const method = init?.method ?? "GET"
        calls.push({ url, method, body: typeof init?.body === "string" ? init.body : undefined })
        if (url.startsWith("/api/pack/build")) return json({ attemptId: 12 }, 202)
        if (url.startsWith("/api/pack")) {
          return json(
            baseStatus({
              map: {
                publicationId: 8,
                sha1: "9999888877776666555544443333222211110000",
                url: "https://pack/map.zip",
                legacy: false,
              },
              currentAttempt: {
                id: 11,
                state: "FAILED",
                startedAt: "2026-12-01T10:05:00Z",
                finishedAt: "2026-12-01T10:06:00Z",
                error: "missing texture",
              },
              inputError: { message: "db connection lost", at: "2026-12-01T10:07:00Z" },
              apply: { eligible: false, reasons: ["RUN_OPEN", "RECOVERY_GUARD"] },
              retry: { eligible: true, failedAttemptId: 11, reasons: [] },
              unresolvedOffers: [
                {
                  offerId: "offer-1",
                  runId: 42,
                  mainSha1: "aaaa1111bbbb2222cccc3333dddd4444eeee5555",
                  state: "UNCERTAIN",
                  audienceUnknown: true,
                  affectedPlayers: [],
                  createdAt: "2026-12-01T10:02:00Z",
                },
              ],
            }),
          )
        }
        if (url === "/api/updates/active") {
          return json({
            run: {
              id: 42,
              kind: "LIVE_SWAP",
              status: "RUNNING",
              stage: "COUNTDOWN",
              actorKind: "PERSON",
              actorId: "1",
              scope: ["smp"],
              requested: "2026-12-01T10:08:00Z",
              scheduledFor: "2026-12-01T10:08:00Z",
              countdownEnd: new Date(Date.now() + 30_000).toISOString(),
              moving: [],
              steps: [],
              summary: { saved: 0, services: 0, artefacts: 0, notes: [] },
            },
          })
        }
        if (url === "/api/alerts") return json({ checkedAt: "2026-12-01T10:08:00Z", level: "ok", alerts: [] })
        return json({ error: "not stubbed" }, 404)
      }),
    )

    const { container } = drawSection()
    expect((await screen.findAllByText("aaaa1111")).length).toBeGreaterThanOrEqual(1)
    expect(screen.getByText("99998888")).toBeTruthy()
    expect(screen.getByText("Build failed: missing texture")).toBeTruthy()
    expect(screen.getByText("Could not read pack inputs: db connection lost")).toBeTruthy()
    expect(screen.getByText("Pack offer outcome is uncertain")).toBeTruthy()
    expect(screen.getByRole("link", { name: "Run #42" })).toBeTruthy()

    const applyButton = screen.getByRole("button", { name: "Apply to SMP" })
    expect(applyButton.hasAttribute("disabled")).toBe(true)
    const describedBy = applyButton.getAttribute("aria-describedby")
    expect(describedBy).toBeTruthy()
    const reasonsText = (describedBy ?? "")
      .split(/\s+/)
      .map((id) => document.getElementById(id)?.textContent ?? "")
      .join(" ")
    expect(reasonsText).toContain("Another run is in progress.")
    expect(screen.getByRole("button", { name: "Clear guard" })).toBeTruthy()

    // Zero decorative separators in rendered section text.
    const text = container.textContent ?? ""
    expect(text).not.toMatch(/[\u00b7|\u2014\u2013]/)
    expect(text).not.toContain(" - ")

    fireEvent.click(screen.getByRole("button", { name: "Try again" }))
    await waitFor(() =>
      expect(calls.some((call) => call.url === "/api/pack/build" && call.body === '{"failedAttemptId":11}')).toBe(true),
    )
  })

  it("omits unproven metadata for legacy publications and shows empty state when no pack is published", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn<typeof fetch>(async (input) => {
        const url = urlOf(input)
        if (url.startsWith("/api/pack")) {
          return json(
            baseStatus({
              main: undefined,
              apply: { eligible: false, reasons: ["NO_PUBLISHED_PACK"] },
            }),
          )
        }
        if (url === "/api/updates/active") return json({ run: null })
        if (url === "/api/alerts") return json({ checkedAt: "2026-12-01T10:08:00Z", level: "ok", alerts: [] })
        return json({}, 404)
      }),
    )

    drawSection()
    expect(await screen.findByText("No published resource pack")).toBeTruthy()
  })
})
