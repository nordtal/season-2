import { cleanup, fireEvent, render, screen } from "@testing-library/react"
import { afterEach, describe, expect, it } from "vitest"

import { RunRail } from "@/components/steward/run-rail"
import type { RailStep } from "@/lib/run-stages"

afterEach(() => {
  cleanup()
})

describe("RunRail refresh synchronization", () => {
  it("expands a stage automatically when a refresh transitions its verdict to warning or failed", () => {
    const cleanStep: RailStep[] = [
      {
        step: "RESOLVE",
        outcome: "DONE",
        service: "smp",
        lines: [{ key: "report.words", args: { text: { kind: "text", value: "All up to date" } } }],
      },
    ]
    const warnedStep: RailStep[] = [
      {
        step: "RESOLVE",
        outcome: "WARNING",
        service: "smp",
        lines: [{ key: "report.words", args: { text: { kind: "text", value: "Unclaimed jar found" } } }],
      },
    ]

    const { rerender } = render(<RunRail steps={cleanStep} kind="UPDATE" />)
    const button = screen.getByRole("button", { name: "Version lookup" })
    expect(button.getAttribute("aria-expanded")).toBe("false")

    rerender(<RunRail steps={warnedStep} kind="UPDATE" />)
    expect(button.getAttribute("aria-expanded")).toBe("true")
    expect(screen.getByText("Unclaimed jar found")).toBeTruthy()

    // Operator can still collapse it manually.
    fireEvent.click(button)
    expect(button.getAttribute("aria-expanded")).toBe("false")

    // A new check revision re-opens a warned stage cleanly.
    rerender(<RunRail steps={warnedStep} kind="UPDATE" revision="prev-2" />)
    expect(screen.getByRole("button", { name: "Version lookup" }).getAttribute("aria-expanded")).toBe("true")
  })
})
