import type { ComponentProps } from "react"
import { cn } from "@/lib/utils"
import { shortcutTokens } from "@/lib/shortcuts"
import { t } from "@/lib/texts"

/** Keycap mark for a single key or key combination. */
export function Kbd({ className, ...props }: ComponentProps<"kbd">) {
  return (
    <kbd
      data-slot="kbd"
      className={cn(
        "inline-flex h-5 min-w-5 items-center justify-center rounded-sm border border-input bg-control px-1.5 font-mono text-badge leading-none text-control-foreground",
        className,
      )}
      {...props}
    />
  )
}

/** Renders a registered shortcut string as one or more keycaps. */
export function ShortcutKeys({ keys, className }: { keys: string; className?: string }) {
  const tokens = shortcutTokens(keys)
  return (
    <span className={cn("inline-flex items-center gap-1", className)}>
      {tokens.map((token, index) =>
        token === "then" ? (
          <span key={index} className="text-caption text-muted-foreground">
            {t("steward.shortcuts.then")}
          </span>
        ) : (
          <Kbd key={index}>{token}</Kbd>
        ),
      )}
    </span>
  )
}
