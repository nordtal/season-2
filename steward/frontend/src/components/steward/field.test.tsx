import { cleanup, render, screen } from "@testing-library/react"
import { afterEach, describe, expect, it } from "vitest"

import { Field } from "@/components/steward/field"

afterEach(cleanup)

describe("Field", () => {
  it("associates the label and error with a control that already has an id", () => {
    render(
      <Field label="Delay" error="Too long">
        <input id="delay-control" />
      </Field>,
    )

    const input = screen.getByLabelText("Delay")
    expect(input.id).toBe("delay-control")
    expect(input.getAttribute("aria-invalid")).toBe("true")
    expect(input.getAttribute("aria-describedby")).toBe("delay-control-error")
    expect(screen.getByRole("alert").id).toBe("delay-control-error")
  })
})
