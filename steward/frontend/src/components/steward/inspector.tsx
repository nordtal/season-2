import { XIcon } from "@/components/ui/icons"
import type { ReactNode } from "react"

import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { ScrollArea } from "@/components/ui/scroll-area"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

/** Docked panel that edits or inspects the current selection in place. */
export function Inspector({
  title,
  state,
  actions,
  onClose,
  closeLabel = t("steward.form.close"),
  footer,
  children,
  className,
}: {
  title: ReactNode
  state?: ReactNode
  actions?: ReactNode
  onClose?: () => void
  closeLabel?: string
  footer?: ReactNode
  children: ReactNode
  className?: string
}) {
  return (
    <aside
      data-slot="inspector"
      className={cn("flex min-h-0 w-full flex-col bg-card text-card-foreground lg:w-inspector", className)}
    >
      <div className="flex min-h-row shrink-0 items-center justify-between gap-2 border-b border-border px-3 py-2">
        <div className="flex min-w-0 items-center gap-2">
          <h2 className="truncate font-heading text-heading font-semibold tracking-tight">{title}</h2>
          {state ? <div className="shrink-0">{state}</div> : null}
        </div>
        <div className="flex shrink-0 items-center gap-1">
          {actions}
          {onClose ? (
            <Hint tip={closeLabel}>
              <Button type="button" variant="ghost" size="icon-sm" aria-label={closeLabel} onClick={onClose}>
                <XIcon aria-hidden />
              </Button>
            </Hint>
          ) : null}
        </div>
      </div>
      <ScrollArea className="min-h-0 flex-1">
        <div className="@container/inspector-fields flex flex-col gap-4 p-3">{children}</div>
      </ScrollArea>
      {footer ? <div className="shrink-0 border-t border-border p-3">{footer}</div> : null}
    </aside>
  )
}
