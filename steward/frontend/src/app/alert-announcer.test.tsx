import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { cleanup, render, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { AlertAnnouncer } from "@/app/alert-announcer"

function json(body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status: 200,
    headers: { "Content-Type": "application/json" },
  })
}

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe("AlertAnnouncer", () => {
  it("keeps one polite live region mounted and announces changes in open alerts without role=alert", async () => {
    let alertsBody: unknown = { checkedAt: new Date().toISOString(), level: "ok", alerts: [] }
    vi.stubGlobal(
      "fetch",
      vi.fn<(url: string) => Promise<Response>>(async (url: string) => {
        if (url === "/api/alerts") return json(alertsBody)
        throw new Error(`unexpected fetch: ${url}`)
      }),
    )

    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={queryClient}>
        <AlertAnnouncer />
      </QueryClientProvider>,
    )

    const region = document.querySelector("[data-alert-announcer]")
    expect(region).not.toBeNull()
    expect(region?.getAttribute("aria-live")).toBe("polite")
    expect(region?.getAttribute("role")).toBe("status")

    await waitFor(() => expect(queryClient.getQueryData(["alerts"])).toBeDefined())
    expect(region?.textContent).toBe("")

    alertsBody = {
      checkedAt: new Date().toISOString(),
      level: "down",
      alerts: [
        {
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
    }
    await queryClient.invalidateQueries({ queryKey: ["alerts"] })
    await waitFor(() => expect(region?.textContent).toContain("Hunger Games is not running"))

    alertsBody = {
      level: "warn",
      unreadable: "docker socket refused",
      alerts: [],
    }
    await queryClient.invalidateQueries({ queryKey: ["alerts"] })
    await waitFor(() => expect(region?.textContent).toContain("docker socket refused"))

    alertsBody = { checkedAt: new Date().toISOString(), level: "ok", alerts: [] }
    await queryClient.invalidateQueries({ queryKey: ["alerts"] })
    await waitFor(() => expect(region?.textContent).toBe("All alerts cleared"))

    alertsBody = {
      checkedAt: new Date().toISOString(),
      level: "down",
      alerts: [
        {
          type: "service",
          level: "down",
          subject: "smp",
          title: { key: "alert.not-running", args: { service: { kind: "text", value: "smp" } } },
          detail: [],
          measured: [],
          path: "/services/smp",
        },
      ],
    }
    await queryClient.invalidateQueries({ queryKey: ["alerts"] })
    await waitFor(() => expect(region?.textContent).toContain("SMP is not running"))

    alertsBody = { checkedAt: new Date().toISOString(), level: "ok", alerts: [] }
    await queryClient.invalidateQueries({ queryKey: ["alerts"] })
    await waitFor(() => expect(region?.textContent).toBe("All alerts cleared"))
  })
})
