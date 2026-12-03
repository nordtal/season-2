import { cleanup, render, screen } from "@testing-library/react"
import { afterEach, describe, expect, it } from "vitest"

import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs"

afterEach(cleanup)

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
