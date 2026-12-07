import { cleanup, fireEvent, render, screen } from "@testing-library/react"
import { afterEach, describe, expect, it } from "vitest"

import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs"

afterEach(cleanup)

describe("TabsTrigger", () => {
  it("blurs after a mouse click so pointer activation leaves no focus ring", () => {
    render(
      <Tabs defaultValue="first">
        <TabsList>
          <TabsTrigger value="first">First</TabsTrigger>
          <TabsTrigger value="second">Second</TabsTrigger>
        </TabsList>
        <TabsContent value="first">One</TabsContent>
        <TabsContent value="second">Two</TabsContent>
      </Tabs>,
    )

    const second = screen.getByRole("tab", { name: "Second" })
    fireEvent.mouseDown(second, { button: 0 })
    expect(document.activeElement).toBe(second)
    fireEvent.click(second, { detail: 1 })
    expect(document.activeElement).not.toBe(second)
  })
})

describe("TabsContent", () => {
  it("defaults to tabIndex=-1 so keyboard Tab moves straight into panel controls", () => {
    render(
      <Tabs defaultValue="first">
        <TabsList>
          <TabsTrigger value="first">First</TabsTrigger>
          <TabsTrigger value="second">Second</TabsTrigger>
        </TabsList>
        <TabsContent value="first">
          <button type="button">Inside first</button>
        </TabsContent>
        <TabsContent value="second">
          <button type="button">Inside second</button>
        </TabsContent>
      </Tabs>,
    )

    const panel = screen.getByRole("tabpanel")
    expect(panel.getAttribute("tabindex")).toBe("-1")
  })

  it("allows an explicit tabIndex override", () => {
    render(
      <Tabs defaultValue="only">
        <TabsList>
          <TabsTrigger value="only">Only</TabsTrigger>
        </TabsList>
        <TabsContent value="only" tabIndex={0}>
          Panel text
        </TabsContent>
      </Tabs>,
    )

    expect(screen.getByRole("tabpanel").getAttribute("tabindex")).toBe("0")
  })
})
