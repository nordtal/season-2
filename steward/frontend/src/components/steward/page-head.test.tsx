import { cleanup, render, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { PageHead } from "@/components/steward/page-head"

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
})
