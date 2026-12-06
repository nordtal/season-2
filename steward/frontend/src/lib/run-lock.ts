import type { KeyboardEvent, MouseEvent } from "react"

import type { Run } from "@/lib/api"
import { useActiveRun } from "@/lib/queries"
import { runKind } from "@/components/steward/status"
import { choice, t } from "@/lib/texts"
import { cn } from "@/lib/utils"

/**
 * One run in the network at a time. While one is open, the buttons that would start another are locked and their title names it. An unanswered `/api/updates/active` locks nothing, and the backend still refuses.
 */
export function useRunLock(): { run: Run | null; locked: boolean; title: string | undefined } {
  const active = useActiveRun()
  const run = active.data?.run ?? null
  return { run, locked: run !== null, title: run ? lockTitle(run) : undefined }
}

export function lockTitle(run: Run): string {
  return t("steward.operations.under-way", { kind: runKind(run.kind), run: run.id, status: choice(run.status) })
}

/** Keeps a locked run trigger focusable for its tooltip while blocking pointer and keyboard activation. */
export function lockedTriggerProps(locked: boolean, className?: string) {
  return {
    "aria-disabled": locked || undefined,
    className: cn(className, locked && "cursor-not-allowed opacity-50"),
    onClick: (event: MouseEvent<HTMLButtonElement>) => {
      if (locked) event.preventDefault()
    },
    onKeyDown: (event: KeyboardEvent<HTMLButtonElement>) => {
      if (locked && (event.key === "Enter" || event.key === " ")) event.preventDefault()
    },
  }
}

/** An empty scope is the whole network. */
export function touches(run: Run, service: string): boolean {
  return run.scope.length === 0 || run.scope.includes(service)
}
