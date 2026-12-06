import { ArrowSquareOutIcon } from "@/components/ui/icons"
import type { ReactNode } from "react"

import type { AnnouncementView, EditReceipt } from "@/lib/api"
import { dateTime } from "@/lib/format"
import { languageName } from "@/lib/language-names"
import { useGuildChannels } from "@/lib/queries"
import { choice, t } from "@/lib/texts"
import { DeliveryPills } from "@/components/steward/announcement-templates"
import { StatusBadge } from "@/components/steward/status"

/** Flat list of independent live PATCH receipts for one announcement. */
export function EditReceiptsList({
  edits,
  channelName,
}: {
  edits: EditReceipt[]
  channelName: (channelId: string) => string
}) {
  if (edits.length === 0) return null
  return (
    <section aria-label={t("steward.announcements.edit-receipts-heading")} className="flex min-w-0 flex-col gap-2">
      <h3 className="text-label font-medium text-foreground">{t("steward.announcements.edit-receipts-heading")}</h3>
      <ul className="flex flex-col divide-y divide-border rounded-md border border-border bg-card">
        {edits.map((edit) => {
          const tone =
            edit.state === "APPLIED"
              ? "ok"
              : edit.state === "FAILED"
                ? "down"
                : edit.state === "DELETED_TARGET" || edit.state === "UNSETTLED"
                  ? "warn"
                  : "idle"
          const detail =
            edit.state === "DELETED_TARGET"
              ? t("steward.announcements.deleted-in-discord-note")
              : edit.state !== "SUPERSEDED" && edit.error
                ? t("steward.announcements.delivery-error", { error: choice(edit.error) })
                : undefined
          return (
            <li key={edit.id} className="flex flex-col gap-1 px-3 py-2 text-label">
              <div className="flex min-w-0 flex-wrap items-center gap-2">
                <span className="font-medium text-foreground">{languageName(edit.language)}</span>
                <span className="text-caption text-muted-foreground">{channelName(edit.channel)}</span>
                <StatusBadge tone={tone}>
                  {t("steward.announcements.edit-state", { state: choice(edit.state) })}
                </StatusBadge>
                <span className="text-caption text-muted-foreground tabular-nums">
                  {t("steward.announcements.edit-revision", { revision: edit.revision })}
                </span>
                {edit.discordEditedAt ? (
                  <span className="text-caption text-muted-foreground tabular-nums">
                    {t("steward.announcements.discord-edited-at", { time: dateTime(edit.discordEditedAt) })}
                  </span>
                ) : null}
                <span className="flex-1" />
                <span className="text-caption text-muted-foreground tabular-nums">{dateTime(edit.created)}</span>
              </div>
              {detail ? (
                <p
                  className={
                    edit.state === "FAILED"
                      ? "text-caption text-destructive"
                      : edit.state === "DELETED_TARGET" || edit.state === "UNSETTLED"
                        ? "text-caption text-warning"
                        : "text-caption text-muted-foreground"
                  }
                >
                  {detail}
                </p>
              ) : null}
            </li>
          )
        })}
      </ul>
    </section>
  )
}

/** Read-only receipt view of an announcement kept readable after safe removal. */
export function AnnouncementReceipt({
  announcement,
  heading,
  guildId,
  leadingActions,
  headerActions,
}: {
  announcement: AnnouncementView
  heading: string
  guildId?: string
  leadingActions?: ReactNode
  headerActions?: ReactNode
}) {
  const guild = useGuildChannels()
  const channelName = (channelId: string) =>
    `#${guild.data?.entries.find((entry) => entry.id === channelId)?.name ?? channelId}`

  return (
    <article aria-label={heading} className="flex h-full min-h-0 min-w-0 flex-1 flex-col bg-background">
      <div className="flex shrink-0 flex-col gap-1.5 border-b border-border px-4 py-2.5">
        <div className="flex min-w-0 items-center gap-2">
          {leadingActions}
          <h2 className="min-w-0 flex-1 truncate text-heading font-semibold text-foreground">{heading}</h2>
          {headerActions ? <div className="flex shrink-0 items-center gap-1.5">{headerActions}</div> : null}
        </div>
        <div className="flex min-w-0 flex-wrap items-center gap-2">
          <StatusBadge tone="idle">{t("steward.announcements.removed-badge")}</StatusBadge>
          {announcement.removed ? (
            <span className="text-caption text-muted-foreground tabular-nums">
              {t("steward.announcements.removed-at", { time: dateTime(announcement.removed) })}
            </span>
          ) : null}
          <DeliveryPills announcement={announcement} />
        </div>
      </div>

      <div className="@container flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto p-4">
        <section aria-label={t("steward.announcements.receipts-heading")} className="flex min-w-0 flex-col gap-2">
          <h3 className="text-label font-medium text-foreground">{t("steward.announcements.receipts-heading")}</h3>
          <ul className="flex flex-col divide-y divide-border rounded-md border border-border bg-card">
            {(announcement.posts ?? []).map((post) => {
              const jumpUrl =
                guildId && post.messageId
                  ? `https://discord.com/channels/${guildId}/${post.channel}/${post.messageId}`
                  : undefined
              const blocked =
                post.state === "UNSETTLED" &&
                (post.reason === "MISSING_PERMISSIONS" ||
                  post.reason === "HISTORY_TOO_LONG" ||
                  post.reason === "LEGACY_UNVERIFIABLE")
              const tone = post.state === "POSTED" ? "ok" : post.state === "ABSENT" ? "down" : blocked ? "warn" : "idle"
              const statusLabel = blocked
                ? t("steward.announcements.sending-paused")
                : t("steward.announcements.post-state", { state: choice(post.state) })
              const detailText = blocked
                ? t("steward.announcements.blocker", {
                    error: choice(post.reason ?? "TIMED_OUT"),
                    channel: channelName(post.channel),
                  })
                : post.state === "PENDING"
                  ? t("steward.announcements.waiting-bot")
                  : post.state === "IN_FLIGHT" || post.state === "UNSETTLED"
                    ? t("steward.announcements.waiting-discord")
                    : post.state === "ABSENT" && post.reason
                      ? t("steward.announcements.delivery-error", { error: choice(post.reason) })
                      : undefined
              return (
                <li key={post.id} className="flex flex-col gap-1 px-3 py-2 text-label">
                  <div className="flex min-w-0 flex-wrap items-center gap-2">
                    <span className="font-medium text-foreground">{languageName(post.language)}</span>
                    <span className="text-caption text-muted-foreground">{channelName(post.channel)}</span>
                    <StatusBadge tone={tone}>{statusLabel}</StatusBadge>
                    <span className="flex-1" />
                    <span className="text-caption text-muted-foreground tabular-nums">{dateTime(post.created)}</span>
                    {jumpUrl ? (
                      <a
                        href={jumpUrl}
                        target="_blank"
                        rel="noopener noreferrer"
                        aria-label={t("steward.announcements.open-in-discord-language", {
                          language: languageName(post.language),
                        })}
                        className="inline-flex items-center gap-1 text-caption text-primary-text underline-offset-4 hover:underline"
                      >
                        {t("steward.announcements.open-in-discord")}
                        <ArrowSquareOutIcon aria-hidden className="size-3.5" />
                      </a>
                    ) : null}
                  </div>
                  {detailText ? (
                    <p className={blocked ? "text-caption text-warning" : "text-caption text-muted-foreground"}>
                      {detailText}
                    </p>
                  ) : null}
                </li>
              )
            })}
          </ul>
        </section>
        <EditReceiptsList edits={announcement.edits ?? []} channelName={channelName} />
      </div>
    </article>
  )
}
