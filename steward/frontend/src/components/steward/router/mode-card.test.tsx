import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from "@tanstack/react-router"
import { cleanup, render, screen, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { ModeCard } from "@/components/steward/router/mode-card"
import { TooltipProvider } from "@/components/ui/tooltip"
import type { Alert, Router, Service } from "@/lib/api"
import { tipOf } from "@/lib/test-elements"

const ROUTER: Router = {
  opening: "LAUNCHED",
  maintenance: false,
  mode: "HUNGER_GAMES",
  anchoredGrants: 0,
}

const SERVICES: Service[] = [
  {
    service: "hunger-games",
    containerId: "a",
    state: "running",
    hasConsole: true,
    group: "game",
    inTopology: true,
    drift: "UP_TO_DATE",
    health: "healthy",
    players: 2,
  },
  {
    service: "smp",
    containerId: "b",
    state: "exited",
    hasConsole: true,
    group: "game",
    inTopology: true,
    drift: "UP_TO_DATE",
    alert: "down",
  },
]

const SMP_ALERT: Alert = {
  actor: { kind: "STEWARD" },
  type: "service",
  level: "down",
  subject: "smp",
  title: { key: "alert.not-running", args: { service: { kind: "text", value: "smp" } } },
  detail: [
    {
      key: "alert.docker-state",
      args: {
        service: { kind: "text", value: "smp" },
        state: { kind: "text", value: "exited" },
      },
    },
  ],
  measured: [],
  path: "/services/smp",
  target: { kind: "service", id: "smp" },
}

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe("ModeCard - alert cause on failed server badge", () => {
  it("shows the service alert cause in the tooltip of the failed server state badge", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => new Response(JSON.stringify({}), { status: 200 })),
    )

    const root = createRootRoute()
    const routeTree = root.addChildren([
      createRoute({
        getParentRoute: () => root,
        path: "/",
        component: () => <ModeCard router={ROUTER} services={SERVICES} alerts={[SMP_ALERT]} />,
      }),
      createRoute({ getParentRoute: () => root, path: "/services/$name", component: () => null }),
    ])
    const router = createRouter({ routeTree, history: createMemoryHistory({ initialEntries: ["/"] }) })
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })

    render(
      <QueryClientProvider client={queryClient}>
        <TooltipProvider>
          <RouterProvider router={router} />
        </TooltipProvider>
      </QueryClientProvider>,
    )

    const failedBadge = await screen.findByText("failed")
    await waitFor(() => expect(tipOf(failedBadge)).toContain("SMP is not running"))
    expect(tipOf(failedBadge)).toContain("Docker reports the state exited")
  })
})
