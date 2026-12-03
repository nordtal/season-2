import { cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { AccessPage } from "@/pages/access"
import { assertElement, backend, draw, person, rowFor } from "@/pages/access.fixtures"

/**
 * The Users page's values: plain read-only cells without mystery modal triggers, and server-side sorting.
 */

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe("AccessPage - cell values stay plain text", () => {
  it("draws access, playtime, aura and spins without clickable pill buttons", async () => {
    vi.stubGlobal(
      "fetch",
      backend({ people: () => [person({ discordUsername: "alice", playtimeSeconds: 3_600, aura: 7, spins: 2 })] }),
    )
    draw(<AccessPage />)

    const row = await rowFor("alice")
    // Only the row's overflow menu button exists; figure and access cells are plain read-only text.
    const buttons = within(row).getAllByRole("button")
    expect(buttons.map((button) => button.getAttribute("aria-label"))).toEqual(["Actions for alice"])
    expect(row.textContent).toContain("1h")
    expect(row.textContent).toContain("7")
    expect(row.textContent).toContain("2")
  })
})

const SEEN = () => [
  person({ discordId: "1", discordUsername: "never" }),
  person({ discordId: "2", discordUsername: "earlier", lastSeen: "2026-09-01T00:00:00Z" }),
  person({ discordId: "3", discordUsername: "here", online: true, lastSeen: "2026-08-01T00:00:00Z" }),
  person({ discordId: "4", discordUsername: "later", lastSeen: "2026-09-20T00:00:00Z", aura: 5 }),
]
const order = () =>
  [...document.querySelectorAll<HTMLElement>("tbody tr")].map(
    (row) => row.querySelector(":scope > td:first-child a")?.textContent,
  )

const seen = async (name: string) =>
  assertElement((await rowFor(name)).querySelector('td[data-label="Last seen"]'), "last seen")

describe("AccessPage - last seen", () => {
  it("says Online, when the person was last online, or Never, in a column and under the person", async () => {
    vi.stubGlobal("fetch", backend({ people: SEEN }))
    draw(<AccessPage />)

    expect((await seen("here")).textContent).toBe("Online")
    expect((await seen("never")).textContent).toBe("Never")
    expect((await seen("earlier")).textContent).toMatch(/ago$/)
    expect((await rowFor("here")).querySelector(":scope > td:first-child")?.textContent).toContain("Online")
  })

  it("lists online people first and then by last seen, and sorts by a heading both ways", async () => {
    vi.stubGlobal("fetch", backend({ people: SEEN }))
    draw(<AccessPage />)

    await rowFor("never")
    expect(order()).toEqual(["here", "later", "earlier", "never"])
    expect(screen.getByRole("columnheader", { name: "Last seen" }).getAttribute("aria-sort")).toBe("descending")

    fireEvent.click(screen.getByRole("button", { name: "Aura" }))
    await waitFor(() => expect(order()[0]).toBe("later"))
    expect(screen.getByRole("columnheader", { name: "Aura" }).getAttribute("aria-sort")).toBe("descending")
    fireEvent.click(screen.getByRole("button", { name: "Aura" }))
    await waitFor(() => expect(order().at(-1)).toBe("later"))
    expect(screen.getByRole("columnheader", { name: "Aura" }).getAttribute("aria-sort")).toBe("ascending")
  })
})
