import { cleanup, fireEvent, render, screen } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { MessageArg, TranslationBlock } from "@/lib/api"
import { queryResult } from "@/lib/query-fixtures"
import { fillOf } from "@/components/steward/message-editor/examples"
import { RichField } from "@/components/steward/message-editor/rich-field"

const SAMPLE_BLOCKS: TranslationBlock[] = [
  {
    key: "terms.access",
    bundle: "terms",
    name: "Access",
    custom: false,
    parameters: [],
    texts: { en: "access", de: "Zugang" },
    examples: { en: "access", de: "Zugang" },
    uses: { texts: [], documents: [], blocks: [], announcements: [], announcementTemplates: [], npcs: [], places: [] },
  },
  {
    key: "values.duration.days",
    bundle: "values",
    name: "Days",
    custom: false,
    parameters: [{ name: "n", kind: "number", example: "3" }],
    texts: { en: "{n, plural, one {# day} other {# days}}", de: "{n, plural, one {# Tag} other {# Tage}}" },
    examples: { en: "3 days", de: "3 Tage" },
    uses: { texts: [], documents: [], blocks: [], announcements: [], announcementTemplates: [], npcs: [], places: [] },
  },
  {
    key: "snippets.try-again",
    bundle: "snippets",
    name: "Try again",
    custom: true,
    parameters: [],
    texts: { en: "Try again in a few minutes.", de: "de-try-again" },
    examples: { en: "Try again in a few minutes.", de: "de-try-again" },
    uses: { texts: [], documents: [], blocks: [], announcements: [], announcementTemplates: [], npcs: [], places: [] },
  },
]

vi.mock("@/lib/queries", () => ({
  useGlyphs: () => queryResult([]),
  useTranslationBlocks: () => queryResult({ blocks: SAMPLE_BLOCKS, languages: ["en", "de"] }),
}))

afterEach(() => {
  cleanup()
})

const ARGS: MessageArg[] = [
  { name: "player", kind: "text", global: false, action: false, example: "Alex" },
  {
    name: "days",
    kind: "number",
    global: false,
    action: false,
    example: "5",
    exampleValue: { kind: "number", value: 5 },
  },
  { name: "network.address", kind: "text", global: true, action: false, example: "play.nordtal.eu" },
]

const SLOT_LABELS: MessageArg[] = [{ name: "join.label", kind: "text", global: false, action: false, example: "Join" }]

describe("RichField Insert popover, inline completion and block chips", () => {
  it("renders four sections in the Insert popover with placed/unused state and collapsed globals", () => {
    const onText = vi.fn<(text: string) => void>()
    render(
      <RichField
        text="Welcome {player}"
        stored="Welcome {player}"
        onText={onText}
        format="DISCORD_MARKDOWN"
        args={ARGS}
        slotLabels={SLOT_LABELS}
        fill={fillOf([...ARGS, ...SLOT_LABELS], undefined)}
        tones={{}}
        kinds={{ number: ["plain"] }}
        label="English"
        language="en"
        revision="en/0"
      />,
    )

    fireEvent.click(screen.getByRole("button", { name: "Insert value or building block" }))

    expect(screen.getByText("This text")).toBeTruthy()
    expect(screen.getByText("Building blocks")).toBeTruthy()
    expect(screen.getByText("Button labels")).toBeTruthy()
    expect(screen.getByText("Network and server")).toBeTruthy()
    expect(screen.getByText("Placed")).toBeTruthy()
    expect(screen.getAllByText("Unused").length).toBeGreaterThan(0)

    // Globals start collapsed until toggled or searched.
    expect(screen.queryByText("network.address")).toBeNull()
    fireEvent.click(screen.getByRole("button", { name: /Network and server/ }))
    expect(screen.getByText("network.address")).toBeTruthy()

    // Building blocks show EN and DE live examples and insert on click.
    expect(screen.getByText("@snippets.try-again")).toBeTruthy()
    expect(screen.getByText("Zugang")).toBeTruthy()
    fireEvent.click(screen.getByText("@snippets.try-again"))
    expect(onText).toHaveBeenCalledWith("Welcome {player}{@snippets.try-again}")
  })

  it("supports keyboard-only navigation in the Insert popover and configures parameterized blocks", () => {
    const onText = vi.fn<(text: string) => void>()
    render(
      <RichField
        text=""
        stored=""
        onText={onText}
        format="MINIMESSAGE"
        args={ARGS}
        slotLabels={SLOT_LABELS}
        fill={fillOf([...ARGS, ...SLOT_LABELS], undefined)}
        tones={{}}
        kinds={{}}
        label="English"
        language="en"
        revision="en/0"
      />,
    )

    fireEvent.click(screen.getByRole("button", { name: "Insert value or building block" }))
    const search = screen.getByRole("textbox", { name: "Search values and building blocks" })
    fireEvent.change(search, { target: { value: "values.duration.days" } })
    fireEvent.keyDown(search, { key: "Enter" })

    // Parameterized block transitions to its binding form with default binding n=days.
    expect(screen.getByRole("button", { name: "Insert block" })).toBeTruthy()
    fireEvent.click(screen.getByRole("button", { name: "Insert block" }))
    expect(onText).toHaveBeenCalledWith("{@values.duration.days, n=days}")
  })

  it("renders building-block references as interactive chips with click-to-configure bindings", () => {
    const onText = vi.fn<(text: string) => void>()
    render(
      <RichField
        text="Your {@terms.access} ends in {@values.duration.days, n=days}."
        stored="Your {@terms.access} ends in {@values.duration.days, n=days}."
        onText={onText}
        format="DISCORD_MARKDOWN"
        args={ARGS}
        slotLabels={SLOT_LABELS}
        fill={fillOf([...ARGS, ...SLOT_LABELS], undefined)}
        tones={{}}
        kinds={{}}
        label="English"
        language="en"
        revision="en/0"
      />,
    )

    // Interactive block chips display live example previews in place.
    const accessChip = screen.getByRole("button", { name: /access/i })
    fireEvent.click(accessChip)
    const capitalBox = screen.getByRole("checkbox", { name: "Capitalise first word" })
    fireEvent.click(capitalBox)
    fireEvent.click(screen.getByRole("button", { name: "Apply" }))

    expect(onText).toHaveBeenCalledWith("Your {@terms.access, capital=first} ends in {@values.duration.days, n=days}.")
  })

  it("opens inline { and @ completion in source mode and accepts with keyboard Enter", () => {
    const onText = vi.fn<(text: string) => void>()
    render(
      <RichField
        text="Hello @"
        stored="Hello @"
        onText={onText}
        format="DISCORD_MARKDOWN"
        args={ARGS}
        slotLabels={SLOT_LABELS}
        fill={fillOf([...ARGS, ...SLOT_LABELS], undefined)}
        tones={{}}
        kinds={{}}
        label="English"
        language="en"
        revision="en/0"
      />,
    )

    // Switch to source mode and place caret after `@`.
    fireEvent.click(screen.getByRole("button", { name: "Source" }))
    const area = screen.getByRole<HTMLTextAreaElement>("textbox", { name: "English" })
    area.focus()
    area.setSelectionRange(7, 7)
    fireEvent.select(area)

    const listbox = screen.getByRole("listbox", { name: "Insert value or building block" })
    expect(listbox).toBeTruthy()
    fireEvent.keyDown(area, { key: "Enter" })
    expect(onText).toHaveBeenCalledWith("Hello {@terms.access}")
  })
})
