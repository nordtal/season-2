import { cleanup, fireEvent, render, screen } from "@testing-library/react"
import { afterEach, beforeAll, describe, expect, it, vi } from "vitest"

import { Segmented, type SegmentedOption } from "@/components/steward/segmented"

const MANY_OPTIONS: SegmentedOption<string>[] = [
  { value: "", label: "All" },
  { value: "OVERDUE", label: "Overdue" },
  { value: "OPEN", label: "Open" },
  { value: "PAID", label: "Paid" },
  { value: "EXPIRED", label: "Expired" },
  { value: "CANCELLED", label: "Cancelled" },
  { value: "SUPERSEDED", label: "Superseded" },
]

beforeAll(() => {
  if (!Element.prototype.hasPointerCapture) Element.prototype.hasPointerCapture = () => false
  if (!Element.prototype.setPointerCapture) Element.prototype.setPointerCapture = () => {}
  if (!Element.prototype.releasePointerCapture) Element.prototype.releasePointerCapture = () => {}
  if (!Element.prototype.scrollIntoView) Element.prototype.scrollIntoView = () => {}
})

afterEach(cleanup)

describe("Segmented", () => {
  it("falls back to a compact select below sm when there are more than four options, including empty values", () => {
    const onChange = vi.fn<(next: string) => void>()
    render(<Segmented value="" options={MANY_OPTIONS} onChange={onChange} ariaLabel="Status" />)

    const group = screen.getByRole("radiogroup", { name: "Status" })
    expect(group.className).toContain("hidden")
    expect(group.className).toContain("sm:inline-flex")

    const trigger = screen.getByRole("combobox", { name: "Status" })
    expect(trigger.parentElement?.className).toContain("sm:hidden")
    fireEvent.click(trigger)
    fireEvent.click(screen.getByRole("option", { name: "Superseded" }))
    expect(onChange).toHaveBeenCalledWith("SUPERSEDED")
  })

  it("keeps four or fewer options inline without a separate select", () => {
    const onChange = vi.fn<(next: string) => void>()
    render(
      <Segmented
        value="all"
        options={[
          { value: "all", label: "All" },
          { value: "24h", label: "24h" },
          { value: "7d", label: "7d" },
          { value: "30d", label: "30d" },
        ]}
        onChange={onChange}
        ariaLabel="Time window"
      />,
    )

    expect(screen.getByRole("radiogroup", { name: "Time window" })).toBeTruthy()
    expect(screen.queryByRole("combobox", { name: "Time window" })).toBeNull()
  })
})
