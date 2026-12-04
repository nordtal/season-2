import { cleanup, fireEvent, render, screen, within } from "@testing-library/react"
import { useState } from "react"
import { afterEach, expect, it } from "vitest"

import { VisualEditor } from "@/components/steward/message-editor/visual-editor"
import type { Run } from "@/lib/rich-text"

afterEach(cleanup)

function Editor({ disabled }: { disabled?: boolean }) {
  const [runs, setRuns] = useState<Run[]>([
    { kind: "text", text: "Wait ", style: {} },
    { kind: "placeholder", name: "time", style: {} },
    { kind: "placeholder", name: "price", style: {} },
  ])
  return (
    <>
      <VisualEditor
        args={[
          { name: "time", kind: "duration", global: false, action: false },
          { name: "price", kind: "money", global: false, action: false },
        ]}
        disabled={disabled}
        fill={(name, style) => (name === "time" ? (style === "short" ? "5 min" : "5 minutes") : "$5")}
        format="PLAIN"
        glyphs={[]}
        kinds={{ duration: ["short"], money: [] }}
        label="Message"
        onChange={setRuns}
        runs={runs}
        singleLine
        tones={{}}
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
