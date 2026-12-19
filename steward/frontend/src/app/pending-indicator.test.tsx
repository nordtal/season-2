import type { ReactNode } from "react"
import { cleanup, render, screen } from "@testing-library/react"
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

import { PhonePendingIndicator, SidebarPendingIndicator } from "@/app/pending-indicator"
import { TooltipProvider } from "@/components/ui/tooltip"
import type { Service } from "@/lib/api"
import { resetDrafts, setDraftValue } from "@/lib/drafts"
import { useServices } from "@/lib/queries"
import { queryResult } from "@/lib/query-fixtures"

vi.mock("@tanstack/react-router", () => ({
  Link: ({
    to,
    search,
    children,
    ...rest
  }: {
    to: string
    search?: Record<string, string>
    children: ReactNode
    [key: string]: unknown
  }) => {
    const query = search ? `?${new URLSearchParams(search).toString()}` : ""
    return (
      <a href={`${to}${query}`} {...rest}>
        {children}
      </a>
    )
  },
}))

vi.mock("@/lib/queries", () => ({
  useServices: vi.fn<typeof useServices>(),
}))

function serviceRow(service: string, pending = false): Service {
  return {
    service,
    containerId: `c-${service}`,
    state: "running",
    hasConsole: true,
    group: "game",
    inTopology: true,
    drift: "UP_TO_DATE",
    health: "healthy",
    restartPending: pending
      ? {
          since: "2026-10-19T10:00:00Z",
          reasons: [{ kind: "SETTING", key: `${service}/worlds`, markedAt: "2026-10-19T10:00:00Z" }],
        }
      : undefined,
  }
}

beforeEach(() => {
  vi.mocked(useServices).mockReturnValue(
    queryResult({
      services: [serviceRow("smp", false)],
      drift: { checkedAt: "2026-10-19T10:00:00Z", reached: true, unverifiable: [] },
    }),
  )
})

afterEach(() => {
  cleanup()
  resetDrafts()
})

describe("PendingIndicator", () => {
  it("renders nothing when there are no drafts and no pending restarts", () => {
    const { container } = render(
      <TooltipProvider>
        <SidebarPendingIndicator collapsed={false} onFollow={vi.fn<() => void>()} />
        <PhonePendingIndicator onFollow={vi.fn<() => void>()} />
      </TooltipProvider>,
    )
    expect(container.querySelector('[data-slot="pending-indicator"]')).toBeNull()
  })

  it("shows separate draft and restart counts in the expanded sidebar linking to /system?tab=pending", () => {
    setDraftValue("smp/border", "start-border-diameter", 400)
    setDraftValue("texts", "smp/test", { en: ["x"] })
    vi.mocked(useServices).mockReturnValue(
      queryResult({
        services: [serviceRow("smp", true)],
        drift: { checkedAt: "2026-10-19T10:00:00Z", reached: true, unverifiable: [] },
      }),
    )

    render(
      <TooltipProvider>
        <SidebarPendingIndicator collapsed={false} onFollow={vi.fn<() => void>()} />
      </TooltipProvider>,
    )

    const link = screen.getByRole("link", {
      name: "Unsaved drafts and pending restarts: 2 drafts, 1 restart",
    })
    expect(link.getAttribute("href")).toBe("/system?tab=pending")
    expect(screen.getByText("2 drafts")).toBeTruthy()
    expect(screen.getByText("1 restart")).toBeTruthy()
  })

  it("renders compact icon links in collapsed sidebar and phone bottom bar", () => {
    setDraftValue("smp/border", "start-border-diameter", 400)

    render(
      <TooltipProvider>
        <SidebarPendingIndicator collapsed onFollow={vi.fn<() => void>()} />
        <PhonePendingIndicator onFollow={vi.fn<() => void>()} />
      </TooltipProvider>,
    )

    const links = screen.getAllByRole("link", {
      name: "Unsaved drafts and pending restarts: 1 draft",
    })
    expect(links).toHaveLength(2)
    for (const link of links) {
      expect(link.getAttribute("href")).toBe("/system?tab=pending")
    }
  })
})
