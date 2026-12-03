import { useState } from "react"
import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { NpcMenu, NpcTextMeasurement } from "@/lib/api"
import { blankNpc, problemsOf, warningsOf } from "@/lib/npc"
import { measureKey } from "@/lib/queries-npcs"
import { DialoguePreview } from "@/components/steward/npc/preview"
import { InspectorHeader, StepPanel, ThenPicker } from "@/components/steward/npc/step-panel"

function withClient(ui: React.ReactElement) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(<QueryClientProvider client={client}>{ui}</QueryClientProvider>)
}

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

function EditableStep() {
  const [npc, edit] = useState(() => blankNpc("00000000-0000-0000-0000-000000000001"))
  const step = npc.dialogue.steps[0]
  return (
    <>
      <StepPanel
        npc={npc}
        step={step}
        menus={menus}
        measured={undefined}
        edit={edit}
        onSelectPage={() => undefined}
        onAddLinked={() => undefined}
      />
      <DialoguePreview npc={npc} step={step} pageIndex={0} language="en" measured={undefined} />
    </>
  )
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
          { id: "a", x: 0, y: 0, pages: [{ en: "Hello", de: "German hello" }], answers: [] },
          { id: "b", x: 300, y: 0, pages: [{ en: "Bye", de: "German bye" }], answers: [] },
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

describe("step validation and preview consistency", () => {
  afterEach(cleanup)

  it("keeps a visual Enter in the source text and draws the two lines in the dialogue preview", () => {
    const { container } = withClient(<EditableStep />)
    const field = container.querySelector('[contenteditable="true"][lang="en"]')!
    expect(field).toBeTruthy()
    for (const [inputType, data] of [
      ["insertText", "First line"],
      ["insertParagraph", null],
      ["insertText", "Second line"],
    ] as const) {
      fireEvent(field, new InputEvent("beforeinput", { inputType, data, bubbles: true, cancelable: true }))
    }
    expect(field.querySelector("br")).toBeTruthy()
    const previewLines = [...container.querySelectorAll("svg[role='img'] text")].map((node) => node.textContent)
    expect(previewLines).toEqual(expect.arrayContaining(["First line", "Second line"]))
    const group = field.closest<HTMLElement>('[data-slot="input-group"]')!
    fireEvent.click(within(group).getByRole("button", { name: "Source" }))
    expect(group.querySelector("textarea")?.value).toBe("First line\nSecond line")
  })

  it("reports consistent line counts and zero truncation warnings when a body fits the dialogue preview", () => {
    const en = "Welcome to Nordtal Harbor! Check your gear."
    const de = "German harbor greeting line."
    const npc = {
      ...blankNpc("00000000-0000-0000-0000-000000000001"),
      name: { en: "Runa", de: "Runa" },
      place: { world: "world", x: 0, y: 64, z: 0, yaw: 0 },
      dialogue: {
        start: "a",
        steps: [
          {
            id: "a",
            x: 0,
            y: 0,
            pages: [{ en, de }],
            answers: [{ text: { en: "Continue", de: "German continue" } }],
          },
        ],
      },
    }
    const measured = new Map<string, NpcTextMeasurement>([
      [
        measureKey({ text: en, kind: "BODY", answers: 1, language: "en" }),
        {
          lines: ["Welcome to Nordtal Harbor!", "Check your gear."],
          fitted: ["Welcome to Nordtal Harbor!", "Check your gear."],
          width: 140,
          room: 226,
          lineLimit: 4,
          fits: true,
        },
      ],
      [
        measureKey({ text: de, kind: "BODY", answers: 1, language: "de" }),
        {
          lines: ["German harbor greeting line."],
          fitted: ["German harbor greeting line."],
          width: 165,
          room: 226,
          lineLimit: 4,
          fits: true,
        },
      ],
      [
        measureKey({ text: "Continue", kind: "ANSWER", answers: 0, language: "en" }),
        { lines: ["Continue"], fitted: ["Continue"], width: 50, room: 213, lineLimit: 1, fits: true },
      ],
      [
        measureKey({ text: "German continue", kind: "ANSWER", answers: 0, language: "de" }),
        { lines: ["German continue"], fitted: ["German continue"], width: 72, room: 213, lineLimit: 1, fits: true },
      ],
    ])

    const step = npc.dialogue.steps[0]
    const { container } = withClient(
      <>
        <StepPanel
          npc={npc}
          step={step}
          menus={menus}
          measured={measured}
          edit={() => undefined}
          onSelectPage={() => undefined}
          onAddLinked={() => undefined}
        />
        <DialoguePreview npc={npc} step={step} pageIndex={0} language="en" measured={measured} />
      </>,
    )

    expect(screen.getByText("2 in-game lines (max 4)")).toBeTruthy()
    expect(screen.getByText("1 in-game line (max 4)")).toBeTruthy()
    expect(screen.queryByText(/The panel is narrower/)).toBeNull()
    expect(screen.queryByText(/more than/)).toBeNull()
    expect(problemsOf(npc, measured, menus)).toEqual([])
    expect(warningsOf(npc, measured)).toEqual([])
    const previewLines = [...container.querySelectorAll("svg[role='img'] text")].map((node) => node.textContent)
    expect(previewLines).toContain("Welcome to Nordtal Harbor!")
    expect(previewLines).toContain("Check your gear.")
  })
})

function TwoPages() {
  const [npc, edit] = useState(() => {
    const blank = blankNpc("00000000-0000-0000-0000-000000000001")
    const [first] = blank.dialogue.steps
    const step = {
      ...first,
      pages: [
        { en: "One", de: "" },
        { en: "Two", de: "" },
      ],
      answers: [{ text: { en: "Yes", de: "" } }, { text: { en: "No", de: "" } }],
    }
    return { ...blank, dialogue: { ...blank.dialogue, steps: [step] } }
  })
  return (
    <StepPanel
      npc={npc}
      step={npc.dialogue.steps[0]}
      menus={menus}
      measured={undefined}
      edit={(change) => edit((before) => change(before))}
      onSelectPage={() => undefined}
      onAddLinked={() => undefined}
    />
  )
}

describe("moving pages and answers", () => {
  afterEach(cleanup)

  it("keeps the keyboard focus on the moved item", async () => {
    withClient(<TwoPages />)
    const down = screen.getByRole("button", { name: "Move page 1 down" })
    down.focus()
    fireEvent.click(down)
    await waitFor(() => expect(document.activeElement).toBe(screen.getByRole("button", { name: "Move page 2 up" })))

    const answerUp = screen.getByRole("button", { name: "Move answer 2 up" })
    answerUp.focus()
    fireEvent.click(answerUp)
    await waitFor(() => expect(document.activeElement).toBe(screen.getByRole("button", { name: "Move answer 1 down" })))
  })
})
