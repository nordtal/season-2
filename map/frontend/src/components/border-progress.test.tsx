import { render } from "@testing-library/react"
import { describe, expect, it } from "vitest"
import { normalizeWorldDocument } from "@/lib/use-map-state"
import { isWorldDocument } from "@/lib/types"
import type { BorderInfo, GameIcons, ProgressInfo } from "@/lib/types"
import { BorderProgress } from "./border-progress"

const ACTIVE_BORDER: BorderInfo = {
  name: "400 \u00d7 400",
  points: [
    [3779, 1988],
    [4179, 1988],
    [4179, 2388],
    [3779, 2388],
  ],
}

const NEXT_BORDER: BorderInfo = {
  name: "900 \u00d7 900",
  points: [
    [3529, 1738],
    [4429, 1738],
    [4429, 2638],
    [3529, 2638],
  ],
}

const SAMPLE_ICONS: GameIcons = {
  url: "/api/map/game-icons/26.2/icons.png?painter=v1",
  columns: 32,
  slots: {
    "minecraft:netherrack": 5,
    "minecraft:obsidian": 34,
    "minecraft:gold_ore": 67,
  },
}

const SAMPLE_PROGRESS: ProgressInfo = {
  steps: [
    { state: "done" },
    { state: "done" },
    { state: "done" },
    { state: "active", share: 0.42 },
    { state: "pending" },
  ],
  active: {
    name: "Nether freischalten",
    icon: "minecraft:netherrack",
    objectives: [
      { name: "Obsidian abgeben", share: 1, icon: "minecraft:obsidian" },
      { name: "Golderz abbauen", share: 0.25, icon: "minecraft:gold_ore" },
      { name: "Obsidian formen", share: 0, icon: "minecraft:obsidian" },
    ],
  },
}

describe("BorderProgress", () => {
  it("renders dimension header, next size footer, concrete German tasks and 16x16 pixelated item sprites", () => {
    const { container } = render(
      <BorderProgress
        border={ACTIVE_BORDER}
        nextBorder={NEXT_BORDER}
        progress={SAMPLE_PROGRESS}
        icons={SAMPLE_ICONS}
      />,
    )

    expect(container.querySelector(".map-tooltip-title")?.textContent).toBe("400 \u00d7 400 Blöcke")
    expect(container.querySelector(".map-progress-now")?.textContent).toContain("Nether freischalten")
    expect(container.textContent).toContain("Obsidian abgeben")
    expect(container.textContent).toContain("Golderz abbauen")
    expect(container.textContent).toContain("Obsidian formen")
    expect(container.querySelector(".map-progress-then")?.textContent).toContain("Nächste Größe")
    expect(container.querySelector(".map-progress-then strong")?.textContent).toBe("900 \u00d7 900 Blöcke")
    expect(container.textContent).not.toContain("Siedlung")
    expect(container.textContent).not.toContain("Weite")

    const sprites = [...container.querySelectorAll<HTMLElement>(".map-item-icon")]
    expect(sprites).toHaveLength(4)

    // Unlock sprite: slot 5 at column 5, row 0; backgroundSize equals 512px auto.
    expect(sprites[0].dataset.icon).toBe("minecraft:netherrack")
    expect(sprites[0].style.backgroundImage).toContain("/api/map/game-icons/26.2/icons.png?painter=v1")
    expect(sprites[0].style.backgroundSize).toBe("512px auto")
    expect(sprites[0].style.backgroundPosition).toBe("-80px 0px")

    // Obsidian sprite: slot 34 at column 2, row 1.
    expect(sprites[1].dataset.icon).toBe("minecraft:obsidian")
    expect(sprites[1].style.backgroundPosition).toBe("-32px -16px")

    // Gold ore sprite: slot 67 at column 3, row 2.
    expect(sprites[2].dataset.icon).toBe("minecraft:gold_ore")
    expect(sprites[2].style.backgroundPosition).toBe("-48px -32px")
  })

  it("omits the next-size footer when the active milestone itself unlocks the next border", () => {
    const borderProgress: ProgressInfo = {
      steps: [{ state: "done" }, { state: "active", share: 0.5 }],
      active: {
        name: "900 \u00d7 900 Blöcke freischalten",
        icon: "minecraft:map",
        objectives: [{ name: "Eisenbarren abgeben", share: 0.5, icon: "minecraft:iron_ingot" }],
      },
    }
    const { container } = render(
      <BorderProgress border={ACTIVE_BORDER} nextBorder={NEXT_BORDER} progress={borderProgress} icons={null} />,
    )

    expect(container.querySelector(".map-progress-now")?.textContent).toContain("900 \u00d7 900 Blöcke freischalten")
    expect(container.querySelector(".map-progress-then")).toBeNull()
    expect(container.querySelectorAll(".map-item-icon")).toHaveLength(0)
  })

  it("keeps an empty 16px icon box when a sheet is loaded but an objective icon slot is missing", () => {
    const progressWithMissingSlot: ProgressInfo = {
      steps: [{ state: "active", share: 0.5 }],
      active: {
        name: "Nether freischalten",
        icon: "minecraft:netherrack",
        objectives: [
          { name: "Obsidian abgeben", share: 1, icon: "minecraft:obsidian" },
          { name: "Unbekanntes Ziel", share: 0.2, icon: "minecraft:missing_item" },
        ],
      },
    }
    const { container } = render(
      <BorderProgress
        border={ACTIVE_BORDER}
        nextBorder={NEXT_BORDER}
        progress={progressWithMissingSlot}
        icons={SAMPLE_ICONS}
      />,
    )

    const goals = [...container.querySelectorAll<HTMLElement>(".map-progress-goal")]
    expect(goals).toHaveLength(2)
    const presentBox = goals[0].querySelector<HTMLElement>(".map-item-icon")
    const missingBox = goals[1].querySelector<HTMLElement>(".map-item-icon")
    expect(presentBox?.dataset.icon).toBe("minecraft:obsidian")
    expect(presentBox?.style.backgroundImage).toContain("icons.png")
    expect(missingBox).not.toBeNull()
    expect(missingBox?.dataset.icon).toBeUndefined()
    expect(missingBox?.style.backgroundImage).toBe("")
  })

  it("normalizes omitted nullable world fields at the final border tier without crashing", () => {
    const raw: unknown = {
      terrain: {
        generation: "g1",
        tileSize: 512,
        minLevel: 0,
        maxLevel: 2,
        bounds: { minX: 0, maxX: 1000, minZ: 0, maxZ: 1000 },
      },
      spawn: { x: 500, z: 500 },
      border: ACTIVE_BORDER,
      npcs: [],
      stations: [],
      rails: [],
    }
    expect(isWorldDocument(raw)).toBe(true)
    if (!isWorldDocument(raw)) {
      throw new Error("expected raw payload to satisfy WorldDocument guard")
    }
    const normalized = normalizeWorldDocument(raw)
    expect(normalized.nextBorder).toBeNull()
    expect(normalized.progress).toBeNull()
    expect(normalized.icons).toBeNull()

    const { container } = render(
      <BorderProgress border={ACTIVE_BORDER} nextBorder={normalized.nextBorder} progress={normalized.progress} />,
    )
    expect(container.querySelector(".map-tooltip-title")?.textContent).toBe("400 \u00d7 400 Blöcke")
    expect(container.querySelector(".map-progress-then")).toBeNull()
  })
})
