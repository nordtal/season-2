import * as React from "react"
import { cn } from "@/lib/utils"
import { Drawer as DrawerPrimitive } from "vaul"

import { Button } from "@/components/ui/button"
import { XIcon } from "@/components/ui/icons"
import { t } from "@/lib/texts"

/**
 * `vaul` does the drag. It does not lift the sheet above the keyboard, because vaul ignores the pan that iOS adds. The sheet stands on `--keyboard-inset` instead.
 */
function Drawer({ ...props }: React.ComponentProps<typeof DrawerPrimitive.Root>) {
  return <DrawerPrimitive.Root data-slot="drawer" repositionInputs={false} {...props} />
}

function DrawerTrigger({ ...props }: React.ComponentProps<typeof DrawerPrimitive.Trigger>) {
  return <DrawerPrimitive.Trigger data-slot="drawer-trigger" {...props} />
}

function DrawerPortal({ ...props }: React.ComponentProps<typeof DrawerPrimitive.Portal>) {
  return <DrawerPrimitive.Portal data-slot="drawer-portal" {...props} />
}

function DrawerClose({ ...props }: React.ComponentProps<typeof DrawerPrimitive.Close>) {
  return <DrawerPrimitive.Close data-slot="drawer-close" {...props} />
}

/**
 * The dialog's black wash. It fades with vaul's own state attribute, because vaul drives the sheet's transform.
 */
function DrawerOverlay({ className, ...props }: React.ComponentProps<typeof DrawerPrimitive.Overlay>) {
  return (
    <DrawerPrimitive.Overlay
      data-slot="drawer-overlay"
      className={cn("fixed inset-0 z-50 bg-overlay/50", className)}
      {...props}
    />
  )
}

const PRIMARY_FOCUS_SELECTOR = [
  'input:not([type="hidden"]):not(:disabled)',
  "textarea:not(:disabled)",
  "select:not(:disabled)",
  '[role="combobox"]:not([aria-disabled="true"])',
  '[contenteditable="true"]',
].join(", ")

const NON_PRIMARY_FOCUS_SELECTOR =
  '[data-slot="drawer-close"], [data-slot="dialog-close"], [data-slot="tooltip-trigger"], [data-tip-trigger]'

/**
 * Moves the focus into a sheet that opens. vaul leaves the focus where it was, unless the sheet's own field took it.
 *
 * A field outside the sheet that kept the focus would keep the keyboard open over the sheet, so that field is blurred first.
 */
function takeTheFocus(event: Event) {
  const sheet = event.currentTarget instanceof HTMLElement ? event.currentTarget : event.target
  if (!(sheet instanceof HTMLElement)) return
  if (document.activeElement instanceof HTMLElement && !sheet.contains(document.activeElement)) {
    document.activeElement.blur()
  }
  const field = sheet.querySelector<HTMLElement>(PRIMARY_FOCUS_SELECTOR)
  if (field) {
    event.preventDefault()
    field.focus({ preventScroll: true })
    return
  }
  const firstTabbable = sheet.querySelector<HTMLElement>(
    'a[href], button:not(:disabled), [tabindex]:not([tabindex="-1"])',
  )
  event.preventDefault()
  if (
    firstTabbable &&
    !firstTabbable.matches(NON_PRIMARY_FOCUS_SELECTOR) &&
    firstTabbable.closest(NON_PRIMARY_FOCUS_SELECTOR) === null
  ) {
    firstTabbable.focus({ preventScroll: true })
    return
  }
  sheet.focus({ preventScroll: true })
}

function DrawerContent({
  className,
  children,
  onOpenAutoFocus,
  showCloseButton = false,
  ...props
}: React.ComponentProps<typeof DrawerPrimitive.Content> & {
  showCloseButton?: boolean
}) {
  return (
    <DrawerPortal data-slot="drawer-portal">
      <DrawerOverlay />
      <DrawerPrimitive.Content
        data-slot="drawer-content"
        onOpenAutoFocus={(event) => {
          onOpenAutoFocus?.(event)
          if (!event.defaultPrevented) takeTheFocus(event)
        }}
        className={cn(
          /**
           * `svh` and not `vh`, because on iOS a sheet sized in `vh` puts its footer under the browser chrome. With the keyboard open the sheet stands on the keyboard and fits what is left visible. `lib/app-frame.ts` measures both.
           *
           * A sheet with a search takes that whole height, so its field sits high and never moves under the keyboard, where iOS would pan the page to show it. `--sheet-gutter` is the side padding that a sheet's own rows read.
           */
          "fixed inset-x-0 bottom-(--keyboard-inset,0px) z-50 flex [--sheet-height:min(90svh,calc(var(--visible-height,100svh)-env(safe-area-inset-top)-0.5rem))] max-h-(--sheet-height) has-[input[type=search]]:h-(--sheet-height) has-[[data-slot=command-input]]:h-(--sheet-height) flex-col gap-4 rounded-t-lg border-t border-border bg-popover px-(--sheet-gutter) pt-4 [--sheet-gutter:1.5rem] pb-[max(--spacing(4),env(safe-area-inset-bottom))] text-body text-popover-foreground shadow-xl outline-none",
          className,
        )}
        {...props}
      >
        {/* A picture of the grab handle and not a control, because vaul takes the drag from the whole sheet. */}
        <div aria-hidden className="mx-auto h-1 w-10 shrink-0 rounded-full bg-muted-foreground/30" />
        {showCloseButton && (
          <DrawerPrimitive.Close data-slot="drawer-close" asChild>
            <Button variant="ghost" className="absolute top-3 right-3" size="icon-xs">
              <XIcon />
              <span className="sr-only">{t("steward.form.close")}</span>
            </Button>
          </DrawerPrimitive.Close>
        )}
        {children}
      </DrawerPrimitive.Content>
    </DrawerPortal>
  )
}

function DrawerHeader({ className, ...props }: React.ComponentProps<"div">) {
  return <div data-slot="drawer-header" className={cn("flex flex-col gap-2", className)} {...props} />
}

function DrawerFooter({ className, ...props }: React.ComponentProps<"div">) {
  return (
    <div
      data-slot="drawer-footer"
      className={cn(
        "-mx-(--sheet-gutter) -mb-4 mt-auto flex flex-col-reverse gap-2 border-t border-border bg-popover px-(--sheet-gutter) pt-4 pb-[max(--spacing(4),env(safe-area-inset-bottom))]",
        className,
      )}
      {...props}
    />
  )
}

function DrawerTitle({ className, ...props }: React.ComponentProps<typeof DrawerPrimitive.Title>) {
  return (
    <DrawerPrimitive.Title
      data-slot="drawer-title"
      className={cn("text-heading text-foreground", className)}
      {...props}
    />
  )
}

function DrawerDescription({ className, ...props }: React.ComponentProps<typeof DrawerPrimitive.Description>) {
  return (
    <DrawerPrimitive.Description
      data-slot="drawer-description"
      className={cn(
        "text-body text-muted-foreground *:[a]:underline *:[a]:underline-offset-3 *:[a]:hover:text-foreground",
        className,
      )}
      {...props}
    />
  )
}

export {
  Drawer,
  DrawerClose,
  DrawerContent,
  DrawerDescription,
  DrawerFooter,
  DrawerHeader,
  DrawerOverlay,
  DrawerPortal,
  DrawerTitle,
  DrawerTrigger,
}
