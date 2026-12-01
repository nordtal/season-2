import { cleanup, fireEvent, render, screen } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { RowActions } from "@/components/steward/row-actions"
import { TooltipProvider } from "@/components/ui/tooltip"

afterEach(cleanup)

describe("a row's actions", () => {
  it("fold into a ghost three-dot button as high as the row", () => {
    render(
      <TooltipProvider>
        <RowActions label="Actions for Ally" actions={[{ key: "a", label: "Grant", onSelect: () => {} }]} />
      </TooltipProvider>,
    )

    const trigger = screen.getByRole("button", { name: "Actions for Ally" })
    expect(trigger.dataset.variant).toBe("ghost")
    expect(trigger.className).toContain("size-row")
  })

  it("opens a menu with regular actions above a separator and destructive actions below", async () => {
    const onGrant = vi.fn<() => void>()
    const onRevoke = vi.fn<() => void>()
    render(
      <TooltipProvider>
        <RowActions
          label="Actions for Ally"
          actions={[
            { key: "revoke", label: "Revoke access", destructive: true, onSelect: onRevoke },
            { key: "grant", label: "Grant access", onSelect: onGrant },
          ]}
        />
      </TooltipProvider>,
    )

    const trigger = screen.getByRole("button", { name: "Actions for Ally" })
    fireEvent.pointerDown(trigger)
    fireEvent.click(trigger)

    const menu = await screen.findByRole("menu")
    const items = await screen.findAllByRole("menuitem")
    expect(items.map((item) => item.textContent)).toEqual(["Grant access", "Revoke access"])
    expect(items[1].dataset.variant).toBe("destructive")
    expect(menu.querySelector('[role="separator"]')).toBeTruthy()

    fireEvent.click(items[0])
    expect(onGrant).toHaveBeenCalledOnce()
  })
})
