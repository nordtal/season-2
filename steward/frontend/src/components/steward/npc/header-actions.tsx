import { ClockCounterClockwiseIcon, SpinnerIcon, XIcon } from "@/components/ui/icons"

import type { Npc } from "@/lib/api"
import type { Problem, Warning } from "@/lib/npc"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import { type IssueTarget, ProblemsPopover } from "@/components/steward/npc/problems"
import { RowActions, type RowAction } from "@/components/steward/row-actions"
import { StatusBadge } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"

/** Header actions for `/npcs/$id`: keeps Publish and Play visible on phone by folding secondary actions into overflow. */
export function NpcHeaderActions({
  npc,
  live,
  dirty,
  playing,
  starting,
  publishing,
  invalidCoordinates,
  problems,
  warnings,
  problemsOpen,
  onProblemsOpenChange,
  onSelectIssue,
  onDiscard,
  onVersions,
  onPlay,
  onCancelPlay,
  onFollow,
  onPublish,
}: {
  npc: Npc
  live: number
  dirty: boolean
  playing: string | null
  starting: boolean
  publishing: boolean
  invalidCoordinates: boolean
  problems: Problem[]
  warnings: Warning[]
  problemsOpen: boolean
  onProblemsOpenChange: (open: boolean) => void
  onSelectIssue: (target: IssueTarget) => void
  onDiscard: () => void
  onVersions: () => void
  onPlay: () => void
  onCancelPlay: () => void
  /** Opens the dialogue in the browser, from any step, without a player in the game. */
  onFollow: () => void
  onPublish: () => void
}) {
  const overflow: RowAction[] = [
    ...(live > 0
      ? [
          {
            key: "versions",
            label: t("steward.npcs.versions"),
            icon: <ClockCounterClockwiseIcon aria-hidden />,
            onSelect: onVersions,
          },
        ]
      : []),
    ...(dirty
      ? [
          {
            key: "discard",
            label: t("steward.npcs.discard"),
            destructive: true,
            onSelect: onDiscard,
          },
        ]
      : []),
  ]
  return (
    <>
      {dirty ? (
        <Button type="button" variant="ghost" size="sm" className="shrink-0 max-sm:hidden" onClick={onDiscard}>
          {t("steward.npcs.discard")}
        </Button>
      ) : null}
      {live > 0 ? (
        <Button type="button" variant="ghost" size="sm" className="shrink-0 max-sm:hidden" onClick={onVersions}>
          <ClockCounterClockwiseIcon aria-hidden />
          {t("steward.npcs.versions")}
        </Button>
      ) : null}
      {overflow.length > 0 ? (
        <div className="sm:hidden">
          <RowActions
            label={t("steward.service-page.more-actions")}
            triggerVariant="ghost"
            size="sm"
            actions={overflow}
          />
        </div>
      ) : null}
      <Button type="button" variant="outline" size="sm" className="shrink-0" onClick={onFollow}>
        {t("steward.npcs.browser-preview")}
      </Button>
      {playing === null ? (
        <Button type="button" variant="secondary" size="sm" disabled={starting} className="shrink-0" onClick={onPlay}>
          <TERM_ICON.start aria-hidden />
          {t("steward.npcs.play")}
        </Button>
      ) : (
        <Button type="button" variant="destructive" size="sm" className="shrink-0" onClick={onCancelPlay}>
          <XIcon aria-hidden />
          {t("steward.npcs.cancel-play")}
        </Button>
      )}
      <ProblemsPopover
        npc={npc}
        problems={problems}
        warnings={warnings}
        open={problemsOpen}
        onOpenChange={onProblemsOpenChange}
        onSelect={onSelectIssue}
      />
      <Button
        type="button"
        variant={dirty && problems.length === 0 ? "default" : "secondary"}
        size="sm"
        className={cn("shrink-0", !dirty && "border-border disabled:text-muted-foreground disabled:opacity-100")}
        disabled={!dirty || publishing || invalidCoordinates}
        onClick={onPublish}
      >
        {publishing ? <SpinnerIcon aria-hidden className="animate-spin" /> : null}
        {publishing ? t("steward.npcs.publishing") : t("steward.npcs.publish")}
      </Button>
    </>
  )
}

/** Whether the NPC was never published, has unpublished changes, or is live as a version. */
export function NpcStatus({ live, dirty }: { live: number; dirty: boolean }) {
  if (live === 0) return <StatusBadge tone="warn">{t("steward.npcs.draft-unpublished")}</StatusBadge>
  if (dirty) return <StatusBadge tone="warn">{t("steward.npcs.changed")}</StatusBadge>
  return <Badge variant="secondary">{t("steward.npcs.live", { version: live })}</Badge>
}
