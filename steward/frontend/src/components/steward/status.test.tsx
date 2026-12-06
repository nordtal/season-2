import { act, cleanup, render, screen } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { TooltipProvider } from "@/components/ui/tooltip"
import { CountBadge, ServiceState, Status, statusOf, verifiedHealthy } from "@/components/steward/status"
import type { HealthProof } from "@/lib/api"

describe("statusOf", () => {
  it("never makes an unknown value green", () => {
    expect(statusOf("run", "SOMETHING_NEW")).toBe("idle")
    expect(statusOf("artifact", "SOMETHING_NEW")).toBe("idle")
    expect(statusOf("payment", "OPEN")).toBe("idle")
  })

  it("keeps a stage under way amber and a stage that changed nothing grey", () => {
    expect(statusOf("stage", "RESTARTING")).toBe("warn")
    expect(statusOf("stage", "NOTHING_TO_DO")).toBe("idle")
    expect(statusOf("stage", "DONE")).toBe("ok")
  })

  it("reads failures as down in every domain that has them", () => {
    expect(statusOf("run", "FAILED")).toBe("down")
    expect(statusOf("stage", "FAILED")).toBe("down")
    expect(statusOf("artifact", "UNRESOLVED")).toBe("down")
  })
})

describe("Status", () => {
  it("draws the tone of the value", () => {
    const { container } = render(<Status domain="run" value="FAILED" />)
    expect(container.querySelector("[data-slot=status-badge]")?.getAttribute("data-tone")).toBe("down")
  })

  it("shows a count", () => {
    render(<CountBadge count={12} />)
    expect(screen.getByText("12")).toBeTruthy()
  })
})

const tone = (name: string) => screen.getByText(name).closest("[data-slot=status-badge]")?.getAttribute("data-tone")

function proof(over: Partial<HealthProof> = {}): HealthProof {
  return {
    kind: "checked",
    verified: true,
    retrying: false,
    unreadableInspection: false,
    listReadAt: "2026-12-06T10:00:00Z",
    inspectedAt: "2026-12-06T10:00:00Z",
    probeCompletedAt: "2026-12-06T09:59:55Z",
    probeExitCode: 0,
    failingStreak: 0,
    probeSequence: 41,
    healthExpiresAt: "2026-12-06T10:01:25Z",
    observedExpiresAt: "2026-12-06T10:01:30Z",
    producerGeneration: "gen-1",
    readSequence: 1,
    ...over,
  }
}

describe("ServiceState", () => {
  afterEach(() => {
    cleanup()
    vi.useRealTimers()
  })

  it("says Healthy with the green dot only for a passing health check", () => {
    render(
      <TooltipProvider>
        <ServiceState service={{ state: "running", health: "healthy" }} />
      </TooltipProvider>,
    )
    expect(tone("healthy")).toBe("healthy")
  })

  it("says Running in grey for a running service without a passing check", () => {
    render(
      <TooltipProvider>
        <ServiceState service={{ state: "running" }} />
      </TooltipProvider>,
    )
    expect(tone("running")).toBe("ok")
    expect(screen.queryByText("healthy")).toBeNull()
  })

  it("degrades retrying or unreadable health proof to Running", () => {
    const now = Date.parse("2026-12-06T10:00:30Z")
    expect(
      verifiedHealthy(
        { state: "running", health: "healthy", healthProof: proof({ verified: false, retrying: true }) },
        now,
      ),
    ).toBe(false)
    expect(
      verifiedHealthy(
        { state: "running", health: "healthy", healthProof: proof({ verified: false, unreadableInspection: true }) },
        now,
      ),
    ).toBe(false)

    render(
      <TooltipProvider>
        <ServiceState
          service={{ state: "running", health: "healthy", healthProof: proof({ verified: false, retrying: true }) }}
        />
      </TooltipProvider>,
    )
    expect(tone("running")).toBe("ok")
  })

  it("degrades verified Healthy to Running automatically when healthExpiresAt passes without network", () => {
    vi.useFakeTimers()
    vi.setSystemTime(new Date("2026-12-06T10:01:20Z"))
    render(
      <TooltipProvider>
        <ServiceState service={{ state: "running", health: "healthy", healthProof: proof() }} />
      </TooltipProvider>,
    )
    expect(tone("healthy")).toBe("healthy")

    act(() => {
      vi.advanceTimersByTime(6_000)
    })
    expect(tone("running")).toBe("ok")
    expect(screen.queryByText("healthy")).toBeNull()
  })
})
