"use client"

import * as React from "react"
import { cva, type VariantProps } from "class-variance-authority"
import { cn } from "@/lib/utils"
import { Tabs as TabsPrimitive } from "radix-ui"

function Tabs({ className, orientation = "horizontal", ...props }: React.ComponentProps<typeof TabsPrimitive.Root>) {
  return (
    <TabsPrimitive.Root
      data-slot="tabs"
      data-orientation={orientation}
      className={cn("group/tabs flex gap-2 data-horizontal:flex-col", className)}
      {...props}
    />
  )
}

const tabsListVariants = cva(
  "group/tabs-list inline-flex w-fit items-center justify-center rounded-md text-muted-foreground group-data-horizontal/tabs:h-8 group-data-horizontal/tabs:pointer-coarse:h-auto group-data-vertical/tabs:h-fit group-data-vertical/tabs:flex-col data-[variant=line]:h-8 data-[variant=line]:pointer-coarse:h-control data-[variant=line]:rounded-none data-[variant=line]:p-0",
  {
    variants: {
      variant: {
        default:
          "relative overflow-hidden bg-card after:pointer-events-none after:absolute after:inset-0 after:rounded-md after:ring-1 after:ring-inset after:ring-border",
        line: "gap-1 bg-transparent",
      },
    },
    defaultVariants: {
      variant: "default",
    },
  },
)

function TabsList({
  className,
  variant = "default",
  ...props
}: React.ComponentProps<typeof TabsPrimitive.List> & VariantProps<typeof tabsListVariants>) {
  return (
    <TabsPrimitive.List
      data-slot="tabs-list"
      data-variant={variant}
      className={cn(tabsListVariants({ variant }), className)}
      {...props}
    />
  )
}

function TabsTrigger({
  className,
  onPointerDown,
  onKeyDown,
  onBlur,
  ...props
}: React.ComponentProps<typeof TabsPrimitive.Trigger>) {
  // Radix calls focus() inside mousedown, which triggers :focus-visible on pointer clicks in Chromium.
  const [pointerFocus, setPointerFocus] = React.useState(false)
  return (
    <TabsPrimitive.Trigger
      data-slot="tabs-trigger"
      data-pointer-focus={pointerFocus ? "" : undefined}
      onPointerDown={(event) => {
        if (event.button === 0 && !event.ctrlKey) setPointerFocus(true)
        onPointerDown?.(event)
      }}
      onKeyDown={(event) => {
        if (pointerFocus) setPointerFocus(false)
        onKeyDown?.(event)
      }}
      onBlur={(event) => {
        if (pointerFocus) setPointerFocus(false)
        onBlur?.(event)
      }}
      className={cn(
        "relative inline-flex h-8 flex-1 pointer-coarse:min-h-control pointer-coarse:min-w-control items-center justify-center gap-1.5 rounded-none border border-transparent px-2.5 text-body font-medium whitespace-nowrap text-muted-foreground outline-none transition-colors group-data-vertical/tabs:w-full group-data-vertical/tabs:justify-start hover:text-foreground active:bg-control-hover [&:not([data-pointer-focus])]:focus-visible:z-10 group-data-[variant=default]/tabs-list:first:rounded-l-md group-data-[variant=default]/tabs-list:last:rounded-r-md group-data-[variant=default]/tabs-list:[&:not([data-pointer-focus])]:focus-visible:ring-2 group-data-[variant=default]/tabs-list:[&:not([data-pointer-focus])]:focus-visible:ring-ring group-data-[variant=default]/tabs-list:[&:not([data-pointer-focus])]:focus-visible:ring-inset disabled:pointer-events-none disabled:opacity-50 has-data-[icon=inline-end]:pr-1 has-data-[icon=inline-start]:pl-1 group-data-[variant=line]/tabs-list:rounded-md group-data-[variant=line]/tabs-list:border-0 group-data-[variant=line]/tabs-list:bg-transparent group-data-[variant=line]/tabs-list:active:bg-control/60 group-data-[variant=line]/tabs-list:data-active:bg-transparent group-data-[variant=line]/tabs-list:before:pointer-events-none group-data-[variant=line]/tabs-list:before:absolute group-data-[variant=line]/tabs-list:before:inset-x-0 group-data-[variant=line]/tabs-list:before:top-0.5 group-data-[variant=line]/tabs-list:before:bottom-1 group-data-[variant=line]/tabs-list:before:rounded-md group-data-[variant=line]/tabs-list:before:ring-2 group-data-[variant=line]/tabs-list:before:ring-ring group-data-[variant=line]/tabs-list:before:ring-inset group-data-[variant=line]/tabs-list:before:opacity-0 group-data-[variant=line]/tabs-list:[&:not([data-pointer-focus])]:focus-visible:before:opacity-100 data-active:bg-control data-active:text-foreground after:absolute after:bg-primary after:opacity-0 after:transition-opacity group-data-horizontal/tabs:after:inset-x-0 group-data-horizontal/tabs:after:bottom-0 group-data-horizontal/tabs:after:h-0.5 group-data-vertical/tabs:after:inset-y-0 group-data-vertical/tabs:after:-right-1 group-data-vertical/tabs:after:w-0.5 group-data-[variant=line]/tabs-list:data-active:after:opacity-100 [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-3",
        className,
      )}
      {...props}
    />
  )
}

function TabsContent({ className, tabIndex = -1, ...props }: React.ComponentProps<typeof TabsPrimitive.Content>) {
  return (
    <TabsPrimitive.Content
      data-slot="tabs-content"
      tabIndex={tabIndex}
      className={cn("flex-1 text-body outline-none focus-visible:ring-2 focus-visible:ring-ring", className)}
      {...props}
    />
  )
}

export { Tabs, TabsList, TabsTrigger, TabsContent, tabsListVariants }
