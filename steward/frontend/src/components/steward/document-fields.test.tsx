import { cleanup, render, screen } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { DocumentValue, DocumentView } from "@/lib/api"
import { queryResult } from "@/lib/query-fixtures"
import { argsOf, conditionValuesOf, TextField, WhenField, type Context } from "@/components/steward/document-fields"

vi.mock("@/lib/queries", () => ({
  useGlyphs: () => queryResult([]),
  useMessageExamples: () => queryResult(undefined),
  useMessageSyntax: () => queryResult({ tones: {}, kinds: {} }),
  useMessageTexts: () => queryResult(undefined),
  useTranslationBlocks: () => queryResult({ blocks: [], languages: ["en", "de"] }),
  useUploadImage: () => ({ mutate: vi.fn<() => void>(), isPending: false, error: null }),
}))

afterEach(() => {
  cleanup()
})

const GLOBALS: Record<string, DocumentValue> = {
  "network.address": { kind: "text", example: "play.nordtal.eu", type: "network" },
  "season.name": { kind: "text", example: "Season 2", type: "season" },
  "player.name": { kind: "name", example: "Alex", type: "player" },
  "player.self": { kind: "choice", example: "false", type: "player", choices: ["true", "false"] },
}

const SAMPLE_VIEW: DocumentView = {
  declaration: {
    namespace: "discord",
    name: "status",
    title: "Status",
    englishOnly: false,
    area: "Onboarding",
    shape: "MESSAGE",
    rows: 0,
    values: {
      state: { kind: "choice", example: "smp", choices: ["closed", "countdown", "smp"] },
      playing: { kind: "choice", example: "true", choices: ["true", "false"] },
      channel: { kind: "text", example: "#general" },
      "actor.name": { kind: "name", example: "Alex", type: "player" },
    },
    slots: [{ id: "join", type: "BUTTON", required: true, values: {}, at: [], link: false }],
  },
  slotLabels: {
    "join.label": { kind: "text", example: "Join" },
  },
  services: ["discord-bot"],
  game: false,
  packaged: { parts: [] },
  hash: "abc",
  outdated: false,
  adapted: [],
  status: { changed: false, missing: false, identical: false, fallenBack: false, languages: {} },
  revision: "rev-1",
}

describe("argsOf", () => {
  it("matches DocumentDeclaration.named() by omitting global roles shadowed by local values or slot labels", () => {
    const args = argsOf(
      {
        season: { kind: "text", example: "Summer" },
        "player.name": { kind: "name", example: "Sam", type: "player" },
      },
      GLOBALS,
      { "network.label": { kind: "text", example: "Open network" } },
    )
    const names = args.map((arg) => arg.name)
    expect(names).not.toContain("season.name")
    expect(names).not.toContain("network.address")
    expect(names).not.toContain("player.self")
    expect(args.find((arg) => arg.name === "player.name")?.global).toBe(false)

    // Unshadowed globals remain available.
    const unshadowed = argsOf({ count: { kind: "number", example: "3" } }, GLOBALS)
    expect(unshadowed.map((arg) => arg.name)).toContain("network.address")
    expect(unshadowed.map((arg) => arg.name)).toContain("season.name")
  })
})

describe("WhenField", () => {
  it("filters condition keys to booleans, choices and optional local values, excluding slot labels and non-choice globals", () => {
    const keys = conditionValuesOf(SAMPLE_VIEW, undefined, GLOBALS).map(([name]) => name)
    expect(keys).toContain("state")
    expect(keys).toContain("playing")
    expect(keys).toContain("channel")
    expect(keys).toContain("player.self")
    expect(keys).not.toContain("join.label")
    expect(keys).not.toContain("network.address")
    expect(keys).not.toContain("season.name")
    expect(keys).not.toContain("actor.name")
  })

  it("renders a Select of valid choices instead of a free-text input when mode is EQUALS on a choice value", () => {
    render(<WhenField view={SAMPLE_VIEW} globals={GLOBALS} when="state=smp" onWhen={() => {}} />)
    const [valueSelect, modeSelect] = screen.getAllByRole("combobox", { name: "Shown when" })
    expect(valueSelect.textContent).toContain("state")
    expect(modeSelect.textContent).toContain("equals")
    const constantSelect = screen.getByRole("combobox", { name: "Constant" })
    expect(constantSelect.textContent).toContain("smp")
    expect(screen.queryByRole("textbox", { name: "Constant" })).toBeNull()
  })

  it("hides Add condition when no local condition values apply", () => {
    const noLocals: DocumentView = {
      ...SAMPLE_VIEW,
      declaration: { ...SAMPLE_VIEW.declaration, values: {} },
    }
    render(<WhenField view={noLocals} globals={GLOBALS} when={undefined} onWhen={() => {}} />)
    expect(screen.queryByRole("button", { name: "Add condition" })).toBeNull()
  })
})

describe("TextField", () => {
  it("uses the unified RichField with Discord formatting tools for Discord documents", () => {
    const context: Context = {
      view: SAMPLE_VIEW,
      language: "en",
      globals: GLOBALS,
      problems: [],
      onPart: () => {},
      onMove: () => {},
      languages: ["en", "de"],
      onAdd: () => {},
      added: undefined,
    }
    render(<TextField text={{ en: "Hello **world**" }} context={context} onText={() => {}} multiline />)
    expect(screen.getByRole("button", { name: "Insert value or building block" })).toBeTruthy()
    expect(screen.getByRole("button", { name: "Bold" })).toBeTruthy()
    expect(screen.getByRole("button", { name: "Source" })).toBeTruthy()
  })
})
