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
  detail?: string
  icon?: ReactNode
  onSelect: () => void
  destructive?: boolean
  disabled?: boolean
  /** Visible muted explanation shown inside a disabled menu item. */
  disabledReason?: string
}

/**
 * Shared overflow menu for table rows and page headers. Regular actions sit above a separator and destructive ones below.
 */
export function RowActions({
  actions,
  label,
  triggerVariant = "ghost",
  size = "default",
  disabled = false,
  modal,
}: {
  actions: readonly RowAction[]
  label: string
  triggerVariant?: "ghost" | "outline"
  size?: "default" | "compact"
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
            {/* Default matches row height (32 px); compact uses 24 px for dense inline controls. */}
            <Button
              type="button"
              variant={triggerVariant}
              size={size === "compact" ? "icon-xs" : "icon"}
              aria-label={label}
              disabled={disabled}
              className={size === "default" ? "size-row min-h-0" : undefined}
            >
              <DotsThreeIcon aria-hidden />
            </Button>
          </Hint>
        </DropdownMenuTrigger>
        <DropdownMenuContent align="end" collisionPadding={8} className="w-auto min-w-44">
          {regular.map((action) => (
            <ActionItem key={action.key} action={action} />
          ))}
          {regular.length > 0 && destructive.length > 0 ? <DropdownMenuSeparator /> : null}
          {destructive.map((action) => (
            <ActionItem key={action.key} action={action} destructive />
          ))}
        </DropdownMenuContent>
      </DropdownMenu>
    </div>
  )
}

function ActionItem({ action, destructive }: { action: RowAction; destructive?: boolean }) {
  const showReason = Boolean(action.disabled && action.disabledReason)
  return (
    <DropdownMenuItem
      variant={destructive ? "destructive" : undefined}
      disabled={showReason ? undefined : action.disabled}
      aria-disabled={showReason ? true : undefined}
      onSelect={(event) => {
        if (showReason) {
          event.preventDefault()
          return
        }
        action.onSelect()
      }}
      className={showReason ? "flex-col items-start gap-0.5 aria-disabled:opacity-50" : undefined}
    >
      <span className="inline-flex items-center gap-2">
        {action.icon}
        <span className="flex min-w-0 flex-col">
          <span>{action.label}</span>
          {!showReason && action.detail ? (
            <span className="text-caption text-muted-foreground">{action.detail}</span>
          ) : null}
        </span>
      </span>
      {showReason ? (
        <span className="text-caption font-normal text-muted-foreground">{action.disabledReason}</span>
      ) : null}
    </DropdownMenuItem>
  )
}
