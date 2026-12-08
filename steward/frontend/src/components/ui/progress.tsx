import * as React from "react"
import { cn } from "@/lib/utils"
import { Progress as ProgressPrimitive } from "radix-ui"

function Progress({
  className,
  value,
  variant = "default",
  ...props
}: React.ComponentProps<typeof ProgressPrimitive.Root> & { variant?: "default" | "neutral" }) {
  return (
    <ProgressPrimitive.Root
      data-slot="progress"
      /**
       * `value` was destructured out of `props`, so without this attribute a screen reader announces an indeterminate bar.
       */
      value={value}
      className={cn("relative flex h-1 w-full items-center overflow-x-hidden rounded-full bg-control", className)}
      {...props}
    >
      <ProgressPrimitive.Indicator
        data-slot="progress-indicator"
        className={cn(
          "size-full flex-1 transition-transform duration-(--duration-shell) ease-out",
          variant === "neutral" ? "bg-muted-foreground" : "bg-primary",
        )}
        style={{ transform: `translateX(-${100 - (value || 0)}%)` }}
      />
    </ProgressPrimitive.Root>
  )
}

export { Progress }
