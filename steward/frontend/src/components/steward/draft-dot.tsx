import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

/**
 * The one mark of an unsaved draft: a small dot in the brand blue, named for a screen reader. An empty `label` hides
 * it from one, for a row whose text already says so.
 */
export function DraftDot({ label = t("steward.settings.changed"), className }: { label?: string; className?: string }) {
  return (
    <span
      aria-label={label || undefined}
      aria-hidden={label ? undefined : true}
      className={cn("size-1.5 shrink-0 rounded-full bg-primary", className)}
    />
  )
}
