import { useState, type ReactNode } from "react"

import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu"
import { DotsThreeIcon } from "@/components/ui/icons"

export type RowAction = {
  key: string
  label: string
  icon?: ReactNode
  onSelect: () => void
  destructive?: boolean
  disabled?: boolean
}

/**
 * Shared overflow menu for table rows and page headers. Regular actions sit above a separator and destructive ones below.
 */
export function RowActions({
  actions,
  label,
  triggerVariant = "ghost",
  size = "row",
  disabled = false,
  modal,
}: {
  actions: readonly RowAction[]
  label: string
  triggerVariant?: "ghost" | "outline"
  size?: "row" | "sm"
  disabled?: boolean
  modal?: boolean
}) {
  const [open, setOpen] = useState(false)
  if (actions.length === 0) return null

  const regular = actions.filter((action) => !action.destructive)
  const destructive = actions.filter((action) => action.destructive)

  return (
    <div className="flex items-center justify-end">
      <DropdownMenu open={open} onOpenChange={setOpen} modal={modal}>
        <DropdownMenuTrigger asChild>
          <Hint tip={open ? undefined : label}>
            {/* In row size, a square of the row's height fits its column and leaves the row as high as the others. */}
            <Button
              type="button"
              variant={triggerVariant}
              size={size === "row" ? "icon" : "icon-sm"}
              aria-label={label}
              disabled={disabled}
              className={size === "row" ? "size-row min-h-0" : undefined}
            >
              <DotsThreeIcon aria-hidden />
            </Button>
          </Hint>
        </DropdownMenuTrigger>
        <DropdownMenuContent align="end" collisionPadding={8} className="w-auto min-w-44">
          {regular.map((action) => (
            <DropdownMenuItem key={action.key} disabled={action.disabled} onSelect={action.onSelect}>
              {action.icon}
              {action.label}
            </DropdownMenuItem>
          ))}
          {regular.length > 0 && destructive.length > 0 ? <DropdownMenuSeparator /> : null}
          {destructive.map((action) => (
            <DropdownMenuItem
              key={action.key}
              variant="destructive"
              disabled={action.disabled}
              onSelect={action.onSelect}
            >
              {action.icon}
              {action.label}
            </DropdownMenuItem>
          ))}
        </DropdownMenuContent>
      </DropdownMenu>
    </div>
  )
}
