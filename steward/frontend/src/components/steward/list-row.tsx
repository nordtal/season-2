import type { ComponentProps, ReactNode } from "react"
import { cn } from "@/lib/utils"

/** Dense 32 px selectable row for lists. */
export function ListRow({
  selected = false,
  leading,
  trailing,
  children,
  className,
  ...props
}: Omit<ComponentProps<"button">, "children"> & {
  selected?: boolean
  leading?: ReactNode
  trailing?: ReactNode
  children: ReactNode
}) {
  return (
    <button
      type="button"
      data-slot="list-row"
      data-selected={selected ? "true" : undefined}
      aria-current={selected ? "true" : undefined}
      className={cn(
        "relative flex min-h-row pointer-coarse:min-h-control w-full items-center gap-2 rounded-md px-2.5 text-left text-body transition-colors focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none",
        selected
          ? "bg-control text-foreground before:absolute before:inset-y-1.5 before:left-0 before:w-0.5 before:rounded-full before:bg-primary hover:bg-control-hover"
          : "text-foreground/85 hover:bg-popover hover:text-foreground",
        className,
      )}
      {...props}
    >
      {leading ? <span className="flex shrink-0 items-center">{leading}</span> : null}
      <span className="min-w-0 flex-1 truncate">{children}</span>
      {trailing ? (
        <span className="flex shrink-0 items-center gap-1.5 text-caption text-muted-foreground">{trailing}</span>
      ) : null}
    </button>
  )
}
