import { render, screen } from "@testing-library/react"
import { describe, expect, it } from "vitest"

import { CountBadge, Status, statusOf } from "@/components/steward/status"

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
