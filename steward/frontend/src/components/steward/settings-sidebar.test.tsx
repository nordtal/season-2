import { cleanup, fireEvent, screen } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { PluginDescriptor } from "@/lib/api"
import { resetDrafts } from "@/lib/drafts"
import { Settings, backend, draw, entry, location } from "@/components/steward/configuration.fixtures"

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  resetDrafts()
})

function group(name: string, service = "smp", live = true) {
  return {
    ...location({ service, path: `${service}/${name}`, name, live }),
    revision: "r1",
    entries: [entry({ path: "enabled", key: "enabled", value: "true", type: "BOOLEAN" })],
  }
}

function smp(editors: Record<string, string> = {}): PluginDescriptor {
  return { service: "smp", id: "smp", editors }
}

function navLines(): string[] {
  const nav = screen.getByRole("navigation", { name: "Files" })
  return Array.from(nav.querySelectorAll("button")).map((node) => node.textContent?.trim() ?? "")
}

describe("the settings sidebar", () => {
  it("lists every group directly by name without repeating Nordtal's mark", async () => {
    vi.stubGlobal("fetch", backend({ "smp/wheel": group("wheel"), "smp/milestones": group("milestones") }, [smp()]))

    draw(<Settings service="smp" />)

    await screen.findByRole("button", { name: "Wheel" })
    expect(navLines()).toEqual(["Milestones", "Wheel"])
    for (const name of ["Milestones", "Wheel"]) {
      const row = screen.getByRole("button", { name })
      expect(row.hasAttribute("aria-expanded")).toBe(false)
      expect(row.querySelector("img")).toBeNull()
    }
  })

  it("groups topics and remaining groups by purpose instead of save or restart", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        "smp/wheel": group("wheel"),
        "smp/worlds": group("worlds", "smp", false),
        "smp/border": group("border"),
        "smp/rails": group("rails"),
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
      "BUTTON Worlds",
      "H2 Play",
      "BUTTON Gameplay",
      "H2 Rewards",
      "BUTTON Wheel",
    ])
  })

  it("notes on each field when a group applies after a restart", async () => {
    vi.stubGlobal("fetch", backend({ "smp/worlds": group("worlds", "smp", false) }))

    draw(<Settings service="smp" />)
    fireEvent.click(await screen.findByRole("button", { name: "Worlds" }))

    await screen.findByLabelText("Search this file")
    expect(screen.getByText("Applies after a restart")).toBeTruthy()
  })

  it("lists the groups the same way when no descriptor answers", async () => {
    vi.stubGlobal("fetch", backend({ "smp/wheel": group("wheel"), "smp/milestones": group("milestones") }))

    draw(<Settings service="smp" />)

    await screen.findByRole("button", { name: "Wheel" })
    expect(navLines()).toEqual(["Milestones", "Wheel"])
    expect(screen.getByRole("button", { name: "Wheel" }).querySelector("img")).toBeNull()
  })

  it("draws a group whose editor this page does not know with the form from its schema", async () => {
    vi.stubGlobal(
      "fetch",
      backend({ "smp/wheel": group("wheel"), "smp/milestones": group("milestones") }, [
        smp({ wheel: "an-editor-from-a-newer-jar" }),
      ]),
    )

    draw(<Settings service="smp" />)
    fireEvent.click(await screen.findByRole("button", { name: "Wheel" }))

    expect(await screen.findByLabelText("Search this file")).toBeTruthy()
  })
})
