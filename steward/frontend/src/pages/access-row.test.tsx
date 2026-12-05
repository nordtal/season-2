import { cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { AccessPage } from "@/pages/access"
import { assertElement, backend, badges, draw, person, rowFor } from "@/pages/access.fixtures"

/** The Users page's rows: the whole row opens the person's page, and the person keeps to one line. */

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe("AccessPage - the whole row opens the person's page", () => {
  it("opens the page from a click anywhere in the row outside a value", async () => {
    vi.stubGlobal("fetch", backend())
    const { router } = draw(<AccessPage />)

    const row = await rowFor("Ally")
    fireEvent.click(assertElement(row.querySelector('[data-label="Last seen"]'), "the last seen cell"))

    await waitFor(() => expect(router.state.location.pathname).toBe("/users/214906139328839681"))
  })

  it("leaves a click on the row actions trigger to its menu without navigating", async () => {
    vi.stubGlobal("fetch", backend({ people: () => [person({ discordUsername: "alice", aura: 10 })] }))
    const { router } = draw(<AccessPage />)

    const row = await rowFor("alice")
    const trigger = within(row).getByRole("button", { name: "Actions for alice" })
    fireEvent.pointerDown(trigger)
    fireEvent.click(trigger)
    expect(await screen.findByRole("menu")).toBeTruthy()
    expect(router.state.location.pathname).toBe("/")
  })

  it("leaves a tap on a tooltip to the tooltip, while a mouse click there opens the page", async () => {
    vi.stubGlobal(
      "fetch",
      backend({ people: () => [person({ discordUsername: "alice", lastSeen: "2026-10-01T00:00:00Z" })] }),
    )
    const { router } = draw(<AccessPage />)

    const line = assertElement(badges(await rowFor("alice")).firstElementChild, "the person's line")
    const seen = assertElement(line.querySelector("[tabindex]"), "last seen with its tip")
    fireEvent.pointerDown(seen, { pointerType: "touch" })
    fireEvent.click(seen)
    await new Promise((resolve) => setTimeout(resolve, 0))
    expect(router.state.location.pathname).toBe("/")

    fireEvent.pointerDown(seen, { pointerType: "mouse" })
    fireEvent.click(seen)
    await waitFor(() => expect(router.state.location.pathname).toBe("/users/100000000000000001"))
  })

  it("draws badges and a labelled last seen below the person on a phone", async () => {
    vi.stubGlobal("fetch", backend({ people: () => [person({ discordUsername: "boss", admin: true })] }))
    draw(<AccessPage />)

    const cell = assertElement(badges(await rowFor("boss")).firstElementChild, "the person's cell")
    const parts = [...cell.children].map((part) => part.textContent)
    expect(within(cell).getByLabelText("Admin")).toBeTruthy()
    expect(parts.at(-1)).toBe("Last seenNever")
  })
})
