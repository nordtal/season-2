import { cleanup, fireEvent, screen, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { PluginDescriptor } from "@/lib/api"
import { resetDrafts, setDraftValue } from "@/lib/drafts"
import { t } from "@/lib/texts"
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
      backend(
        {
          "smp/wheel": documentOf("smp/wheel"),
          "smp/milestones": documentOf("smp/milestones"),
          "smp/border": documentOf("smp/border"),
        },
        [smp()],
      ),
    )

    draw(<Settings service="smp" />)

    await screen.findByRole("button", { name: "Wheel" })
    expect(navLines()).toEqual(["Border", "Milestones", "Wheel"])
    for (const name of ["Border", "Milestones", "Wheel"]) {
      const row = screen.getByRole("button", { name })
      expect(row.hasAttribute("aria-expanded")).toBe(false)
      expect(row.querySelector("img")).toBeNull()
    }
  })

  it("groups topics by purpose, in the order an admin reaches for them", async () => {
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
      "BUTTON Worlds and distances",
      "BUTTON Border",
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
        "smp/border": documentOf("smp/border"),
      }),
    )

    draw(<Settings service="smp" />)

    const worlds = await screen.findByRole("button", { name: "Worlds and distances 3 saved overrides" })
    expect(worlds.textContent).toContain("3 saved overrides")
    expect(screen.getByRole("button", { name: "Wheel" }).textContent?.trim()).toBe("Wheel")
  })

  it("marks provisioning-owned and release-default topics in the sidebar", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        "steward/web": { ...documentOf("steward/web"), live: false },
        "steward/steward": documentOf("steward/steward"),
        "steward-agent/runs": documentOf("steward-agent/runs"),
      }),
    )

    draw(<Settings service="steward" />)

    const web = await screen.findByRole("button", { name: /Web and integrations/ })
    const agent = screen.getByRole("button", { name: /Agent and runtime/ })
    expect(web.textContent).toContain("Provisioning")
    expect(agent.textContent).toContain("Provisioning")
    expect(web.querySelector("[tabindex]")).toBeNull()
    expect(agent.querySelector("[tabindex]")).toBeNull()

    const pane = await waitFor(() => {
      const workspace = document.querySelector('[data-slot="settings-workspace"]')
      expect(workspace).not.toBeNull()
      return workspace?.parentElement
    })
    expect(pane?.className).toContain("xl:flex")
    expect(pane?.className).toContain("xl:min-h-0")

    cleanup()
    vi.stubGlobal(
      "fetch",
      backend({
        "smp/wheel": documentOf("smp/wheel"),
        "smp/nametags": documentOf("smp/nametags"),
      }),
    )

    draw(<Settings service="smp" />)

    const nametags = await screen.findByRole("button", { name: /Nametags/ })
    expect(nametags.textContent).toContain("Release defaults")
    expect(screen.getByRole("button", { name: "Wheel" }).textContent?.trim()).toBe("Wheel")
  })

  it("omits the topic sidebar when a service has only one topic and no plugin files", async () => {
    vi.stubGlobal("fetch", backend({ "smp/worlds": { ...documentOf("smp/worlds"), live: false } }))

    draw(<Settings service="smp" />)

    expect(await screen.findByRole("heading", { name: "Worlds and distances" })).toBeTruthy()
    expect(screen.queryByRole("navigation", { name: "Files" })).toBeNull()
  })

  it("lists two topics in the same topic column as larger services", async () => {
    setDraftValue("smp/wheel", "enabled", false)
    vi.stubGlobal(
      "fetch",
      backend({ "smp/wheel": documentOf("smp/wheel"), "smp/milestones": documentOf("smp/milestones") }),
    )

    draw(<Settings service="smp" />)

    const wheel = await screen.findByRole("button", { name: /Wheel/ })
    expect(screen.queryByRole("radiogroup", { name: "Files" })).toBeNull()
    expect(navLines()).toHaveLength(2)
    const dotLabel = t("steward.settings.changed")
    expect(wheel.querySelector(`[aria-label="${dotLabel}"]`)).not.toBeNull()
    expect(screen.getByRole("button", { name: /Milestones/ }).querySelector(`[aria-label="${dotLabel}"]`)).toBeNull()
    fireEvent.click(wheel)
    expect(await screen.findByRole("heading", { name: "Wheel" })).toBeTruthy()
  })

  it("returns to the Settings topic list from Back to files even when router history index is positive", async () => {
    const previousWidth = window.innerWidth
    window.innerWidth = 390
    window.history.replaceState({ __TSR_index: 4 }, "")
    const historyBack = vi.spyOn(window.history, "back").mockImplementation(() => {})
    const scrollTo = vi.spyOn(window, "scrollTo").mockImplementation(() => {})
    try {
      vi.stubGlobal(
        "fetch",
        backend({
          "smp/wheel": documentOf("smp/wheel"),
          "smp/milestones": documentOf("smp/milestones"),
          "smp/border": documentOf("smp/border"),
        }),
      )

      draw(<Settings service="smp" />)

      fireEvent.click(await screen.findByRole("button", { name: "Wheel" }))
      const back = await screen.findByRole("button", { name: "Back to files" })
      fireEvent.click(back)

      expect(historyBack).not.toHaveBeenCalled()
      expect(scrollTo).toHaveBeenCalledWith(0, 0)
      expect(screen.queryByRole("button", { name: "Back to files" })).toBeNull()
    } finally {
      window.innerWidth = previousWidth
      historyBack.mockRestore()
      scrollTo.mockRestore()
    }
  })

  it("resets the shell scroll viewport to top when returning via Back to files on mobile", async () => {
    const previousWidth = window.innerWidth
    window.innerWidth = 390
    try {
      vi.stubGlobal(
        "fetch",
        backend({
          "smp/wheel": documentOf("smp/wheel"),
          "smp/milestones": documentOf("smp/milestones"),
          "smp/border": documentOf("smp/border"),
        }),
      )

      draw(
        <div data-slot="scroll-area-viewport" data-testid="shell-viewport">
          <Settings service="smp" />
        </div>,
      )

      const viewport = screen.getByTestId("shell-viewport")
      fireEvent.click(await screen.findByRole("button", { name: "Wheel" }))
      const back = await screen.findByRole("button", { name: "Back to files" })
      viewport.scrollTop = 420
      fireEvent.click(back)

      expect(viewport.scrollTop).toBe(0)
      expect(screen.queryByRole("button", { name: "Back to files" })).toBeNull()
    } finally {
      window.innerWidth = previousWidth
    }
  })

  it("puts the topic list behind a compact picker drawer at 1024px so two sidebars never stack", async () => {
    const previousWidth = window.innerWidth
    window.innerWidth = 1024
    try {
      vi.stubGlobal(
        "fetch",
        backend({
          "smp/wheel": documentOf("smp/wheel"),
          "smp/milestones": documentOf("smp/milestones"),
          "smp/border": documentOf("smp/border"),
        }),
      )

      draw(<Settings service="smp" />)

      expect(await screen.findByRole("heading", { name: "Border" })).toBeTruthy()
      expect(screen.queryByRole("navigation", { name: "Files" })).toBeNull()

      fireEvent.click(screen.getByRole("button", { name: "Files" }))
      const drawerNav = await screen.findByRole("navigation", { name: "Files" })
      fireEvent.click(drawerNav.querySelector("button:nth-of-type(2)") ?? screen.getByRole("button", { name: "Wheel" }))
      expect(await screen.findByRole("heading", { name: "Wheel" })).toBeTruthy()
    } finally {
      window.innerWidth = previousWidth
    }
  })
})
