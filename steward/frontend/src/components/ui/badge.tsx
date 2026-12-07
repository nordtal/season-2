import * as React from "react"
import { cva, type VariantProps } from "class-variance-authority"
import { cn } from "@/lib/utils"
import { Slot } from "radix-ui"

const badgeVariants = cva(
  "group/badge inline-flex h-5 w-fit shrink-0 items-center justify-center gap-1 overflow-hidden rounded-full border border-transparent px-1.5 py-0.5 text-badge font-medium whitespace-nowrap transition-colors focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/50 aria-invalid:border-destructive aria-invalid:ring-destructive/20 [&>svg]:pointer-events-none [&>svg]:size-3!",
  {
    variants: {
      variant: {
        default: "bg-primary text-primary-foreground [a]:hover:bg-primary/80",
        secondary: "border-border bg-control text-control-foreground [a]:hover:bg-control-hover",
        destructive: "border-border bg-transparent text-destructive-text [a]:hover:bg-control",
        outline: "border-border text-foreground [a]:hover:bg-control",
        ghost: "hover:bg-control hover:text-foreground",
        link: "text-primary-text underline-offset-4 hover:underline",
        ok: "border-border bg-transparent text-foreground",
        warn: "border-border bg-transparent text-warning",
        down: "border-border bg-transparent text-destructive-text",
        idle: "border-border bg-control text-muted-foreground",
      },
    },
    defaultVariants: {
      variant: "idle",
    },
  },
)

function Badge({
  className,
  variant = "idle",
  asChild = false,
  ...props
}: React.ComponentProps<"span"> & VariantProps<typeof badgeVariants> & { asChild?: boolean }) {
  const Comp = asChild ? Slot.Root : "span"

  return (
    <Comp data-slot="badge" data-variant={variant} className={cn(badgeVariants({ variant }), className)} {...props} />
  )
}

export { Badge, badgeVariants }
