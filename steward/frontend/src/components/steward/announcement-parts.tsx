import type { ReactNode } from "react"

import { DraftDot } from "@/components/steward/draft-dot"
import { selectableRowClass } from "@/components/steward/list-row"
import { choice, t } from "@/lib/texts"
import { cn } from "@/lib/utils"

/** Centered scrollable status or error pane inside the announcements editor column. */
export function EditorStatusPane({ headerControls, children }: { headerControls?: ReactNode; children: ReactNode }) {
  return (
    <div className="flex h-full min-h-0 flex-1 flex-col">
      {headerControls ? (
        <div className="flex shrink-0 items-center gap-2 border-b border-border px-4 py-2">{headerControls}</div>
      ) : null}
      <div className="flex min-h-0 flex-1 items-center justify-center overflow-y-auto p-6">{children}</div>
    </div>
  )
}

/** Unsaved local draft indicator dot for announcement list entries. */
export function AnnouncementDraftDot() {
  return <DraftDot label={t("steward.texts.status", { status: choice("DRAFT") })} />
}

/** Selectable row button inside the announcements list pane. */
export function ListButton({
  current,
  onClick,
  children,
}: {
  current: boolean
  onClick: () => void
  children: ReactNode
}) {
  return (
    <button
      type="button"
      aria-current={current || undefined}
      onClick={onClick}
      className={cn(
        "flex w-full min-w-0 items-center gap-2 rounded-md py-2 pr-2.5 pl-3 text-left pointer-coarse:min-h-control",
        selectableRowClass(current),
      )}
    >
      {children}
    </button>
  )
}

/** Highlights the first case-insensitive match of `query` inside `words`. */
export function Highlighted({ words, query }: { words: string; query: string }) {
  const wanted = query.trim()
  const at = wanted === "" ? -1 : words.toLowerCase().indexOf(wanted.toLowerCase())
  if (at < 0) return <>{words}</>
  const end = at + wanted.length
  return (
    <>
      {words.slice(0, at)}
      <mark className="rounded-sm bg-mark-wash text-foreground">{words.slice(at, end)}</mark>
      {words.slice(end)}
    </>
  )
}
