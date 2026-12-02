import { useQueryClient } from "@tanstack/react-query"
import { useRef, useState } from "react"
import { toast } from "sonner"

import { api, type CommandAsked, type Npc } from "@/lib/api"
import type { Language } from "@/lib/npc"
import { notify } from "@/lib/notify"
import { finalRun } from "@/lib/queries-commands"
import { message, t } from "@/lib/texts"

/**
 * Plays a draft's dialogue on the signed-in person in the game, and takes it back. `playing` is the run while it lasts,
 * and a run that ends badly says why.
 */
export function usePlayOnMe() {
  const client = useQueryClient()
  const [playing, setPlaying] = useState<string | null>(null)
  const [starting, setStarting] = useState(false)
  const play = useRef<string | null>(null)

  const ended = (id: string) => {
    if (play.current !== id) return false
    play.current = null
    setPlaying(null)
    return true
  }

  const start = async (npc: Npc, language: Language) => {
    setStarting(true)
    try {
      const asked = await api<CommandAsked>("/api/npc-preview", { method: "POST", body: { npc, language } })
      setStarting(false)
      play.current = asked.id
      setPlaying(asked.id)
      const run = await finalRun(client, asked.id)
      if (!ended(asked.id) || run.status === "DONE" || run.status === "CANCELLED") return
      if (run.status === "REFUSED" || run.status === "EXPIRED") toast.error(t("steward.answer.take-in-offline"))
      else toast.error(t("steward.npcs.not-played"), { description: run.result ? message(run.result) : undefined })
    } catch (error) {
      setStarting(false)
      play.current = null
      setPlaying(null)
      notify.failed(error, t("steward.npcs.not-played"))
    }
  }

  const cancel = () => {
    const id = playing
    if (id === null || !ended(id)) return
    api<void>(`/api/commands/${id}`, { method: "DELETE" }).catch((error: unknown) =>
      notify.failed(error, t("steward.npcs.not-played")),
    )
  }

  return { playing, starting, start, cancel }
}
