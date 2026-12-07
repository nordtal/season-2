import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from "@tanstack/react-router"
import { cleanup, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { NavList } from "@/app/app-sidebar"
import { navigation } from "@/app/navigation"
import { SidebarProvider } from "@/components/ui/sidebar"
import { TooltipProvider } from "@/components/ui/tooltip"
import { navEntryIdForAlert } from "@/lib/alerts"
import type { Alert } from "@/lib/api"
import { asElement, tipOf } from "@/lib/test-elements"
import { NETWORK_MAP } from "@/lib/query-fixtures"

const nothing = () => null

function json(body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status: 200,
    headers: { "Content-Type": "application/json" },
  })
}

function service(over: Record<string, unknown> = {}) {
  return {
    service: "smp",
    containerId: "abc",
    image: "ghcr.io/nordtal/smp:1",
    state: "running",
    status: "Up 3 hours (healthy)",
    hasConsole: true,
    drift: "UP_TO_DATE",
    health: "healthy",
    ...over,
  }
}

function draw(fetchImpl: ReturnType<typeof vi.fn>) {
  vi.stubGlobal("fetch", fetchImpl)

  const root = createRootRoute()
  const routeTree = root.addChildren([
    createRoute({ getParentRoute: () => root, path: "/", component: () => <NavList /> }),
    createRoute({ getParentRoute: () => root, path: "/network", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/services/$name", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/npcs", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/translations", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/operations", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/runs/$id", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/backups", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/backups/$id", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/users", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/payments", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/journal", component: nothing }),
    createRoute({ getParentRoute: () => root, path: "/system", component: nothing }),
  ])
  const router = createRouter({ routeTree, history: createMemoryHistory({ initialEntries: ["/"] }) })
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })

  return render(
    <QueryClientProvider client={queryClient}>
      <TooltipProvider>
        <SidebarProvider>
          <RouterProvider router={router} />
        </SidebarProvider>
      </TooltipProvider>
    </QueryClientProvider>,
  )
}

function row(name: string): HTMLElement {
  const link = screen
    .getAllByText(name)
    .map((el) => el.closest("a"))
    .find((el): el is HTMLAnchorElement => el !== null)
  return asElement(link ?? null)
}

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe("NavList - health dots and open alert cues", () => {
  it("marks the one unhealthy service and draws nothing on the healthy ones", async () => {
    const fetchImpl = vi.fn<(url: string) => Promise<Response>>(async (url: string) => {
      if (url === "/api/topology") return json(NETWORK_MAP)
      if (url === "/api/alerts") return json({ checkedAt: new Date().toISOString(), level: "ok", alerts: [] })
      if (url === "/api/services") {
        return json({
          services: [
            service({ service: "smp" }),
            service({ service: "limbo", state: "exited", status: "Exited (1)", alert: "down" }),
          ],
          drift: { checkedAt: new Date().toISOString(), reached: true, unverifiable: [] },
        })
      }
      throw new Error(`the sidebar asked for ${url}, which this test did not expect`)
    })
    draw(fetchImpl)

    await waitFor(() => expect(within(row("Limbo")).getByLabelText("unhealthy")).toBeTruthy())
    /** The word shows on hover too, as Steward's own tooltip. */
    expect(tipOf(within(row("Limbo")).getByLabelText("unhealthy"))).toBe("unhealthy")

    expect(within(row("SMP")).queryByLabelText(/./)).toBeNull()

    const calls = fetchImpl.mock.calls.filter(([url]) => url === "/api/services")
    expect(calls.length).toBe(1)
  })

  it("never shows the fine colour before the query has answered", async () => {
    const fetchImpl = vi.fn<(url: string) => Promise<Response>>((url: string) =>
      url === "/api/topology"
        ? Promise.resolve(json(NETWORK_MAP))
        : url === "/api/alerts"
          ? Promise.resolve(json({ checkedAt: new Date().toISOString(), level: "ok", alerts: [] }))
          : new Promise<Response>(() => {}),
    )
    draw(fetchImpl)

    await waitFor(() => expect(within(row("SMP")).getByLabelText(/not read/i)).toBeTruthy())
    expect(within(row("Limbo")).getByLabelText(/not read/i)).toBeTruthy()
  })

  it("marks navigation entries with red or amber alert dots whose accessible name gives the cause", async () => {
    const fetchImpl = vi.fn<(url: string) => Promise<Response>>(async (url: string) => {
      if (url === "/api/topology") return json(NETWORK_MAP)
      if (url === "/api/services") {
        return json({
          services: [service({ service: "proxy" }), service({ service: "smp" }), service({ service: "limbo" })],
          drift: { checkedAt: new Date().toISOString(), reached: true, unverifiable: [] },
        })
      }
      if (url === "/api/alerts") {
        return json({
          checkedAt: new Date().toISOString(),
          level: "down",
          alerts: [
            {
              type: "backup",
              level: "warn",
              subject: "offsite copy",
              title: { key: "alert.no-offsite", args: {} },
              detail: [{ key: "alert.missing", args: { subject: { kind: "text", value: "offsite copy" } } }],
              measured: [],
              path: "/backups",
            },
            {
              actor: { kind: "STEWARD" },
              type: "service",
              level: "down",
              subject: "hunger-games",
              title: { key: "alert.not-running", args: { service: { kind: "text", value: "hunger-games" } } },
              detail: [
                {
                  key: "alert.docker-state",
                  args: {
                    service: { kind: "text", value: "hunger-games" },
                    state: { kind: "text", value: "exited" },
                  },
                },
              ],
              measured: [],
              path: "/services/hunger-games",
            },
          ],
        })
      }
      throw new Error(`the sidebar asked for ${url}, which this test did not expect`)
    })
    draw(fetchImpl)

    const backupsDot = await waitFor(() => within(row("Updates & Backups")).getByRole("img"))
    expect(backupsDot.getAttribute("data-alert-dot")).toBe("warn")
    expect(backupsDot.className).toContain("bg-warning")
    expect(backupsDot.getAttribute("aria-label")).toBe("No offsite copy yet")

    const overviewDot = await waitFor(() => within(row("Overview")).getByRole("img"))
    expect(overviewDot.getAttribute("data-alert-dot")).toBe("down")
    expect(overviewDot.className).toContain("bg-destructive-text")
    expect(overviewDot.getAttribute("aria-label")).toContain("Hunger Games is not running")
    expect(within(row("Network")).queryByRole("img")).toBeNull()
    expect(within(row("System")).queryByRole("img")).toBeNull()
  })

  it("routes infrastructure service outages to System and non-sidebar game outages to Overview without flagging Network", async () => {
    const fetchImpl = vi.fn<(url: string) => Promise<Response>>(async (url: string) => {
      if (url === "/api/topology") return json(NETWORK_MAP)
      if (url === "/api/services") {
        return json({
          services: [
            service({ service: "proxy", group: "network" }),
            service({ service: "smp", group: "game" }),
            service({ service: "limbo", group: "game" }),
            service({ service: "postgres", group: "infrastructure" }),
          ],
          drift: { checkedAt: new Date().toISOString(), reached: true, unverifiable: [] },
        })
      }
      if (url === "/api/alerts") {
        return json({
          checkedAt: new Date().toISOString(),
          level: "down",
          alerts: [
            {
              actor: { kind: "STEWARD" },
              type: "service",
              level: "down",
              subject: "postgres",
              title: { key: "alert.not-running", args: { service: { kind: "text", value: "postgres" } } },
              detail: [
                {
                  key: "alert.docker-state",
                  args: {
                    service: { kind: "text", value: "postgres" },
                    state: { kind: "text", value: "exited" },
                  },
                },
              ],
              measured: [],
              path: "/services/postgres",
              target: { kind: "service", id: "postgres" },
            },
          ],
        })
      }
      throw new Error(`the sidebar asked for ${url}, which this test did not expect`)
    })
    draw(fetchImpl)

    const systemDot = await waitFor(() => within(row("System")).getByRole("img"))
    expect(systemDot.getAttribute("data-alert-dot")).toBe("down")
    expect(systemDot.className).toContain("bg-destructive-text")
    expect(systemDot.getAttribute("aria-label")).toContain("Postgres is not running")
    await waitFor(() => expect(within(row("Network")).queryByRole("img")).toBeNull())

    const groups = navigation()
    const serviceRows = [
      { service: "caddy", group: "infrastructure" as const },
      { service: "steward", group: "infrastructure" as const },
      { service: "steward-agent", group: "infrastructure" as const },
      { service: "steward-bunq", group: "infrastructure" as const },
      { service: "postgres", group: "infrastructure" as const },
      { service: "hunger-games", group: "game" as const },
    ]
    for (const infra of ["caddy", "steward", "steward-agent", "steward-bunq", "postgres"]) {
      const alert: Alert = {
        actor: { kind: "STEWARD" },
        type: "service",
        level: "down",
        subject: infra,
        title: { key: "alert.not-running", args: { service: { kind: "text", value: infra } } },
        detail: [],
        measured: [],
        path: `/services/${infra}`,
        target: { kind: "service", id: infra },
      }
      expect(navEntryIdForAlert(alert, groups, serviceRows)).toBe("system")
    }
    expect(
      navEntryIdForAlert(
        {
          actor: { kind: "STEWARD" },
          type: "service",
          level: "down",
          subject: "hunger-games",
          title: { key: "alert.not-running", args: { service: { kind: "text", value: "hunger-games" } } },
          detail: [],
          measured: [],
          path: "/services/hunger-games",
          target: { kind: "service", id: "hunger-games" },
        },
        groups,
        serviceRows,
      ),
    ).toBe("overview")
  })

  it("hides stale alert dots when the latest alerts reading is unreadable", async () => {
    const fetchImpl = vi.fn<(url: string) => Promise<Response>>(async (url: string) => {
      if (url === "/api/topology") return json(NETWORK_MAP)
      if (url === "/api/services") {
        return json({
          services: [service({ service: "proxy" }), service({ service: "smp" }), service({ service: "limbo" })],
          drift: { checkedAt: new Date().toISOString(), reached: true, unverifiable: [] },
        })
      }
      if (url === "/api/alerts") {
        return json({
          checkedAt: new Date().toISOString(),
          level: "warn",
          unreadable: "docker socket refused",
          alerts: [
            {
              type: "backup",
              level: "warn",
              subject: "offsite copy",
              title: { key: "alert.no-offsite", args: {} },
              detail: [],
              measured: [],
              path: "/backups",
            },
          ],
        })
      }
      throw new Error(`the sidebar asked for ${url}, which this test did not expect`)
    })
    draw(fetchImpl)

    await waitFor(() => expect(fetchImpl.mock.calls.some(([url]) => url === "/api/alerts")).toBe(true))
    await waitFor(() => expect(within(row("SMP")).queryByLabelText(/not read/i)).toBeNull())
    expect(within(row("Updates & Backups")).queryByRole("img")).toBeNull()
    expect(document.querySelector("[data-alert-dot]")).toBeNull()
    const unavailable = await screen.findByText("Alerts unavailable")
    expect(tipOf(unavailable)).toContain("docker socket refused")
  })

  it("keeps keyboard focus on an expanded navigation link when alerts appear and clear", async () => {
    let alertsBody: unknown = { checkedAt: new Date().toISOString(), level: "ok", alerts: [] }
    const fetchImpl = vi.fn<(url: string) => Promise<Response>>(async (url: string) => {
      if (url === "/api/topology") return json(NETWORK_MAP)
      if (url === "/api/services") {
        return json({
          services: [service({ service: "proxy" }), service({ service: "smp" }), service({ service: "limbo" })],
          drift: { checkedAt: new Date().toISOString(), reached: true, unverifiable: [] },
        })
      }
      if (url === "/api/alerts") return json(alertsBody)
      throw new Error(`the sidebar asked for ${url}, which this test did not expect`)
    })

    vi.stubGlobal("fetch", fetchImpl)
    const root = createRootRoute()
    const routeTree = root.addChildren([
      createRoute({ getParentRoute: () => root, path: "/", component: () => <NavList /> }),
      createRoute({ getParentRoute: () => root, path: "/network", component: nothing }),
      createRoute({ getParentRoute: () => root, path: "/services/$name", component: nothing }),
      createRoute({ getParentRoute: () => root, path: "/npcs", component: nothing }),
      createRoute({ getParentRoute: () => root, path: "/translations", component: nothing }),
      createRoute({ getParentRoute: () => root, path: "/operations", component: nothing }),
      createRoute({ getParentRoute: () => root, path: "/runs/$id", component: nothing }),
      createRoute({ getParentRoute: () => root, path: "/backups", component: nothing }),
      createRoute({ getParentRoute: () => root, path: "/backups/$id", component: nothing }),
      createRoute({ getParentRoute: () => root, path: "/users", component: nothing }),
      createRoute({ getParentRoute: () => root, path: "/payments", component: nothing }),
      createRoute({ getParentRoute: () => root, path: "/journal", component: nothing }),
      createRoute({ getParentRoute: () => root, path: "/system", component: nothing }),
    ])
    const router = createRouter({ routeTree, history: createMemoryHistory({ initialEntries: ["/"] }) })
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={queryClient}>
        <TooltipProvider>
          <SidebarProvider>
            <RouterProvider router={router} />
          </SidebarProvider>
        </TooltipProvider>
      </QueryClientProvider>,
    )

    const backupsLink = await waitFor(() => row("Updates & Backups"))
    backupsLink.focus()
    expect(document.activeElement).toBe(backupsLink)

    alertsBody = {
      checkedAt: new Date().toISOString(),
      level: "warn",
      alerts: [
        {
          type: "backup",
          level: "warn",
          subject: "offsite copy",
          title: { key: "alert.no-offsite", args: {} },
          detail: [],
          measured: [],
          path: "/backups",
        },
      ],
    }
    await queryClient.invalidateQueries({ queryKey: ["alerts"] })
    await waitFor(() => expect(within(row("Updates & Backups")).getByRole("img")).toBeTruthy())
    expect(document.activeElement).toBe(backupsLink)

    alertsBody = { checkedAt: new Date().toISOString(), level: "ok", alerts: [] }
    await queryClient.invalidateQueries({ queryKey: ["alerts"] })
    await waitFor(() => expect(within(row("Updates & Backups")).queryByRole("img")).toBeNull())
    expect(document.activeElement).toBe(backupsLink)
  })

  it("omits an absent Discord Bot entry and shows no pulsing not-read dot once services load", async () => {
    const fetchImpl = vi.fn<(url: string) => Promise<Response>>(async (url: string) => {
      if (url === "/api/topology") return json(NETWORK_MAP)
      if (url === "/api/alerts") return json({ checkedAt: new Date().toISOString(), level: "ok", alerts: [] })
      if (url === "/api/services") {
        return json({
          services: [service({ service: "smp" }), service({ service: "limbo" })],
          drift: { checkedAt: new Date().toISOString(), reached: true, unverifiable: [] },
        })
      }
      throw new Error(`unexpected ${url}`)
    })
    draw(fetchImpl)

    await waitFor(() => expect(fetchImpl).toHaveBeenCalledWith("/api/services", expect.anything()))
    await waitFor(() => expect(screen.queryByText("Discord bot")).toBeNull())
    await waitFor(() => expect(within(row("Network")).queryByLabelText(/not read/i)).toBeNull())
  })

  it("keeps the unknown status indicator when /api/services fails", async () => {
    const fetchImpl = vi.fn<(url: string) => Promise<Response>>(async (url: string) => {
      if (url === "/api/topology") return json(NETWORK_MAP)
      if (url === "/api/alerts") return json({ checkedAt: new Date().toISOString(), level: "ok", alerts: [] })
      if (url === "/api/services") return new Response("error", { status: 500 })
      throw new Error(`unexpected ${url}`)
    })
    draw(fetchImpl)

    await waitFor(() => expect(fetchImpl).toHaveBeenCalledWith("/api/services", expect.anything()))
    expect(within(row("Network")).getByLabelText(/not read/i)).toBeTruthy()
    expect(screen.getByText("Discord bot")).toBeTruthy()
  })
})
