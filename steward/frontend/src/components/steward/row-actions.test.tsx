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

  it("keeps disabled actions with a disabledReason focusable with aria-disabled and blocks activation", async () => {
    const onRestart = vi.fn<() => void>()
    const onPlainDisabled = vi.fn<() => void>()
    render(
      <TooltipProvider>
        <RowActions
          label="More actions"
          actions={[
            {
              key: "plain",
              label: "Download",
              disabled: true,
              onSelect: onPlainDisabled,
            },
            {
              key: "restart",
              label: "Restart everything",
              destructive: true,
              disabled: true,
              disabledReason: "Run #55 is running: Update",
              onSelect: onRestart,
            },
          ]}
        />
      </TooltipProvider>,
    )

    const trigger = screen.getByRole("button", { name: "More actions" })
    fireEvent.pointerDown(trigger)
    fireEvent.click(trigger)

    const items = await screen.findAllByRole("menuitem")
    const plain = items[0]
    const restart = items[1]

    expect(plain.hasAttribute("data-disabled")).toBe(true)
    expect(restart.getAttribute("aria-disabled")).toBe("true")
    expect(restart.hasAttribute("data-disabled")).toBe(false)
    expect(restart.textContent).toContain("Run #55 is running: Update")

    fireEvent.click(restart)
    expect(onRestart).not.toHaveBeenCalled()
    expect(screen.getByRole("menu")).toBeTruthy()
  })
})
