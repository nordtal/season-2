import * as React from "react"
import { Command as CommandPrimitive } from "cmdk"
import { cn } from "@/lib/utils"

import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogDescription,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
} from "@/components/ui/responsive-dialog"
import { InputGroup, InputGroupAddon } from "@/components/ui/input-group"
import { MagnifyingGlassIcon, CheckIcon } from "@/components/ui/icons"
import { useScrollFade } from "@/components/steward/scroll-fade"

function Command({ className, ...props }: React.ComponentProps<typeof CommandPrimitive>) {
  return (
    <CommandPrimitive
      data-slot="command"
      className={cn(
        "flex size-full flex-col overflow-hidden rounded-lg! bg-popover p-1 text-popover-foreground",
        className,
      )}
      {...props}
    />
  )
}

/**
 * In a sheet the field and the rows start on `--sheet-gutter`, less the command's own two 4px insets.
 */
const SHEET_INSET = "data-[slot=drawer-content]:px-[calc(var(--sheet-gutter)-(--spacing(2)))]"

/**
 * `label` names the input through cmdk's hidden label and defaults to `title`.
 *
 * `aria-labelledby` points at that label and outranks `aria-label`, so an empty label leaves the input without a name.
 */
function CommandDialog({
  title,
  description,
  label,
  filter,
  children,
  className,
  showCloseButton = false,
  ...props
}: React.ComponentProps<typeof ResponsiveDialog> & {
  title: string
  description: string
  label?: string
  filter?: React.ComponentProps<typeof CommandPrimitive>["filter"]
  className?: string
  showCloseButton?: boolean
}) {
  return (
    <ResponsiveDialog {...props}>
      <ResponsiveDialogHeader className="sr-only">
        <ResponsiveDialogTitle>{title}</ResponsiveDialogTitle>
        <ResponsiveDialogDescription>{description}</ResponsiveDialogDescription>
      </ResponsiveDialogHeader>
      <ResponsiveDialogContent
        /**
         * `top-1/3` applies to the dialog only. As a sheet, vaul already places the shell above the keyboard.
         */
        className={cn("overflow-hidden rounded-lg! p-0 shadow-xl sm:top-1/3 sm:translate-y-0", SHEET_INSET, className)}
        showCloseButton={showCloseButton}
      >
        {/* `min-h-0 flex-1` makes the list and not the input give way when vaul shrinks the sheet above the keyboard. */}
        <Command label={label ?? title} filter={filter} className="min-h-0 flex-1">
          {children}
        </Command>
      </ResponsiveDialogContent>
    </ResponsiveDialog>
  )
}

function CommandInput({ className, ...props }: React.ComponentProps<typeof CommandPrimitive.Input>) {
  return (
    <div data-slot="command-input-wrapper" className="p-1 pb-0">
      <InputGroup className="h-8! rounded-md! border-input bg-control shadow-none! *:data-[slot=input-group-addon]:pl-2!">
        <CommandPrimitive.Input
          data-slot="command-input"
          className={cn(
            "w-full self-stretch text-body outline-hidden max-md:text-base disabled:cursor-not-allowed disabled:opacity-50",
            className,
          )}
          {...props}
        />
        <InputGroupAddon>
          <MagnifyingGlassIcon className="size-3 shrink-0 text-muted-foreground" />
        </InputGroupAddon>
      </InputGroup>
    </div>
  )
}

function CommandList({ className, onScroll, ref, ...props }: React.ComponentProps<typeof CommandPrimitive.List>) {
  const listRef = React.useRef<HTMLDivElement>(null)
  const { fade, onScroll: updateFade } = useScrollFade(listRef, "vertical")
  const setListRef = React.useCallback(
    (node: HTMLDivElement | null) => {
      listRef.current = node
      if (typeof ref === "function") ref(node)
      else if (ref) ref.current = node
    },
    [ref],
  )

  return (
    <div className="relative flex min-h-0 flex-1 flex-col">
      <CommandPrimitive.List
        ref={setListRef}
        data-slot="command-list"
        onScroll={(event) => {
          onScroll?.(event)
          updateFade()
        }}
        className={cn(
          "sm:max-h-72 min-h-0 flex-1 scroll-py-1 overflow-x-hidden overflow-y-auto outline-none",
          className,
        )}
        {...props}
      />
      {fade.start ? (
        <div
          aria-hidden
          className="pointer-events-none absolute inset-x-0 top-0 h-4 bg-gradient-to-b from-popover to-transparent"
        />
      ) : null}
      {fade.end ? (
        <div
          aria-hidden
          className="pointer-events-none absolute inset-x-0 bottom-0 h-4 bg-gradient-to-t from-popover to-transparent"
        />
      ) : null}
    </div>
  )
}

function CommandEmpty({ className, ...props }: React.ComponentProps<typeof CommandPrimitive.Empty>) {
  return (
    <CommandPrimitive.Empty
      data-slot="command-empty"
      className={cn("py-6 text-center text-body", className)}
      {...props}
    />
  )
}

function CommandGroup({ className, ...props }: React.ComponentProps<typeof CommandPrimitive.Group>) {
  return (
    <CommandPrimitive.Group
      data-slot="command-group"
      className={cn(
        "overflow-hidden p-1 text-foreground **:[[cmdk-group-heading]]:px-2 **:[[cmdk-group-heading]]:py-1.5 **:[[cmdk-group-heading]]:text-caption **:[[cmdk-group-heading]]:font-medium **:[[cmdk-group-heading]]:text-muted-foreground",
        className,
      )}
      {...props}
    />
  )
}

function CommandSeparator({ className, ...props }: React.ComponentProps<typeof CommandPrimitive.Separator>) {
  return (
    <CommandPrimitive.Separator
      data-slot="command-separator"
      className={cn("-mx-1 h-px bg-border", className)}
      {...props}
    />
  )
}

function CommandItem({ className, children, ...props }: React.ComponentProps<typeof CommandPrimitive.Item>) {
  return (
    <CommandPrimitive.Item
      data-slot="command-item"
      className={cn(
        "group/command-item relative flex cursor-default items-center pointer-coarse:min-h-control gap-2 rounded-md px-2 py-1.5 text-body outline-hidden select-none data-[disabled=true]:pointer-events-none data-[disabled=true]:opacity-50 data-selected:bg-accent data-selected:text-foreground [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-3 data-selected:*:[svg]:text-foreground",
        className,
      )}
      {...props}
    >
      {children}
      <CheckIcon className="ml-auto opacity-0 group-has-data-[slot=command-shortcut]/command-item:hidden group-data-[checked=true]/command-item:opacity-100" />
    </CommandPrimitive.Item>
  )
}

function CommandShortcut({ className, ...props }: React.ComponentProps<"span">) {
  return (
    <span
      data-slot="command-shortcut"
      className={cn(
        /**
         * The note is capped, so a long note cannot squeeze the label out, and hidden below 640px, where it would truncate both.
         */
        "ml-auto hidden max-w-9/20 truncate text-caption text-muted-foreground group-data-selected/command-item:text-foreground sm:block",
        className,
      )}
      {...props}
    />
  )
}

export {
  Command,
  CommandDialog,
  CommandInput,
  CommandList,
  CommandEmpty,
  CommandGroup,
  CommandItem,
  CommandShortcut,
  CommandSeparator,
}
