import { cleanup, fireEvent, render, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { PageHead } from "@/components/steward/page-head"
import { PageTabList, PageTabs } from "@/components/steward/page-tabs"

afterEach(() => {
  cleanup()
})

describe("PageHead", () => {
  it("scrolls the active tab into view when tabs mount after an initial skeleton", async () => {
    const scrollIntoView = vi.fn<(arg?: boolean | ScrollIntoViewOptions) => void>()
    const { rerender } = render(<PageHead title="Network" tabs={<div data-testid="skeleton" />} />)

    rerender(
      <PageHead
        title="Network"
        tabs={
          <div role="tablist">
            <button type="button" role="tab" aria-selected="false">
              Gate
            </button>
            <button
              type="button"
              role="tab"
              aria-selected="true"
              ref={(node) => {
                if (node) node.scrollIntoView = scrollIntoView
              }}
            >
              Plugins
            </button>
          </div>
        }
      />,
    )

    await waitFor(() => {
      expect(scrollIntoView).toHaveBeenCalledWith({ block: "nearest", inline: "nearest" })
    })
  })

  it("shows edge fades when the tab strip overflows horizontally", () => {
    const { container } = render(
      <PageHead
        title="Network"
        tabs={
          <div role="tablist">
            <button type="button" role="tab" aria-selected="true">
              Gate
            </button>
          </div>
        }
      />,
    )
    const strip = container.querySelector<HTMLDivElement>(".overflow-x-auto")!
    Object.defineProperty(strip, "clientWidth", { configurable: true, value: 200 })
    Object.defineProperty(strip, "scrollWidth", { configurable: true, value: 360 })
    Object.defineProperty(strip, "scrollLeft", { configurable: true, writable: true, value: 0 })

    fireEvent.scroll(strip)
    expect(container.querySelector('[data-slot="tabs-fade-left"]')).toBeNull()
    expect(container.querySelector('[data-slot="tabs-fade-right"]')).not.toBeNull()

    strip.scrollLeft = 40
    fireEvent.scroll(strip)
    expect(container.querySelector('[data-slot="tabs-fade-left"]')).not.toBeNull()
    expect(container.querySelector('[data-slot="tabs-fade-right"]')).not.toBeNull()

    strip.scrollLeft = 160
    fireEvent.scroll(strip)
    expect(container.querySelector('[data-slot="tabs-fade-left"]')).not.toBeNull()
    expect(container.querySelector('[data-slot="tabs-fade-right"]')).toBeNull()
  })

  it("keeps PageTabList on one horizontally scrollable row on narrow phones", () => {
    const { container } = render(
      <PageTabs value="available" onValueChange={() => {}}>
        <PageHead
          title="Operations"
          tabs={
            <PageTabList
              tabs={[
                { value: "available", label: "Available" },
                { value: "runs", label: "Runs" },
                { value: "backups", label: "Backups" },
                { value: "storage", label: "Schedule & storage" },
              ]}
            />
          }
        />
      </PageTabs>,
    )

    const list = container.querySelector('[role="tablist"]')!
    expect(list.className).not.toContain("overflow-x-auto")
    expect(list.parentElement?.className).toContain("overflow-x-auto")
    expect(list.className).toContain("whitespace-nowrap")
    expect(list.className).not.toContain("flex-wrap")
  })
})
