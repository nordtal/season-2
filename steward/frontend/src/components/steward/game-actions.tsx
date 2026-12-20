import { useState } from "react"
import { useQueryClient } from "@tanstack/react-query"
import { CheckIcon, SpinnerIcon, type Icon } from "@/components/ui/icons"

import { useGameAction } from "@/lib/queries"
import { t } from "@/lib/texts"
import { AskThenAct } from "@/components/steward/ask-then-act"

export type Ask = {
  path: string
  body: unknown
  title: string
  description: string
  confirm: string
}

export function ActionDialog({ ask, onClose, refresh }: { ask: Ask | null; onClose: () => void; refresh: string }) {
  const client = useQueryClient()
  const action = useGameAction()

  // A new question starts clean, because the answer to the last one does not answer it.
  const reset = action.reset
  const [lastAsk, setLastAsk] = useState(ask)
  if (lastAsk !== ask) {
    setLastAsk(ask)
    reset()
  }

  return (
    <AskThenAct
      open={ask !== null}
      onOpenChange={(open) => {
        if (!open) onClose()
      }}
      title={ask?.title}
      description={ask?.description}
      action={ask?.confirm}
      acting={t("steward.form.waiting")}
      destructive
      act={() => {
        if (!ask) return Promise.resolve()
        return action.mutateAsync({ path: ask.path, body: ask.body }).finally(() => {
          void client.invalidateQueries({ queryKey: [refresh] })
          if (refresh === "smp-track") void client.invalidateQueries({ queryKey: ["milestones-editor"] })
        })
      }}
    />
  )
}

/**
 * The icon of a button that sends a request to a server: its own icon, if any, at rest, a spinner while the server has not done
 * it, and a check once it has. A failure shows on the button's `aria-invalid` and in words beside it. The button
 * carries an `aria-label`, so the status inside it does not change its name.
 */
export function RequestIcon({
  request,
  icon: Idle,
}: {
  request: { isPending: boolean; isSuccess: boolean }
  icon?: Icon
}) {
  return (
    <>
      {request.isPending ? (
        <SpinnerIcon aria-hidden className="animate-spin" />
      ) : request.isSuccess ? (
        <CheckIcon aria-hidden />
      ) : Idle ? (
        <Idle aria-hidden />
      ) : null}
      <span role="status" className="sr-only">
        {request.isSuccess ? t("steward.form.done") : ""}
      </span>
    </>
  )
}
