import type { ComponentProps, ReactNode } from "react"

import { ShortcutKeys } from "@/components/steward/kbd"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { cn } from "@/lib/utils"

/** Horizontal strip of compact workspace controls. */
export function Toolbar({ children, className, ...props }: ComponentProps<"div"> & { children: ReactNode }) {
  return (
    <div role="toolbar" data-slot="toolbar" className={cn("flex flex-wrap items-center gap-1.5", className)} {...props}>
      {children}
    </div>
  )
}

/** Icon-only or compact toolbar button that always carries a Hint with its name and optional shortcut. */
export function ToolbarButton({
  label,
  shortcut,
  active = false,
  className,
  children,
  ...props
}: Omit<ComponentProps<typeof Button>, "aria-label"> & {
  label: string
  shortcut?: string
  active?: boolean
}) {
  return (
    <Hint
      tip={
        <span className="inline-flex items-center gap-1.5">
          <span>{label}</span>
          {shortcut ? <ShortcutKeys keys={shortcut} /> : null}
        </span>
      }
    >
      <Button
        type="button"
        variant={active ? "secondary" : "ghost"}
        size="icon-sm"
        aria-label={label}
        aria-pressed={active || undefined}
        className={cn(active && "ring-1 ring-input", className)}
        {...props}
      >
        {children}
      </Button>
    </Hint>
  )
}
