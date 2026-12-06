import { cleanup, fireEvent, render, screen } from "@testing-library/react"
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

  it("keeps help behind a button beside the label and the essential consequence below the control", async () => {
    render(
      <Field label="Zoom" help="1 keeps the view as it is." explanation="Players notice the change at once.">
        <input />
      </Field>,
    )

    expect(screen.queryByText("1 keeps the view as it is.")).toBeNull()
    expect(screen.getByText("Players notice the change at once.")).toBeTruthy()
    const button = screen.getByRole("button", { name: "Help for Zoom" })
    fireEvent.click(button)
    expect((await screen.findByText("1 keeps the view as it is.")).isConnected).toBe(true)
    fireEvent.keyDown(document.activeElement ?? document.body, { key: "Escape" })
    await screen.findByRole("button", { name: "Help for Zoom" })
    expect(screen.queryByText("1 keeps the view as it is.")).toBeNull()
  })

  it("wires a rendered badge into aria-describedby and omits the badge id when no badge is passed", () => {
    render(
      <>
        <Field label="Database service" badge={<span>Provisioning</span>}>
          <input id="db-service" />
        </Field>
        <Field label="Budget">
          <input id="budget" />
        </Field>
      </>,
    )

    const owned = screen.getByLabelText("Database service")
    expect(owned.getAttribute("aria-describedby")).toBe("db-service-badge")
    expect(document.getElementById("db-service-badge")?.textContent).toBe("Provisioning")

    const plain = screen.getByLabelText("Budget")
    expect(plain.getAttribute("aria-describedby")).toBeNull()
    expect(document.getElementById("budget-badge")).toBeNull()
  })
})
