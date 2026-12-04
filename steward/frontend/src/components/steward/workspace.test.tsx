import { cleanup, fireEvent, render, screen } from "@testing-library/react"
import { useState } from "react"
import { afterEach, describe, expect, it } from "vitest"

import { Workspace, type WorkspaceScreen } from "@/components/steward/workspace"

afterEach(() => {
  cleanup()
  localStorage.clear()
})

function Editor() {
  const [value, setValue] = useState("")
  return <input aria-label="Draft text" value={value} onChange={(event) => setValue(event.target.value)} />
}

function Example({ phone, preview = true }: { phone: boolean; preview?: boolean }) {
  const [pane, setPane] = useState<WorkspaceScreen>("EDITOR")
  return (
    <Workspace
      title="Workspace"
      storageKey="translations"
      layout={{ phone, drawerList: phone, togglePreview: phone }}
      screen={pane}
      onScreenChange={setPane}
      previewOpen
      listDrawerOpen={false}
      onListDrawerOpenChange={() => {}}
      list={<div>Catalogue</div>}
      editor={<Editor />}
      preview={preview ? <div>Preview body</div> : null}
      hasEditor
      hasPreview={preview}
    />
  )
}

describe("Workspace", () => {
  it("preserves editor ownership when a phone shows another pane", () => {
    const { rerender } = render(<Example phone />)
    const editor = screen.getByRole("textbox", { name: "Draft text" })
    fireEvent.change(editor, { target: { value: "draft" } })
    fireEvent.click(screen.getByText("Preview", { selector: "button" }))
    expect(screen.queryByRole("textbox", { name: "Draft text" })).toBeNull()
    fireEvent.click(screen.getByText("Editor", { selector: "button" }))
    expect(screen.getByRole("textbox", { name: "Draft text" })).toBe(editor)
    expect(editor).toHaveProperty("value", "draft")
    rerender(<Example phone={false} />)
    expect(screen.getByRole("textbox", { name: "Draft text" })).toBe(editor)
  })

  it("resizes, resets and restores focus from a removed separator", () => {
    const { rerender } = render(<Example phone={false} />)
    const list = screen.getByRole("separator", { name: "Resize list pane" })
    const preview = screen.getByRole("separator", { name: "Resize preview pane" })
    expect(list.getAttribute("aria-valuenow")).toBe("288")
    fireEvent.keyDown(list, { key: "ArrowRight", shiftKey: true })
    expect(list.getAttribute("aria-valuenow")).toBe("336")
    fireEvent.keyDown(list, { key: "Enter" })
    expect(list.getAttribute("aria-valuenow")).toBe("288")
    preview.focus()
    rerender(<Example phone={false} preview={false} />)
    expect(document.activeElement).toBe(screen.getByRole("region", { name: "Editor" }))
  })
})
