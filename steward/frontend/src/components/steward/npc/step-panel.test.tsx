import { cleanup, fireEvent, render, screen } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { NpcMenu } from "@/lib/api"
import { blankNpc } from "@/lib/npc"
import { InspectorHeader, ThenPicker } from "@/components/steward/npc/step-panel"

const menus: NpcMenu[] = [
  { key: "objectives", hint: { en: "Open objectives", de: "German objectives hint" } },
  { key: "wheel", hint: { en: "Open wheel", de: "German wheel hint" } },
]

function opened(extraSteps: { id: string; text: string }[] = []): string[] {
  const npc = {
    ...blankNpc("00000000-0000-0000-0000-000000000001"),
    dialogue: {
      start: "a",
      steps: [
        { id: "a", x: 0, y: 0, pages: [{ en: "Hello", de: "Hallo" }], answers: [] },
        ...extraSteps.map((each) => ({
          id: each.id,
          x: 0,
          y: 0,
          pages: [{ en: each.text, de: "" }],
          answers: [],
        })),
      ],
    },
  }
  render(
    <ThenPicker
      label="Then"
      then={{ to: "end" }}
      npc={npc}
      menus={menus}
      except="a"
      onThen={() => undefined}
      onNew={() => undefined}
    />,
  )
  fireEvent.keyDown(screen.getByRole("combobox", { name: "Then" }), { key: "Enter" })
  return screen.getAllByRole("option").map((option) => option.textContent?.trim() ?? "")
}

describe("the Then picker", () => {
  afterEach(cleanup)

  it("names each menu once, by its English hint", () => {
    expect(opened()).toEqual(["End the dialogue", "Open objectives", "Open wheel", "Go to a new step"])
  })

  it("shows no German hint, since the editor names menus in English", () => {
    const options = opened()
    expect(options).not.toContain("German objectives hint")
    expect(options).not.toContain("German wheel hint")
  })

  it("names steps by reading-order number and text, and empty steps as Step N", () => {
    const options = opened([
      { id: "b", text: "Trade goods" },
      { id: "c", text: "" },
    ])
    expect(options).toContain("Go to “Step 2: Trade goods”")
    expect(options).toContain("Go to “Step 3”")
    expect(options.join(" ")).not.toContain("No text")
  })
})

describe("the inspector header", () => {
  afterEach(cleanup)

  it("renders a prominent step heading with Start here and Delete step actions for non-start steps", () => {
    const npc = {
      ...blankNpc("00000000-0000-0000-0000-000000000001"),
      dialogue: {
        start: "a",
        steps: [
          { id: "a", x: 0, y: 0, pages: [{ en: "Hello", de: "Hallo" }], answers: [] },
          { id: "b", x: 300, y: 0, pages: [{ en: "Bye", de: "Tschüss" }], answers: [] },
        ],
      },
    }
    const onDelete = vi.fn<(id: string) => void>()
    render(
      <InspectorHeader
        npc={npc}
        step={npc.dialogue.steps[1]}
        number={2}
        edit={() => undefined}
        onDeleteStep={onDelete}
      />,
    )
    expect(screen.getByRole("heading", { level: 2, name: "Step 2" })).toBeTruthy()
    expect(screen.getByRole("button", { name: "Start here" })).toBeTruthy()
    fireEvent.click(screen.getByRole("button", { name: "Delete step" }))
    expect(onDelete).toHaveBeenCalledWith("b")
  })
})
