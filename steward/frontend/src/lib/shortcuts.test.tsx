import { cleanup, fireEvent, render, screen } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { ShortcutsSheet } from "@/app/shortcuts-sheet"
import { Field } from "@/components/steward/field"
import { useSaveShortcut } from "@/lib/draft-scope"
import { SaveBar } from "@/components/steward/save-bar"
import { Segmented } from "@/components/steward/segmented"
import { Input } from "@/components/ui/input"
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

  it("blocks chords, ? sheet and global shortcuts while a modal dialog is open", () => {
    const onChord = vi.fn<() => void>()
    const onGlobal = vi.fn<() => void>()
    function WithModal() {
      useShortcut({ id: "test.modal-chord", keys: "g u", label: "Go to Updates", scope: "Navigation", run: onChord })
      useShortcut({ id: "test.modal-global", keys: "Mod+B", label: "Navigation", scope: "Global", run: onGlobal })
      return (
        <>
          <ShortcutsSheet />
          <div role="dialog" aria-modal="true">
            <button type="button">Confirm</button>
          </div>
        </>
      )
    }

    render(
      <TooltipProvider>
        <WithModal />
      </TooltipProvider>,
    )

    const button = screen.getByRole("button", { name: "Confirm" })
    button.focus()
    fireEvent.keyDown(button, { key: "g" })
    fireEvent.keyDown(button, { key: "u" })
    expect(onChord).not.toHaveBeenCalled()

    fireEvent.keyDown(button, { key: "b", ctrlKey: true })
    expect(onGlobal).not.toHaveBeenCalled()

    fireEvent.keyDown(button, { key: "?" })
    expect(screen.queryByRole("heading", { name: "Keyboard shortcuts" })).toBeNull()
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

  it("keeps the shell's Ctrl+S bound to a blocked SaveBar, isolates instances and renders Field and Segmented keyboard navigation", () => {
    const onSaveA = vi.fn<() => void>()
    const onJump = vi.fn<() => void>()
    const onDiscard = vi.fn<() => void>()
    const onChange = vi.fn<(next: string) => void>()

    const { rerender } = render(
      <TooltipProvider>
        <SaveShortcut />
        <SaveBar
          scope={SCOPE}
          changes={2}
          error="Fix invalid value"
          onJumpToError={onJump}
          onSave={onSaveA}
          onDiscard={onDiscard}
        />
        <Field label="Radius" unit="blocks" error="Must be positive">
          <Input defaultValue="100" />
        </Field>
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

    expect(screen.getByText(/2/)).toBeTruthy()
    const blockedEvent = new KeyboardEvent("keydown", { key: "s", ctrlKey: true, bubbles: true, cancelable: true })
    window.dispatchEvent(blockedEvent)
    expect(blockedEvent.defaultPrevented).toBe(true)
    expect(onSaveA).not.toHaveBeenCalled()
    expect(onJump).toHaveBeenCalledTimes(1)

    const input = screen.getByLabelText("Radius")
    expect(input.getAttribute("aria-invalid")).toBe("true")
    expect(input.getAttribute("aria-describedby")).toBeTruthy()
    expect(input.className).toContain("pr-16")

    const english = screen.getByRole("radio", { name: "English" })
    const german = screen.getByRole("radio", { name: "German" })
    expect(english.getAttribute("tabindex")).toBe("0")
    expect(german.getAttribute("tabindex")).toBe("-1")
    english.focus()
    fireEvent.keyDown(english, { key: "ArrowRight" })
    expect(onChange).toHaveBeenCalledWith("de")

    // Unmounting one of two SaveBars leaves the other as the one Ctrl+S saves.
    rerender(
      <TooltipProvider>
        <SaveShortcut />
        <SaveBar scope={SCOPE} changes={1} onSave={onSaveA} onDiscard={onDiscard} />
        <SaveBar scope={SCOPE} changes={1} onSave={() => {}} onDiscard={onDiscard} />
      </TooltipProvider>,
    )
    rerender(
      <TooltipProvider>
        <SaveShortcut />
        <SaveBar scope={SCOPE} changes={1} onSave={onSaveA} onDiscard={onDiscard} />
      </TooltipProvider>,
    )
    fireEvent.keyDown(window, { key: "s", ctrlKey: true })
    expect(onSaveA).toHaveBeenCalledTimes(1)
  })
})

const SCOPE = { file: "smp/border", label: "Border" }

function SaveShortcut() {
  useSaveShortcut()
  return null
}
