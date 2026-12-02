import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from "@tanstack/react-router"
import { cleanup, fireEvent, render, screen } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { AvailableOperations, AvailableOperationsActions } from "@/pages/updates"
import { TooltipProvider } from "@/components/ui/tooltip"
import type { Available, AvailableChange } from "@/lib/api"

function requestUrl(input: RequestInfo | URL): string {
  if (typeof input === "string") return input
  if (input instanceof URL) return input.href
  return input.url
}

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  })
}

function change(over: Partial<AvailableChange> & { artifact: string; status: string }): AvailableChange {
  return {
    service: "smp",
    held: false,
    work: over.status === "OUTDATED" || over.status === "MISSING",
    failure: over.status === "UNRESOLVED" || over.status === "MOUNT_MISSING",
    ...over,
  }
}

function available(over: Partial<Available> = {}): Available {
  return {
    resolvedAt: new Date().toISOString(),
    seasonPrerelease: false,
    hasWork: true,
    hasFailures: false,
    changes: [],
    steps: [],
    ...over,
  }
}

function backend(plan: Available, fresh?: Available): { fetch: typeof fetch; asked: () => unknown[] } {
  const mock = vi.fn<typeof fetch>(async (input) => {
    const url = requestUrl(input)
    if (url === "/api/updates/available?refresh") return json(200, fresh ?? plan)
    if (url === "/api/updates/available") return json(200, plan)
    if (url.startsWith("/api/updates")) return json(200, [])
    if (url === "/api/setting-groups") return json(200, [])
    if (url === "/api/services") {
      return json(200, {
        services: [],
        drift: { checkedAt: new Date().toISOString(), reached: true, unverifiable: [] },
      })
    }
    if (url === "/api/schedule") {
      return json(200, { nextBackupAt: null, backupAt: "04:45", zone: "UTC" })
    }
    throw new Error(`the page asked for ${url}, which this test did not expect`)
  })
  return {
    fetch: mock,
    asked: () => mock.mock.calls.map((call) => requestUrl(call[0])),
  }
}

function nothing() {
  return null
}

function AvailableScreen() {
  return (
    <>
      <AvailableOperationsActions />
      <AvailableOperations />
    </>
  )
}

function draw() {
  const root = createRootRoute()
  const routeTree = root.addChildren([
    createRoute({ getParentRoute: () => root, path: "/operations", component: AvailableScreen }),
    createRoute({ getParentRoute: () => root, path: "/runs/$id", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/services/$name", component: nothing }),
  ])
  const router = createRouter({
    routeTree,
    history: createMemoryHistory({ initialEntries: ["/operations"] }),
  })
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })

  return render(
    <QueryClientProvider client={queryClient}>
      <TooltipProvider>
        <RouterProvider router={router} />
      </TooltipProvider>
    </QueryClientProvider>,
  )
}

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

/** Shows what a run would install without running one. */
describe("the available card", () => {
  it("names the jump rather than the filename and the version", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        available({
          changes: [
            change({
              artifact: "chunky",
              status: "OUTDATED",
              installed: "Chunky-Bukkit-1.5.3.jar",
              version: "1.5.4",
              fileName: "Chunky-Bukkit-1.5.4.jar",
            }),
          ],
        }),
      ).fetch,
    )
    draw()

    await screen.findByText("chunky")
    expect(screen.getByText("1.5.3")).toBeTruthy()
    expect(screen.getByText("1.5.4")).toBeTruthy()
    expect(screen.getByText("outdated")).toBeTruthy()
    /** The filename column is gone, because the version was being read out of it by eye. */
    expect(screen.queryByText("Chunky-Bukkit-1.5.3.jar")).toBeNull()
  })

  it("leaves out everything a run would not touch", async () => {
    /** Up-to-date rows are absent. */
    vi.stubGlobal(
      "fetch",
      backend(
        available({
          changes: [
            change({
              artifact: "chunky",
              status: "OUTDATED",
              installed: "Chunky-Bukkit-1.5.3.jar",
              version: "1.5.4",
              fileName: "Chunky-Bukkit-1.5.4.jar",
            }),
            change({ artifact: "vulcan", status: "UP_TO_DATE", installed: "Vulcan-2.9.0.jar" }),
            change({ artifact: "viaversion", status: "UP_TO_DATE", installed: "ViaVersion-5.5.0.jar" }),
          ],
        }),
      ).fetch,
    )
    draw()

    await screen.findByText("chunky")
    expect(screen.queryByText("vulcan")).toBeNull()
    expect(screen.queryByText("viaversion")).toBeNull()
  })

  it("draws a plan's stages as the run page does, a warned one open with its steps' facts", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        available({
          changes: [
            change({
              artifact: "chunky",
              status: "OUTDATED",
              installed: "Chunky-Bukkit-1.5.3.jar",
              version: "1.5.4",
              fileName: "Chunky-Bukkit-1.5.4.jar",
            }),
          ],
          steps: [
            {
              step: "RESOLVE",
              outcome: "WARNING",
              reason: "UNCLAIMED",
              service: "limbo",
              lines: [{ key: "run.reason", args: { reason: { kind: "choice", value: "unclaimed" } } }],
            },
          ],
        }),
      ).fetch,
    )
    draw()

    await screen.findByText("chunky")
    expect(screen.getByRole("heading", { name: "Last check" })).toBeTruthy()
    expect(screen.getByRole("button", { name: "Version lookup" }).getAttribute("aria-expanded")).toBe("true")
    // Once as the stage's pill, once as its step's line below the step and its service.
    expect(screen.getAllByText("No artefact claims this jar.")).toHaveLength(2)
    expect(screen.getByText("Look up versions on limbo")).toBeTruthy()
  })

  it("says so plainly when there is nothing rather than drawing an empty table", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        available({
          hasWork: false,
          changes: [change({ artifact: "vulcan", status: "UP_TO_DATE", installed: "Vulcan-2.9.0.jar" })],
        }),
      ).fetch,
    )
    draw()

    expect(await screen.findByText("Nothing to install")).toBeTruthy()
  })

  it("does not let an unreachable source read as nothing to do", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        available({
          hasWork: false,
          hasFailures: true,
          changes: [
            change({ artifact: "smp", status: "UP_TO_DATE", installed: "smp-0.9.1.jar" }),
            change({
              artifact: "packetevents",
              status: "UNRESOLVED",
              reason: { key: "report.words", args: { text: { kind: "text", value: "modrinth timed out" } } },
            }),
          ],
        }),
      ).fetch,
    )
    draw()

    await screen.findByText("packetevents")
    expect(screen.getByText("could not ask")).toBeTruthy()
    expect(screen.getByText(/incomplete/)).toBeTruthy()
  })

  it("does not call a status it does not know a source it could not ask", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        available({
          hasWork: false,
          hasFailures: true,
          changes: [change({ artifact: "packetevents", status: "SOMETHING_NEW", failure: true })],
        }),
      ).fetch,
    )
    draw()

    await screen.findByText("packetevents")
    expect(screen.getByText("unknown")).toBeTruthy()
    expect(screen.queryByText("could not ask")).toBeNull()
  })

  it("says what a run would install when nothing is installed yet", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        available({
          changes: [
            change({ artifact: "chunky", status: "MISSING", version: "1.6.0", fileName: "Chunky-Bukkit-1.6.0.jar" }),
          ],
        }),
      ).fetch,
    )
    draw()

    await screen.findByText("chunky")
    expect(screen.getByText("nothing")).toBeTruthy()
    expect(screen.getByText("1.6.0")).toBeTruthy()
  })

  it("keeps the artefact with no build for this version, and calls it unsupported", async () => {
    /**
     * Still listed though it is neither work nor a failure, because it answers why CoreProtect has no update.
     */
    vi.stubGlobal(
      "fetch",
      backend(
        available({
          hasWork: false,
          hasFailures: false,
          changes: [
            change({
              artifact: "coreprotect",
              status: "UNSUPPORTED",
              reason: {
                key: "report.no-build",
                args: {
                  artefact: { kind: "text", value: "coreprotect" },
                  minecraft: { kind: "text", value: "26.2" },
                  loader: { kind: "text", value: "paper" },
                },
              },
            }),
          ],
        }),
      ).fetch,
    )
    draw()

    await screen.findByText("coreprotect")
    expect(screen.getByText("unsupported")).toBeTruthy()
    expect(screen.queryByText(/incomplete/)).toBeNull()
    /** The reason shows on a tap of the dash, so a phone reaches it too. */
    expect(screen.queryByText(/no stable build/)).toBeNull()
    const dash = [...document.querySelectorAll<HTMLElement>('span[tabindex="0"]')].find(
      (element) => element.textContent === "\u2013",
    )
    expect(dash).toBeTruthy()
    fireEvent.pointerDown(dash!, { pointerType: "touch" })
    fireEvent.pointerUp(dash!, { pointerType: "touch" })
    dash!.focus()
    fireEvent.click(dash!)
    expect(
      (await screen.findAllByText(/coreprotect has no stable build for Minecraft 26\.2 on paper/)).length,
    ).toBeGreaterThan(0)
  })

  it("says how old the reading is", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        available({
          resolvedAt: new Date(Date.now() - 4 * 60 * 60 * 1000).toISOString(),
          changes: [
            change({
              artifact: "chunky",
              status: "OUTDATED",
              installed: "Chunky-Bukkit-1.5.3.jar",
              version: "1.5.4",
              fileName: "Chunky-Bukkit-1.5.4.jar",
            }),
          ],
        }),
      ).fetch,
    )
    draw()

    expect(await screen.findByText("4 hours ago")).toBeTruthy()
  })

  it("asks the sources again when the button is pressed, and redraws from that answer", async () => {
    /** The only way to skip Steward's six-hour cache, so it must replace what is on screen. */
    const wired = backend(
      available({
        changes: [
          change({
            artifact: "chunky",
            status: "OUTDATED",
            installed: "Chunky-Bukkit-1.5.3.jar",
            version: "1.5.4",
            fileName: "Chunky-Bukkit-1.5.4.jar",
          }),
        ],
      }),
      available({
        changes: [
          change({
            artifact: "chunky",
            status: "OUTDATED",
            installed: "Chunky-Bukkit-1.5.3.jar",
            version: "1.6.0",
            fileName: "Chunky-Bukkit-1.6.0.jar",
          }),
        ],
      }),
    )
    vi.stubGlobal("fetch", wired.fetch)
    draw()

    await screen.findByText("1.5.4")
    fireEvent.click(screen.getByRole("button", { name: "Check again" }))

    expect(await screen.findByText("1.6.0")).toBeTruthy()
    expect(wired.asked()).toContain("/api/updates/available?refresh")
  })

  it("only reads - it never asks for a run", async () => {
    const wired = backend(
      available({
        changes: [
          change({
            artifact: "chunky",
            status: "OUTDATED",
            installed: "Chunky-Bukkit-1.5.3.jar",
            version: "1.5.4",
            fileName: "Chunky-Bukkit-1.5.4.jar",
          }),
        ],
      }),
    )
    vi.stubGlobal("fetch", wired.fetch)
    draw()

    await screen.findByText("chunky")
    expect(wired.asked()).toContain("/api/updates/available")
    expect(wired.asked()).not.toContain("/api/updates")
  })

  it("renders Resource pack with its pack icon and formats paper consistently", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        available({
          changes: [
            change({
              service: undefined,
              artifact: "resource-pack",
              status: "OUTDATED",
              installed: "nordtal-resource-pack-0.9.3.zip",
              version: "0.9.4",
              fileName: "nordtal-resource-pack-0.9.4.zip",
            }),
            change({
              service: "smp",
              artifact: "paper",
              status: "OUTDATED",
              installed: "paper-26.2-119.jar",
              version: "26.2-121",
              fileName: "paper-26.2-121.jar",
            }),
          ],
        }),
      ).fetch,
    )
    draw()

    const packCells = await screen.findAllByText("Resource pack")
    expect(packCells.length).toBeGreaterThanOrEqual(2)
    expect(packCells[0].parentElement?.querySelector("svg")).not.toBeNull()
    expect(screen.getByText("Paper")).toBeTruthy()
  })
})
