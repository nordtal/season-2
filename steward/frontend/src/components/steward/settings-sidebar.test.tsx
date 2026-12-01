import { cleanup, fireEvent, screen } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { PluginDescriptor } from "@/lib/api"
import { resetDrafts } from "@/lib/drafts"
import { documentOf } from "@/lib/setting-fixtures"
import { Settings, backend, draw } from "@/components/steward/configuration.fixtures"

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  resetDrafts()
})

function smp(editors: Record<string, string> = {}): PluginDescriptor {
  return { service: "smp", id: "smp", editors }
}

function navLines(): string[] {
  const nav = screen.getByRole("navigation", { name: "Files" })
  return Array.from(nav.querySelectorAll("button")).map((node) => node.textContent?.trim() ?? "")
}

describe("the settings sidebar", () => {
  it("lists every group directly by name without repeating Nordtal's mark", async () => {
    vi.stubGlobal(
      "fetch",
      backend({ "smp/wheel": documentOf("smp/wheel"), "smp/milestones": documentOf("smp/milestones") }, [smp()]),
    )

    draw(<Settings service="smp" />)

    await screen.findByRole("button", { name: "Wheel" })
    expect(navLines()).toEqual(["Milestones", "Wheel"])
    for (const name of ["Milestones", "Wheel"]) {
      const row = screen.getByRole("button", { name })
      expect(row.hasAttribute("aria-expanded")).toBe(false)
      expect(row.querySelector("img")).toBeNull()
    }
  })

  it("groups topics by purpose instead of save or restart", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        "smp/wheel": documentOf("smp/wheel"),
        "smp/worlds": { ...documentOf("smp/worlds"), live: false },
        "smp/border": documentOf("smp/border"),
        "smp/rails": documentOf("smp/rails"),
      }),
    )

    draw(<Settings service="smp" />)

    await screen.findByRole("button", { name: "Wheel" })
    const nav = screen.getByRole("navigation", { name: "Files" })
    expect(
      Array.from(nav.querySelectorAll("h2, button")).map((node) => `${node.tagName} ${node.textContent?.trim()}`),
    ).toEqual([
      "H2 World",
      "BUTTON Border",
      "BUTTON Worlds and distances",
      "H2 Play",
      "BUTTON Gameplay",
      "H2 Rewards",
      "BUTTON Wheel",
    ])
  })

  it("counts the changed settings of every group a topic edits, and shows nothing where none changed", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        "smp/worlds": documentOf("smp/worlds", { "world-nether": "underworld" }),
        "smp/distances": documentOf("smp/distances", { "view-distance": 6, "simulation-distance": 4 }),
        "smp/wheel": documentOf("smp/wheel"),
      }),
    )

    draw(<Settings service="smp" />)

    const worlds = await screen.findByRole("button", { name: "Worlds and distances 3 changed settings" })
    expect(worlds.textContent).toContain("3")
    expect(screen.getByRole("button", { name: "Wheel" }).textContent?.trim()).toBe("Wheel")
  })

  it("opens a hand-crafted topic workspace when a topic is clicked", async () => {
    vi.stubGlobal("fetch", backend({ "smp/worlds": { ...documentOf("smp/worlds"), live: false } }))

    draw(<Settings service="smp" />)
    fireEvent.click(await screen.findByRole("button", { name: "Worlds and distances" }))

    expect(await screen.findByRole("heading", { name: "Worlds and distances" })).toBeTruthy()
  })

  it("lists the groups the same way when no descriptor answers", async () => {
    vi.stubGlobal(
      "fetch",
      backend({ "smp/wheel": documentOf("smp/wheel"), "smp/milestones": documentOf("smp/milestones") }),
    )

    draw(<Settings service="smp" />)

    await screen.findByRole("button", { name: "Wheel" })
    expect(navLines()).toEqual(["Milestones", "Wheel"])
    expect(screen.getByRole("button", { name: "Wheel" }).querySelector("img")).toBeNull()
  })
})
