import type { ComponentProps, ReactNode } from "react"
import { cn } from "@/lib/utils"

/** Shared hover, selected, press, inset focus ring and active bar states for selectable rows. */
export function selectableRowClass(selected: boolean): string {
  return cn(
    "relative transition-colors focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset focus-visible:outline-none active:bg-control-hover",
    selected
      ? "bg-control text-foreground before:absolute before:inset-y-1.5 before:left-1 before:w-0.5 before:rounded-full before:bg-primary hover:bg-control-hover"
      : "text-foreground/85 hover:bg-control/60 hover:text-foreground",
  )
}

/** Dense 32 px selectable row for lists. */
export function ListRow({
  selected = false,
  multiline = false,
  leading,
  trailing,
  children,
  className,
  ...props
}: Omit<ComponentProps<"button">, "children"> & {
  selected?: boolean
  /** Allows multi-line row content to wrap instead of truncating the body wrapper. */
  multiline?: boolean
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
        "flex min-h-row pointer-coarse:min-h-control w-full items-center gap-2 rounded-md pr-2.5 pl-3 text-left text-body",
        selectableRowClass(selected),
        className,
      )}
      {...props}
    >
      {leading ? <span className="flex shrink-0 items-center">{leading}</span> : null}
      <span className={cn("min-w-0 flex-1", !multiline && "truncate")}>{children}</span>
      {trailing ? (
        <span className="flex shrink-0 items-center gap-1.5 text-caption text-muted-foreground">{trailing}</span>
      ) : null}
    </button>
  )
}
