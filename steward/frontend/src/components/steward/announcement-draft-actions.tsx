import { CopyIcon, LayoutIcon, TrashIcon } from "@/components/ui/icons"

import type { useSendAnnouncement } from "@/lib/queries"
import { t } from "@/lib/texts"
import { RequestIcon } from "@/components/steward/game-actions"
import { RowActions, type RowAction } from "@/components/steward/row-actions"
import { Hint } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Button } from "@/components/ui/button"

/** The actions of an unsent draft: delete, save as template and duplicate, then discard, save, schedule and send. */
export function DraftActions({
  scheduled,
  refused,
  busy,
  saveBlocked,
  changed,
  canSend,
  canSchedule = canSend,
  canCancelSending = false,
  cancelling = false,
  send,
  onDelete,
  onSaveTemplate,
  onDuplicate,
  onDiscard,
  onSave,
  onSchedule,
  onCancelSchedule,
  onCancelSending,
  onSend,
}: {
  scheduled: boolean
  refused: boolean
  busy: boolean
  saveBlocked: boolean
  changed: boolean
  canSend: boolean
  canSchedule?: boolean
  canCancelSending?: boolean
  cancelling?: boolean
  send: ReturnType<typeof useSendAnnouncement>
  onDelete: () => void
  onSaveTemplate: () => void
  onDuplicate: () => void
  onDiscard: () => void
  onSave: () => void
  onSchedule: () => void
  onCancelSchedule?: () => void
  onCancelSending?: () => void
  onSend: () => void
}) {
  const overflow: RowAction[] = [
    {
      key: "save-template",
      label: t("steward.announcements.save-template"),
      icon: <LayoutIcon aria-hidden />,
      disabled: busy || refused,
      onSelect: onSaveTemplate,
    },
    {
      key: "duplicate",
      label: t("steward.announcements.duplicate"),
      icon: <CopyIcon aria-hidden />,
      disabled: busy,
      onSelect: onDuplicate,
    },
    {
      key: "delete",
      label: t("steward.announcements.delete"),
      icon: <TrashIcon aria-hidden />,
      disabled: busy,
      destructive: true,
      onSelect: onDelete,
    },
  ]
  const scheduleLabel = scheduled ? t("steward.announcements.reschedule") : t("steward.announcements.schedule")
  const scheduleAction = {
    key: "schedule",
    label: scheduleLabel,
    icon: <TERM_ICON.schedule aria-hidden />,
    disabled: refused || busy || !canSchedule,
    onSelect: onSchedule,
  }
  return (
    <>
      <div className="@md:hidden">
        <RowActions
          label={t("steward.service-page.more-actions")}
          triggerVariant="ghost"
          size="sm"
          actions={[...overflow, scheduleAction]}
        />
      </div>
      <div className="hidden items-center gap-1 @md:flex">
        <Hint tip={t("steward.announcements.delete")}>
          <Button
            type="button"
            variant="ghost"
            size="icon"
            aria-label={t("steward.announcements.delete")}
            disabled={busy}
            onClick={onDelete}
          >
            <TrashIcon aria-hidden />
          </Button>
        </Hint>
        <Hint tip={t("steward.announcements.save-template")}>
          <Button
            type="button"
            variant="ghost"
            size="icon"
            aria-label={t("steward.announcements.save-template")}
            disabled={busy || refused}
            onClick={onSaveTemplate}
          >
            <LayoutIcon aria-hidden />
          </Button>
        </Hint>
        <Hint tip={t("steward.announcements.duplicate")}>
          <Button
            type="button"
            variant="ghost"
            size="icon"
            aria-label={t("steward.announcements.duplicate")}
            disabled={busy}
            onClick={onDuplicate}
          >
            <CopyIcon aria-hidden />
          </Button>
        </Hint>
      </div>

      <Button
        type="button"
        variant="ghost"
        size="sm"
        className="max-sm:px-2"
        disabled={!changed || busy}
        onClick={onDiscard}
      >
        {t("steward.document-editor.discard")}
      </Button>
      <Button
        type="button"
        variant="secondary"
        size="sm"
        className="max-sm:px-2"
        disabled={!changed || busy || saveBlocked}
        onClick={onSave}
      >
        {t("steward.document-editor.save")}
      </Button>
      {scheduled && onCancelSchedule ? (
        <Button
          type="button"
          variant="ghost"
          size="sm"
          className="max-sm:px-2"
          disabled={busy}
          onClick={onCancelSchedule}
        >
          {t("steward.announcements.unschedule")}
        </Button>
      ) : null}
      {canCancelSending && onCancelSending ? (
        <Button
          type="button"
          variant="outline"
          size="sm"
          className="max-sm:px-2"
          disabled={busy || cancelling}
          onClick={onCancelSending}
        >
          {t("steward.announcements.cancel-sending")}
        </Button>
      ) : null}
      <Button
        type="button"
        variant="outline"
        size="sm"
        className="hidden @md:inline-flex"
        disabled={scheduleAction.disabled}
        onClick={onSchedule}
      >
        <TERM_ICON.schedule aria-hidden />
        {scheduleLabel}
      </Button>
      <Button
        type="button"
        size="sm"
        className="max-sm:px-2"
        aria-invalid={send.isError || undefined}
        aria-label={t("steward.announcements.send")}
        disabled={refused || busy || !canSend}
        onClick={onSend}
      >
        <RequestIcon request={send} icon={TERM_ICON.announcement} />
        <span className="hidden @md:inline">{t("steward.announcements.send")}</span>
        <span className="@md:hidden">{t("steward.service-page.send")}</span>
      </Button>
    </>
  )
}
