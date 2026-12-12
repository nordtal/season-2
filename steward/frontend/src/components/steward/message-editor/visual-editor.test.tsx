import { cleanup, fireEvent, render, screen, within } from "@testing-library/react"
import { useState } from "react"
import { afterEach, describe, expect, it } from "vitest"

import type { TranslationBlock } from "@/lib/api"
import { parse, serialize, type Format, type Run } from "@/lib/rich-text"
import { SourceEditor } from "@/components/steward/message-editor/source-editor"
import {
  currentRange,
  RUNS_MIME,
  runsFromClipboard,
  serializeClipboard,
} from "@/components/steward/message-editor/visual-dom"
import { VisualEditor } from "@/components/steward/message-editor/visual-editor"

afterEach(cleanup)

const BLOCKS: TranslationBlock[] = [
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
]

function clipboardMock(initial: Record<string, string> = {}) {
  const store = new Map(Object.entries(initial))
  return {
    getData: (type: string) => store.get(type) ?? "",
    setData: (type: string, value: string) => {
      store.set(type, value)
    },
    store,
  }
}

function SourceHarness() {
  const [text, setText] = useState("Hello world")
  return (
    <SourceEditor
      text={text}
      onChange={setText}
      format="DISCORD_MARKDOWN"
      args={[]}
      glyphs={[]}
      fill={(name) => `{${name}}`}
      tones={{}}
      label="Source field"
    />
  )
}

function Editor({
  disabled,
  format = "PLAIN",
  initial,
  singleLine = true,
}: {
  disabled?: boolean
  format?: Format
  initial?: Run[]
  singleLine?: boolean
}) {
  const [runs, setRuns] = useState<Run[]>(
    initial ?? [
      { kind: "text", text: "Wait ", style: {} },
      { kind: "placeholder", name: "time", style: {} },
      { kind: "placeholder", name: "price", style: {} },
    ],
  )
  return (
    <>
      <VisualEditor
        args={[
          { name: "time", kind: "duration", global: false, action: false },
          { name: "price", kind: "money", global: false, action: false },
        ]}
        blocks={BLOCKS}
        disabled={disabled}
        fill={(name, style) => (name === "time" ? (style === "short" ? "5 min" : "5 minutes") : "$5")}
        format={format}
        glyphs={[]}
        kinds={{ duration: ["short"], money: [] }}
        label="Message"
        onChange={setRuns}
        runs={runs}
        singleLine={singleLine}
        tones={{ good: "#55FF55" }}
      />
      <output>{JSON.stringify(runs)}</output>
    </>
  )
}

it("formats one placeholder from its chip and restores the default in one undo", async () => {
  render(<Editor />)
  const editor = screen.getByRole("textbox", { name: "Message" })
  const chip = within(editor).getByRole("button", { name: "time" })
  expect(within(editor).queryByRole("button", { name: "price" })).toBeNull()
  chip.focus()
  fireEvent.keyDown(chip, { key: "ArrowDown" })
  const formats = await screen.findByRole("listbox")
  expect(document.activeElement).toBe(within(formats).getByRole("option", { selected: true }))
  fireEvent.keyDown(document.activeElement!, { key: "ArrowDown" })
  fireEvent.keyDown(document.activeElement!, { key: "Enter" })
  expect(screen.getByRole("status").textContent).toContain('"name":"time","style":{},"k":"duration","s":"short"')
  expect(screen.getByRole("status").textContent).toContain('"name":"price","style":{}')
  expect(document.activeElement).toBe(editor)

  fireEvent.keyDown(editor, { key: "z", ctrlKey: true })
  expect(screen.getByRole("status").textContent).not.toContain('"s":"short"')
})

it("keeps a disabled editor's placeholders out of the tab order", () => {
  render(<Editor disabled />)
  expect(within(screen.getByRole("textbox")).queryByRole("button")).toBeNull()
})

describe("copy, cut and paste across rendered and source modes", () => {
  it("copies terms, variables and formatting as source syntax and structured runs", () => {
    const initial = parse("Buy **{@terms.access}** in {time, duration, short}", "DISCORD_MARKDOWN", [])!
    render(<Editor format="DISCORD_MARKDOWN" initial={initial} singleLine={false} />)
    const editor = screen.getByRole("textbox", { name: "Message" })
    editor.focus()

    const domRange = document.createRange()
    domRange.selectNodeContents(editor)
    const selection = document.getSelection()!
    selection.removeAllRanges()
    selection.addRange(domRange)

    const clipboard = clipboardMock()
    const event = new Event("copy", { bubbles: true, cancelable: true })
    Object.defineProperty(event, "clipboardData", { value: clipboard })
    editor.dispatchEvent(event)

    expect(event.defaultPrevented).toBe(true)
    expect(clipboard.getData("text/plain")).toBe("Buy **{@terms.access}** in {time, duration, short}")
    expect(clipboard.getData(RUNS_MIME)).toContain("{@terms.access}")

    // Pasting the copied payload into another Discord field preserves chips and formatting.
    const pasted = runsFromClipboard(clipboard, "DISCORD_MARKDOWN", [], true, null)
    expect(serialize(pasted, "DISCORD_MARKDOWN")).toBe("Buy **{@terms.access}** in {time, duration, short}")
  })

  it("cuts selected chips and text and restores them on undo", () => {
    const initial = parse("Buy {@terms.access} now", "DISCORD_MARKDOWN", [])!
    render(<Editor format="DISCORD_MARKDOWN" initial={initial} singleLine={false} />)
    const editor = screen.getByRole("textbox", { name: "Message" })
    editor.focus()

    const firstSpan = editor.querySelector('[data-run="0"]')!
    const lastSpan = editor.querySelector('[data-run="2"]')!
    const domRange = document.createRange()
    domRange.setStart(firstSpan.firstChild!, 4)
    domRange.setEnd(lastSpan.firstChild!, 4)
    const selection = document.getSelection()!
    selection.removeAllRanges()
    selection.addRange(domRange)

    const clipboard = clipboardMock()
    const cut = new Event("cut", { bubbles: true, cancelable: true })
    Object.defineProperty(cut, "clipboardData", { value: clipboard })
    fireEvent(editor, cut)

    expect(clipboard.getData("text/plain")).toBe("{@terms.access} now")
    expect(screen.getByRole("status").textContent).toBe('[{"kind":"text","text":"Buy ","style":{}}]')

    fireEvent.keyDown(editor, { key: "z", ctrlKey: true })
    expect(screen.getByRole("status").textContent).toContain("{@terms.access}")
  })

  it("parses pasted source syntax from code mode into real chips and styles", () => {
    render(<Editor format="DISCORD_MARKDOWN" initial={[]} singleLine={false} />)
    const editor = screen.getByRole("textbox", { name: "Message" })
    editor.focus()

    const clipboard = clipboardMock({ "text/plain": "Buy **{@terms.access}** for {price}" })
    const paste = new Event("paste", { bubbles: true, cancelable: true })
    Object.defineProperty(paste, "clipboardData", { value: clipboard })
    fireEvent(editor, paste)

    const out: unknown = JSON.parse(screen.getByRole("status").textContent || "[]")
    expect(out).toEqual([
      { kind: "text", text: "Buy ", style: {} },
      { kind: "raw", source: "{@terms.access}", style: { bold: true } },
      { kind: "text", text: " for ", style: {} },
      { kind: "placeholder", name: "price", style: {} },
    ])
  })

  it("falls back to literal text when pasted plain text has broken syntax", () => {
    render(<Editor format="DISCORD_MARKDOWN" initial={[]} singleLine={false} />)
    const editor = screen.getByRole("textbox", { name: "Message" })
    editor.focus()

    const clipboard = clipboardMock({ "text/plain": "Open {unclosed" })
    const paste = new Event("paste", { bubbles: true, cancelable: true })
    Object.defineProperty(paste, "clipboardData", { value: clipboard })
    fireEvent(editor, paste)

    const out: unknown = JSON.parse(screen.getByRole("status").textContent || "[]")
    expect(out).toEqual([{ kind: "text", text: "Open {unclosed", style: {} }])
  })

  it("includes a nested block chip when selection starts or ends inside the chip DOM", () => {
    const initial = parse("Buy {@terms.access} now", "DISCORD_MARKDOWN", [])!
    render(<Editor format="DISCORD_MARKDOWN" initial={initial} singleLine={false} />)
    const editor = screen.getByRole("textbox", { name: "Message" })
    const chipButton = within(editor).getByRole("button")
    const chipText = chipButton.querySelectorAll("span")[1].firstChild!
    const afterText = editor.querySelector('[data-run="2"]')!.firstChild!

    const domRange = document.createRange()
    domRange.setStart(chipText, 2)
    domRange.setEnd(afterText, 4)
    const selection = document.getSelection()!
    selection.removeAllRanges()
    selection.addRange(domRange)

    const resolved = currentRange(editor, initial)
    expect(resolved).toEqual({ from: 4, to: 9 })
    expect(serializeClipboard(initial, resolved!, "DISCORD_MARKDOWN")?.text).toBe("{@terms.access} now")
  })
})

describe("editor capabilities and visuals", () => {
  it("hides line break on singleLine fields and ignores bold shortcut in PLAIN format", () => {
    render(<Editor format="PLAIN" initial={[{ kind: "text", text: "Label", style: {} }]} singleLine />)
    expect(screen.queryByRole("button", { name: "Line break" })).toBeNull()
    const editor = screen.getByRole("textbox", { name: "Message" })
    editor.focus()
    const domRange = document.createRange()
    domRange.selectNodeContents(editor)
    document.getSelection()!.removeAllRanges()
    document.getSelection()!.addRange(domRange)
    fireEvent.keyDown(editor, { key: "b", ctrlKey: true })
    expect(screen.getByRole("status").textContent).not.toContain('"bold":true')
  })

  it("disables SourceEditor style buttons until text is selected and supports Ctrl+B", () => {
    render(<SourceHarness />)
    const bold = screen.getByRole<HTMLButtonElement>("button", { name: "Bold" })
    expect(bold.disabled).toBe(true)

    const textarea = screen.getByRole<HTMLTextAreaElement>("textbox", { name: "Source field" })
    textarea.focus()
    textarea.setSelectionRange(0, 5)
    fireEvent.select(textarea)
    expect(bold.disabled).toBe(false)

    fireEvent.keyDown(textarea, { key: "b", ctrlKey: true })
    expect(textarea.value).toBe("**Hello** world")
  })

  it("restores the pre-composition caret on undo after composition input", () => {
    render(<Editor format="DISCORD_MARKDOWN" initial={[{ kind: "text", text: "Hi", style: {} }]} singleLine={false} />)
    const editor = screen.getByRole("textbox", { name: "Message" })
    editor.focus()
    const textNode = editor.querySelector('[data-run="0"]')!.firstChild!
    const startRange = document.createRange()
    startRange.setStart(textNode, 2)
    startRange.setEnd(textNode, 2)
    document.getSelection()!.removeAllRanges()
    document.getSelection()!.addRange(startRange)
    fireEvent(document, new Event("selectionchange"))

    fireEvent.compositionStart(editor)
    textNode.textContent = "Hi there"
    const endRange = document.createRange()
    endRange.setStart(textNode, 8)
    endRange.setEnd(textNode, 8)
    document.getSelection()!.removeAllRanges()
    document.getSelection()!.addRange(endRange)
    fireEvent.compositionEnd(editor)

    expect(JSON.parse(screen.getByRole("status").textContent || "[]")).toEqual([
      { kind: "text", text: "Hi there", style: {} },
    ])

    const remounted = screen.getByRole("textbox", { name: "Message" })
    expect(document.activeElement).toBe(remounted)
    fireEvent.keyDown(remounted, { key: "z", ctrlKey: true })
    expect(JSON.parse(screen.getByRole("status").textContent || "[]")).toEqual([
      { kind: "text", text: "Hi", style: {} },
    ])
    expect(currentRange(remounted, [{ kind: "text", text: "Hi", style: {} }])).toEqual({ from: 2, to: 2 })
  })

  it("does not inherit surrounding bold style onto unstyled pasted runs and strips nested/single-line disallowed styles", () => {
    const initial = parse("**Lead**", "DISCORD_MARKDOWN", [])!
    render(<Editor format="DISCORD_MARKDOWN" initial={initial} singleLine={false} />)
    const editor = screen.getByRole("textbox", { name: "Message" })
    editor.focus()
    const leadNode = editor.querySelector('[data-run="0"]')!.firstChild!
    const end = document.createRange()
    end.setStart(leadNode, 4)
    end.setEnd(leadNode, 4)
    document.getSelection()!.removeAllRanges()
    document.getSelection()!.addRange(end)
    const clipboard = clipboardMock({ "text/plain": " plain" })
    const paste = new Event("paste", { bubbles: true, cancelable: true })
    Object.defineProperty(paste, "clipboardData", { value: clipboard })
    fireEvent(editor, paste)
    expect(JSON.parse(screen.getByRole("status").textContent || "[]")).toEqual([
      { kind: "text", text: "Lead", style: { bold: true } },
      { kind: "text", text: " plain", style: {} },
    ])

    const badJson = clipboardMock({
      [RUNS_MIME]: JSON.stringify({ runs: [{ kind: "text", text: "a", style: { gradient: 5 } }] }),
      "text/plain": "safe",
    })
    expect(runsFromClipboard(badJson, "MINIMESSAGE", [], true)).toEqual([{ kind: "text", text: "safe", style: {} }])

    const nestedClip = clipboardMock({
      [RUNS_MIME]: JSON.stringify({
        runs: [
          {
            kind: "text",
            text: "line1\nline2",
            style: { bold: true, click: { action: "open_url", value: "https://nordtal.eu" } },
          },
        ],
      }),
    })
    expect(runsFromClipboard(nestedClip, "MINIMESSAGE", [], false, null, undefined, true)).toEqual([
      { kind: "text", text: "line1 line2", style: { bold: true } },
    ])
  })
})
