import { useMemo } from "react"

import type { Npc, NpcMenu, NpcView } from "@/lib/api"
import { useGameData } from "@/lib/queries-settings"
import { t } from "@/lib/texts"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { useDialogueWords } from "@/components/steward/npc/dialogue-words"
import { diffNpcs } from "@/components/steward/npc/versions"
import { Button } from "@/components/ui/button"

/** Asks before a draft goes live on every server, with each change against the published version. */
export function PublishAsk({
  open,
  onOpenChange,
  npc,
  name,
  published,
  menus,
  onPublish,
}: {
  open: boolean
  onOpenChange: (open: boolean) => void
  npc: Npc
  name: string
  published: NpcView | undefined
  menus: NpcMenu[]
  onPublish: () => void
}) {
  const words = useDialogueWords()
  const game = useGameData(open).data
  const changes = useMemo(
    () => (open && published ? diffNpcs(published.npc, npc, words, menus, game) : []),
    [open, published, npc, words, menus, game],
  )
  return (
    <AskThenAct
      open={open}
      onOpenChange={onOpenChange}
      title={t("steward.npcs.publish-ask", { name })}
      description={
        published
          ? t("steward.npcs.publish-note", { count: changes.length })
          : t("steward.npcs.publish-first", { name })
      }
      action={t("steward.npcs.publish")}
      acting={t("steward.npcs.publishing")}
      act={() => {
        onOpenChange(false)
        onPublish()
      }}
    >
      {changes.length > 0 ? (
        <ul
          aria-label={t("steward.npcs.versions")}
          className="flex max-h-60 flex-col gap-1 overflow-y-auto text-caption"
        >
          {changes.map((entry, index) => (
            <li key={`${entry.field}-${index}`} className="flex min-w-0 flex-col">
              <span className="font-medium text-foreground">{entry.field}</span>
              {entry.after !== undefined ? (
                <span className="truncate text-muted-foreground">{entry.after.split("\n")[0]}</span>
              ) : (
                <span className="text-destructive-text">{t("steward.npcs.removed")}</span>
              )}
            </li>
          ))}
        </ul>
      ) : null}
    </AskThenAct>
  )
}

/** Offers the live version or an overwrite when a publish meets a version published since the draft was read. */
export function PublishConflict({
  open,
  onOpenChange,
  name,
  live,
  base,
  overwriting,
  onLoadLive,
  onOverwrite,
}: {
  open: boolean
  onOpenChange: (open: boolean) => void
  name: string
  live: number
  base: number
  /** Whether the overwrite is held back. */
  overwriting: boolean
  onLoadLive: () => void
  onOverwrite: () => void
}) {
  return (
    <AskThenAct
      open={open}
      onOpenChange={onOpenChange}
      title={t("steward.npcs.conflict", { name })}
      description={t("steward.npcs.conflict-note", { live, read: base })}
      action={t("steward.npcs.load-live", { live })}
      act={onLoadLive}
    >
      <Button type="button" variant="outline" disabled={overwriting} onClick={onOverwrite}>
        {t("steward.npcs.overwrite", { live })}
      </Button>
    </AskThenAct>
  )
}
