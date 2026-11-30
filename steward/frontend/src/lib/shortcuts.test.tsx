import { cleanup, fireEvent, render, screen } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { ShortcutsSheet } from "@/app/shortcuts-sheet"
import { SaveBar } from "@/components/steward/save-bar"
import { Segmented } from "@/components/steward/segmented"
import { TooltipProvider } from "@/components/ui/tooltip"
import { useShortcut } from "@/lib/shortcuts"

afterEach(() => {
  cleanup()
})

function DemoShortcut({ onFire, onChord }: { onFire: () => void; onChord: () => void }) {
  useShortcut({ id: "test.mod", keys: "Mod+S", label: "Save demo", scope: "Editor", allowInInput: true, run: onFire })
  useShortcut({ id: "test.chord", keys: "g o", label: "Go to Overview", scope: "Navigation", run: onChord })
  return <input aria-label="Field" />
}

describe("shortcut registry and sheet", () => {
  it("dispatches modifier combos and two-key chords, and ignores chords inside inputs", () => {
    const onFire = vi.fn<() => void>()
    const onChord = vi.fn<() => void>()
    render(<DemoShortcut onFire={onFire} onChord={onChord} />)

    fireEvent.keyDown(window, { key: "g" })
    fireEvent.keyDown(window, { key: "o" })
    expect(onChord).toHaveBeenCalledTimes(1)

    const input = screen.getByLabelText("Field")
    fireEvent.keyDown(input, { key: "g" })
    fireEvent.keyDown(input, { key: "o" })
    expect(onChord).toHaveBeenCalledTimes(1)

    fireEvent.keyDown(input, { key: "s", ctrlKey: true })
    expect(onFire).toHaveBeenCalledTimes(1)
  })

  it("opens the ? shortcut sheet listing active shortcuts", () => {
    render(
      <TooltipProvider>
        <DemoShortcut onFire={() => {}} onChord={() => {}} />
        <ShortcutsSheet />
      </TooltipProvider>,
    )

    fireEvent.keyDown(window, { key: "?" })
    expect(screen.getByRole("heading", { name: "Keyboard shortcuts" })).toBeTruthy()
    expect(screen.getByText("Save demo")).toBeTruthy()
    expect(screen.getByText("Go to Overview")).toBeTruthy()
  })

  it("binds SaveBar Ctrl+S and renders Segmented selection state", () => {
    const onSave = vi.fn<() => void>()
    const onDiscard = vi.fn<() => void>()
    const onChange = vi.fn<(next: string) => void>()
    render(
      <TooltipProvider>
        <SaveBar changes={2} onSave={onSave} onDiscard={onDiscard} />
        <Segmented
          ariaLabel="Mode"
          value="en"
          onChange={onChange}
          options={[
            { value: "en", label: "English" },
            { value: "de", label: "German" },
          ]}
        />
      </TooltipProvider>,
    )

    expect(screen.getByText("2 unsaved changes")).toBeTruthy()
    fireEvent.keyDown(window, { key: "s", ctrlKey: true })
    expect(onSave).toHaveBeenCalledTimes(1)

    expect(screen.getByRole("radio", { name: "English" }).getAttribute("aria-checked")).toBe("true")
    fireEvent.click(screen.getByRole("radio", { name: "German" }))
    expect(onChange).toHaveBeenCalledWith("de")
  })
})
