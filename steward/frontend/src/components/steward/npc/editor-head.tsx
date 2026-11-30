import { ArrowLeftIcon } from "@/components/ui/icons"
import { Link } from "@tanstack/react-router"
import type { ReactNode } from "react"

import { NPCS_PATH } from "@/lib/npc-paths"
import { t } from "@/lib/texts"
import { Button } from "@/components/ui/button"

/**
 * The editor's head: back link, NPC title, status badge, and actions. On phones the title takes the first row, the
 * `actions` share the second and the `primary` actions the third, each button as wide as its neighbours.
 */
export function EditorHead({
  title,
  status,
  actions,
  primary,
}: {
  title: string
  status?: ReactNode
  actions?: ReactNode
  primary?: ReactNode
}) {
  return (
    <header className="flex flex-col gap-2 sm:flex-row sm:flex-wrap sm:items-center sm:justify-between sm:gap-3">
      <div className="-ml-2 flex min-w-0 items-center justify-between gap-2 sm:justify-start">
        <div className="flex min-w-0 items-center gap-1">
          <Button asChild variant="ghost" size="icon-sm">
            <Link {...NPCS_PATH} aria-label={t("steward.npcs.back")}>
              <ArrowLeftIcon aria-hidden />
            </Link>
          </Button>
          <h2 className="truncate text-title font-semibold font-heading tracking-tight">{title}</h2>
        </div>
        {status ? <div className="shrink-0 sm:hidden">{status}</div> : null}
      </div>
      <div className="flex flex-col gap-1.5 sm:flex-row sm:items-center sm:justify-end sm:gap-2">
        {status ? <div className="hidden shrink-0 sm:flex">{status}</div> : null}
        {actions ? <div className="flex items-center gap-1.5 *:flex-1 sm:gap-2 sm:*:flex-none">{actions}</div> : null}
        {primary ? <div className="flex items-center gap-1.5 *:flex-1 sm:gap-2 sm:*:flex-none">{primary}</div> : null}
      </div>
    </header>
  )
}
