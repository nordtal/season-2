import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from "@tanstack/react-router"
import { cleanup, fireEvent, render, screen, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { AvailableOperations, AvailableOperationsActions } from "@/pages/updates"
import { TooltipProvider } from "@/components/ui/tooltip"
import type { AvailableChange, UpdateCheckAttempt, UpdatePreview, UpdatePreviewItem } from "@/lib/api"
import { dateTime } from "@/lib/format"
import { artifactWorkKey, imageWorkKey } from "@/lib/update-preview"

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

function itemFromChange(ch: AvailableChange, over: Partial<UpdatePreviewItem> = {}): UpdatePreviewItem {
  const service = ch.service
  return {
    workKey: artifactWorkKey(service, ch.artifact),
    kind: ch.artifact === "resource-pack" ? "RESOURCE_PACK" : "ARTIFACT",
    service,
    artifact: ch.artifact,
    installed: ch.installed,
    proposed: ch.version,
    proposedFileName: ch.fileName,
    disposition: ch.held ? "HELD" : "READY",
    blockingReasons: ch.held ? ["SIBLING_LOOKUP_FAILURE"] : [],
    lookupStatus: ch.status,
    reason: ch.reason,
    ...over,
  }
}

function preview(over: Partial<UpdatePreview> = {}): UpdatePreview {
  const now = new Date().toISOString()
  const changes = over.changes ?? []
  const items = over.items ?? changes.filter((ch) => ch.work).map((ch) => itemFromChange(ch))
  return {
    scope: [],
    evaluatedAt: now,
    resolvedAt: now,
    resolverRevision: "res-1",
    previewRevision: "prev-1",
    seasonPrerelease: false,
    coverage: over.hasFailures ? "INCOMPLETE" : "COMPLETE",
    hasWork: items.some(
      (entry) => entry.disposition === "READY" || entry.disposition === "NEEDS_REPLACEMENT_CONFIRMATION",
    ),
    hasFailures: false,
    precondition: "precond-1",
    items,
    changes,
    findings: [],
    steps: [],
    localReplacements: [],
    ...over,
  }
}

function checkAttempt(over: Partial<UpdateCheckAttempt> = {}): UpdateCheckAttempt {
  const now = new Date().toISOString()
  return {
    id: "chk-1",
    status: "SUCCEEDED",
    attemptedAt: now,
    completedAt: now,
    resolverRevision: "res-2",
    previewRevision: "prev-2",
    lastUsableResolvedAt: now,
    ...over,
  }
}

function backend(
  initial: UpdatePreview | (() => Response),
  options: {
    fresh?: UpdatePreview
    checkPost?: () => Response
    checkGet?: () => Response
  } = {},
): { fetch: typeof fetch; asked: () => string[] } {
  let checked = false
  const mock = vi.fn<typeof fetch>(async (input, init) => {
    const url = requestUrl(input)
    if (url === "/api/updates/checks" && init?.method === "POST") {
      checked = true
      return options.checkPost ? options.checkPost() : json(202, checkAttempt())
    }
    if (url.startsWith("/api/updates/checks/")) {
      return options.checkGet ? options.checkGet() : json(200, checkAttempt())
    }
    if (url.startsWith("/api/updates/preview")) {
      if (checked && options.fresh) return json(200, options.fresh)
      return typeof initial === "function" ? initial() : json(200, initial)
    }
    if (url === "/api/updates/active") return json(200, { run: null })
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

/** Shows what a run would install from the shared planner preview without running one. */
describe("the available card", () => {
  it("names the jump rather than the filename and hides Last check on a clean check", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        preview({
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
    expect(screen.getAllByRole("row")).toHaveLength(2)
    expect(screen.getByText("1.5.3")).toBeTruthy()
    expect(screen.getByText("1.5.4")).toBeTruthy()
    expect(screen.getByText("outdated")).toBeTruthy()
    expect(screen.queryByText("Chunky-Bukkit-1.5.3.jar")).toBeNull()
    expect(screen.queryByRole("heading", { name: "Last check" })).toBeNull()
  })

  it("leaves out everything a run would not touch", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        preview({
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

  it("renders warning-only state with amber banner and expanded Last check even when table is empty", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        preview({
          hasWork: false,
          hasFailures: false,
          changes: [],
          items: [],
          findings: [
            {
              service: "limbo",
              workKeys: [],
              outcome: "WARNING",
              reason: "UNCLAIMED",
              sourceFailure: false,
              message: { key: "run.reason", args: { reason: { kind: "choice", value: "unclaimed" } } },
            },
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

    expect(await screen.findByText("Nothing to install")).toBeTruthy()
    expect(screen.getByText("Check finished with warnings")).toBeTruthy()
    expect(screen.getByText("Version check finished with warnings. Review the notes below.")).toBeTruthy()
    expect(screen.getByRole("heading", { name: "Last check" })).toBeTruthy()
    expect(screen.getByRole("button", { name: "Version lookup" }).getAttribute("aria-expanded")).toBe("true")
    expect(screen.getByText("Look up versions on limbo")).toBeTruthy()
  })

  it("distinguishes explicit source failure from non-source incomplete checks", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        preview({
          hasWork: false,
          hasFailures: true,
          coverage: "INCOMPLETE",
          changes: [
            change({
              artifact: "packetevents",
              status: "UNRESOLVED",
              reason: { key: "report.words", args: { text: { kind: "text", value: "modrinth timed out" } } },
            }),
          ],
          findings: [
            {
              service: "smp",
              workKeys: [artifactWorkKey("smp", "packetevents")],
              outcome: "FAILED",
              reason: "UNRESOLVED",
              sourceFailure: true,
              message: { key: "report.words", args: { text: { kind: "text", value: "modrinth timed out" } } },
            },
          ],
        }),
      ).fetch,
    )
    draw()

    await screen.findByText("packetevents")
    expect(screen.getByText("A source did not respond")).toBeTruthy()
    expect(screen.getByText("Update information is incomplete: a source did not respond.")).toBeTruthy()

    cleanup()
    vi.stubGlobal(
      "fetch",
      backend(
        preview({
          hasWork: false,
          hasFailures: true,
          coverage: "INCOMPLETE",
          changes: [change({ artifact: "smp", status: "MOUNT_MISSING" })],
          findings: [
            {
              service: "smp",
              workKeys: [artifactWorkKey("smp", "smp")],
              outcome: "FAILED",
              reason: "MOUNT_MISSING",
              sourceFailure: false,
            },
          ],
        }),
      ).fetch,
    )
    draw()

    await screen.findByText("no volume")
    expect(screen.getAllByText("Check incomplete").length).toBeGreaterThan(0)
    expect(screen.getByText("Update information is incomplete. Review the notes below.")).toBeTruthy()
    expect(screen.queryByText("A source did not respond")).toBeNull()
  })

  it("keeps unsupported artefacts without NO_VALUE dashes and reaches their reason via Not installed", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        preview({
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
    expect(document.body.textContent).not.toContain("\u2013")

    const trigger = screen.getByText("Not installed")
    fireEvent.pointerDown(trigger, { pointerType: "touch" })
    fireEvent.pointerUp(trigger, { pointerType: "touch" })
    trigger.focus()
    fireEvent.click(trigger)
    expect(
      (await screen.findAllByText(/coreprotect has no stable build for Minecraft 26\.2 on paper/)).length,
    ).toBeGreaterThan(0)
  })

  it("shows image-only planner rows with image identity, zero duplicate joins, and held count alongside warnings", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        preview({
          hasWork: true,
          hasFailures: false,
          changes: [
            change({
              service: "limbo",
              artifact: "limbo",
              status: "OUTDATED",
              work: true,
              held: true,
              installed: "limbo-0.17.0.jar",
              version: "0.18.0",
              fileName: "limbo-0.18.0.jar",
            }),
          ],
          items: [
            {
              workKey: artifactWorkKey("limbo", "limbo"),
              kind: "ARTIFACT",
              service: "limbo",
              artifact: "limbo",
              installed: "limbo-0.17.0.jar",
              proposed: "0.18.0",
              proposedFileName: "limbo-0.18.0.jar",
              disposition: "HELD",
              blockingReasons: ["ADMINISTRATIVE_HOLD"],
              lookupStatus: "OUTDATED",
            },
            {
              workKey: imageWorkKey("postgres"),
              kind: "FOREIGN_IMAGE",
              service: "postgres",
              artifact: "image",
              installed: "postgres:18",
              installedDigest: "sha256:1111222233334444",
              proposed: "postgres:18",
              proposedDigest: "sha256:aaaabbbbccccdddd",
              disposition: "READY",
              blockingReasons: [],
            },
          ],
          findings: [
            {
              service: "limbo",
              workKeys: [],
              outcome: "WARNING",
              reason: "UNCLAIMED",
              sourceFailure: false,
            },
          ],
        }),
      ).fetch,
    )
    draw()

    await screen.findByText("Container image")
    // Exactly 1 header row + 2 data rows (zero duplicates from work-key join).
    expect(screen.getAllByRole("row")).toHaveLength(3)
    expect(screen.getByText("postgres:18")).toBeTruthy()
    expect(screen.getByText("111122223333")).toBeTruthy()
    expect(screen.getByText("aaaabbbbcccc")).toBeTruthy()
    expect(screen.getByText("Held")).toBeTruthy()
    // Held count remains visible in Available card detail even when warnings coexist.
    expect(screen.getByText("1 held")).toBeTruthy()
    expect(screen.getByText("Check finished with warnings")).toBeTruthy()
    expect(screen.getByText("1")).toBeTruthy()
  })

  it("sorts the table ascending on first click and ranks HELD between MISSING and UNSUPPORTED", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        preview({
          changes: [
            change({ service: "smp", artifact: "chunky", status: "OUTDATED", installed: "a-1.0.jar", version: "1.1" }),
            change({ service: "limbo", artifact: "zeta", status: "MISSING", version: "2.0" }),
            change({
              service: "proxy",
              artifact: "held-plugin",
              status: "OUTDATED",
              held: true,
              installed: "h-1.0.jar",
              version: "1.2",
            }),
            change({ service: "smp", artifact: "old-plugin", status: "UNSUPPORTED" }),
          ],
        }),
      ).fetch,
    )
    draw()

    await screen.findByText("chunky")
    // Default severity order: OUTDATED (1) -> MISSING (2) -> HELD (3) -> UNSUPPORTED (4).
    const initialRows = screen.getAllByRole("row").slice(1)
    expect(within(initialRows[0]).getByText("chunky")).toBeTruthy()
    expect(within(initialRows[1]).getByText("zeta")).toBeTruthy()
    expect(within(initialRows[2]).getByText("held-plugin")).toBeTruthy()
    expect(within(initialRows[3]).getByText("old-plugin")).toBeTruthy()

    const serviceHeader = screen.getByRole("button", { name: "Service" })
    fireEvent.click(serviceHeader)
    const rowsAsc = screen.getAllByRole("row").slice(1)
    expect(within(rowsAsc[0]).getByText("Limbo")).toBeTruthy()

    fireEvent.click(serviceHeader)
    const rowsDesc = screen.getAllByRole("row").slice(1)
    expect(within(rowsDesc[0]).getByText("SMP")).toBeTruthy()
  })

  it("tracks manual check attempts and retains prior data and resolvedAt when a manual check fails", async () => {
    const fourHoursAgo = new Date(Date.now() - 4 * 60 * 60 * 1000).toISOString()
    const wired = backend(
      preview({
        resolvedAt: fourHoursAgo,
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
      {
        checkPost: () => json(202, checkAttempt({ status: "FAILED", error: "GitHub unreachable" })),
      },
    )
    vi.stubGlobal("fetch", wired.fetch)
    draw()

    expect(await screen.findByText("4 hours ago")).toBeTruthy()
    await screen.findByText("1.5.4")

    fireEvent.click(screen.getByRole("button", { name: "Check again" }))
    expect(await screen.findByText("GitHub unreachable")).toBeTruthy()
    expect(screen.getByText("Last successful check")).toBeTruthy()
    expect(screen.getByText(dateTime(fourHoursAgo))).toBeTruthy()
    expect(screen.getByText("4 hours ago")).toBeTruthy()
    expect(screen.getByText("1.5.4")).toBeTruthy()
    expect(wired.asked()).toContain("/api/updates/checks")
  })

  it("refreshes the preview after Check again succeeds via an explicit check attempt", async () => {
    const wired = backend(
      preview({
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
      {
        fresh: preview({
          previewRevision: "prev-2",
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
      },
    )
    vi.stubGlobal("fetch", wired.fetch)
    draw()

    await screen.findByText("1.5.4")
    fireEvent.click(screen.getByRole("button", { name: "Check again" }))

    expect(await screen.findByText("1.6.0")).toBeTruthy()
    expect(wired.asked()).toContain("/api/updates/checks")
    expect(wired.asked()).not.toContain("/api/updates")
  })

  it("renders Resource pack with its pack icon and formats paper consistently", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        preview({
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

  it("shows Failure with Retry on initial transport error while keeping Next live", async () => {
    vi.stubGlobal("fetch", backend(() => json(503, { error: "Agent offline", where: "steward-agent" })).fetch)
    draw()

    expect(await screen.findByText(/Agent offline/)).toBeTruthy()
    expect(screen.getByRole("button", { name: "Try again" })).toBeTruthy()
    expect(screen.getByText("Not scheduled")).toBeTruthy()
  })

  it("shows a neutral Held badge on the Available summary card when holds block all work", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        preview({
          hasWork: false,
          hasFailures: false,
          changes: [
            change({
              service: "limbo",
              artifact: "limbo",
              status: "OUTDATED",
              work: true,
              held: true,
              installed: "limbo-0.17.0.jar",
              version: "0.18.0",
              fileName: "limbo-0.18.0.jar",
            }),
          ],
          items: [
            {
              workKey: artifactWorkKey("limbo", "limbo"),
              kind: "ARTIFACT",
              service: "limbo",
              artifact: "limbo",
              installed: "limbo-0.17.0.jar",
              proposed: "0.18.0",
              proposedFileName: "limbo-0.18.0.jar",
              disposition: "HELD",
              blockingReasons: ["ADMINISTRATIVE_HOLD"],
              lookupStatus: "OUTDATED",
            },
          ],
        }),
      ).fetch,
    )
    draw()

    await screen.findByText("1 held")
    // Both the Available summary card and the held table row show the Held badge.
    expect(screen.getAllByText("Held")).toHaveLength(2)
    expect(screen.getByText("0")).toBeTruthy()
  })

  it("renders whole-stack RELEASE rows with Network and Release instead of Resource pack", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        preview({
          hasWork: true,
          hasFailures: false,
          changes: [],
          items: [
            {
              workKey: "stack:release",
              kind: "RELEASE",
              artifact: "release",
              installed: "0.17.0",
              proposed: "0.18.0",
              disposition: "READY",
              blockingReasons: [],
            },
          ],
        }),
      ).fetch,
    )
    draw()

    const networkCell = await screen.findByText("Network")
    expect(networkCell.parentElement?.querySelector("svg")).not.toBeNull()
    expect(screen.getByText("Release")).toBeTruthy()
    expect(screen.queryByText("Resource pack")).toBeNull()
  })
})
