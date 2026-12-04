import { cleanup, fireEvent, render, screen } from "@testing-library/react"
import { useState } from "react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { ColourControl, MINECRAFT_CHAT_BACKGROUND, SAMPLE_TEXT } from "@/components/steward/colour-control"
import { AccentField } from "@/components/steward/document-fields"
import { asInput } from "@/lib/test-elements"

const showPreview = () => fireEvent.click(screen.getByRole("button", { name: /preview/i }))

afterEach(cleanup)

describe("ColourControl", () => {
  it("shows the hex value as text and lets it be typed, not only dragged on a wheel", () => {
    const onChange = vi.fn<(value: string) => void>()
    render(<ColourControl id="good" value="#8ba888" disabled={false} onChange={onChange} />)

    const text = asInput(screen.getByRole("textbox"))
    fireEvent.change(text, { target: { value: "#123456" } })

    expect(onChange).toHaveBeenCalledWith("#123456")
  })

  it("also writes through the native swatch", () => {
    const onChange = vi.fn<(value: string) => void>()
    render(<ColourControl id="good" value="#8ba888" disabled={false} onChange={onChange} />)

    const swatch = asInput(screen.getByLabelText("Pick a colour"))
    expect(swatch.value).toBe("#8ba888")
    fireEvent.change(swatch, { target: { value: "#00ff00" } })

    expect(onChange).toHaveBeenCalledWith("#00ff00")
  })

  it("previews the colour on Minecraft's own chat background, not a plain white field", () => {
    render(<ColourControl id="good" value="#8ba888" disabled={false} onChange={vi.fn<(value: string) => void>()} />)
    showPreview()

    const preview = screen.getByRole("img", { name: /preview against Minecraft’s chat background/i })
    expect(preview.style.backgroundColor).toBe(MINECRAFT_CHAT_BACKGROUND)

    const sample = screen.getByText(SAMPLE_TEXT)
    expect(sample.className).toMatch(/\bfont-mono\b/)
    expect(sample.style.color).toBe("rgb(139, 168, 136)")
  })

  it("keeps the sample to one line, so a row of colours is a row of equal heights", () => {
    render(<ColourControl id="good" value="#8ba888" disabled={false} onChange={vi.fn<(value: string) => void>()} />)
    showPreview()

    const sample = screen.getByText(SAMPLE_TEXT)
    expect(SAMPLE_TEXT.includes(" ")).toBe(false)
    expect(sample.className).toContain("truncate")
  })

  it("draws no preview until it is asked for", () => {
    render(<ColourControl id="good" value="#8ba888" disabled={false} onChange={vi.fn<(value: string) => void>()} />)

    expect(screen.queryByText(SAMPLE_TEXT)).toBeNull()
  })

  it("brings the preview out on the eye, and takes it back on a second press", () => {
    render(<ColourControl id="good" value="#8ba888" disabled={false} onChange={vi.fn<(value: string) => void>()} />)
    const eye = screen.getByRole("button", { name: /preview/i })

    fireEvent.click(eye)
    expect(screen.queryByText(SAMPLE_TEXT)).not.toBeNull()

    fireEvent.click(eye)
    expect(screen.queryByText(SAMPLE_TEXT)).toBeNull()
  })

  it("handles an incomplete hex value gracefully without crashing the swatch", () => {
    render(<ColourControl id="good" value="#8ba" disabled={false} onChange={vi.fn<(value: string) => void>()} />)
    showPreview()

    const swatch = asInput(screen.getByLabelText("Pick a colour"))
    expect(swatch.value).toBe("#000000")
    const sample = screen.getByText(SAMPLE_TEXT)
    expect(sample.style.color).toBe("")
    expect(screen.queryByText(/type a hex value/i)).toBeNull()
    screen.getByRole("img", { name: /Enter a valid colour to preview it/i })
  })
})

function AccentExample() {
  const [accent, setAccent] = useState<string>()
  return <AccentField accent={accent} onAccent={setAccent} />
}

it("accepts an unset embed accent and identifies malformed colour input", () => {
  render(<AccentExample />)
  const field = asInput(screen.getByRole("textbox"))
  expect(field.getAttribute("aria-invalid")).toBeNull()
  fireEvent.click(screen.getByLabelText("Pick a colour"))
  expect(field.value).toBe("")
  fireEvent.change(field, { target: { value: "#123" } })
  expect(field.getAttribute("aria-invalid")).toBe("true")
  fireEvent.change(field, { target: { value: "#5865F2" } })
  expect(field.value).toBe("#5865f2")
  expect(field.getAttribute("aria-invalid")).toBeNull()
  fireEvent.click(screen.getByRole("button", { name: "Clear accent" }))
  expect(field.value).toBe("")
  expect(field.getAttribute("aria-invalid")).toBeNull()
})
