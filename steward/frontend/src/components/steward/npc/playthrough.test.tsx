import { fireEvent, render, screen } from "@testing-library/react"
import { describe, expect, it, vi } from "vitest"

import { DialoguePlaythrough } from "@/components/steward/npc/playthrough"
import { blankNpc } from "@/lib/npc"

vi.mock("@/components/steward/npc/dialogue-words", () => ({
  useDialogueWords: () => (text: string) => text.replace("{@snippets.stations}", "Open stations"),
}))

const words = (en: string) => ({ en, de: "" })

describe("DialoguePlaythrough", () => {
  it("starts at the selected step and follows pages, a loop and a menu destination", () => {
    const npc = {
      ...blankNpc("00000000-0000-0000-0000-000000000001"),
      dialogue: {
        start: "step-1",
        steps: [
          { id: "step-1", x: 0, y: 0, pages: [words("Welcome")], answers: [], next: "step-2" },
          {
            id: "step-2",
            x: 0,
            y: 0,
            pages: [words("First page"), words("Pick an answer")],
            answers: [
              { text: words("Read again"), next: "step-2" },
              { text: words("{@snippets.stations}"), menu: "menu:stations" },
            ],
          },
        ],
      },
    }
    render(
      <DialoguePlaythrough
        npc={npc}
        selected="step-2"
        language="en"
        menus={[{ key: "menu:stations", hint: words("Opens the travel stations") }]}
        measured={undefined}
        onClose={() => {}}
      />,
    )
    fireEvent.click(screen.getByRole("button", { name: /next page/i }))
    fireEvent.click(screen.getByRole("button", { name: "Read again" }))
    fireEvent.click(screen.getByRole("button", { name: /next page/i }))
    fireEvent.click(screen.getByRole("button", { name: "Open stations" }))
    expect(screen.getByRole("status").textContent).toBe("Opens the travel stations")
  })
})
