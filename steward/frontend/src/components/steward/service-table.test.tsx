import { createMemoryHistory, createRootRoute, createRoute, createRouter, RouterProvider } from "@tanstack/react-router"
import { cleanup, render, screen } from "@testing-library/react"
import { afterEach, describe, expect, it } from "vitest"

import { ServiceTable } from "@/components/steward/service-table"
import { TooltipProvider } from "@/components/ui/tooltip"
import type { Service } from "@/lib/api"
import { tipOf } from "@/lib/test-elements"

afterEach(() => {
  cleanup()
})

function serviceRow(name: string, over: Partial<Service> = {}): Service {
  return {
    service: name,
    containerId: `id-${name}`,
    state: "running",
    health: "healthy",
    hasConsole: name === "smp",
    group: "game",
    inTopology: true,
    drift: "UP_TO_DATE",
    ...over,
  }
}

async function renderTable(rows: Service[]) {
  const rootRoute = createRootRoute({
    component: () => (
      <TooltipProvider>
        <ServiceTable groups={[{ id: "all", rows }]} />
      </TooltipProvider>
    ),
  })
  const indexRoute = createRoute({ getParentRoute: () => rootRoute, path: "/", component: () => null })
  const router = createRouter({
    routeTree: rootRoute.addChildren([indexRoute]),
    history: createMemoryHistory({ initialEntries: ["/"] }),
  })
  await router.load()
  return render(<RouterProvider router={router} />)
}

describe("ServiceTable restartPending badge", () => {
  it("renders a Restart pending badge with its reasons tooltip only on rows that wait for a restart", async () => {
    await renderTable([
      serviceRow("smp", {
        restartPending: {
          since: "2026-08-01T10:00:00Z",
          reasons: [{ kind: "SETTING", key: "smp/worlds", markedAt: "2026-08-01T10:00:00Z" }],
        },
      }),
      serviceRow("proxy"),
    ])

    const badges = screen.getAllByText("Restart pending")
    expect(badges).toHaveLength(1)
    expect(tipOf(badges[0])).toContain("smp/worlds")
  })
})
