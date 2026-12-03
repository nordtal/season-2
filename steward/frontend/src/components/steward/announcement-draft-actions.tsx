import { CopyIcon, LayoutIcon, PaperPlaneTiltIcon, TrashIcon } from "@/components/ui/icons"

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
  changed,
  canSend,
  send,
  preview,
  onDelete,
  onSaveTemplate,
  onDuplicate,
  onDiscard,
  onSave,
  onSchedule,
  onCancelSchedule,
  onSend,
}: {
  scheduled: boolean
  refused: boolean
  busy: boolean
  changed: boolean
  canSend: boolean
  send: ReturnType<typeof useSendAnnouncement>
  preview?: { label: string; disabled: boolean; onSend: () => void }
  onDelete: () => void
  onSaveTemplate: () => void
  onDuplicate: () => void
  onDiscard: () => void
  onSave: () => void
  onSchedule: () => void
  onCancelSchedule?: () => void
  onSend: () => void
}) {
  const overflow: RowAction[] = [
    ...(preview
      ? [
          {
            key: "preview",
            label: preview.label,
            icon: <PaperPlaneTiltIcon aria-hidden />,
            disabled: preview.disabled,
            onSelect: preview.onSend,
          },
        ]
      : []),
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
  return (
    <>
      <div className="sm:hidden">
        <RowActions
          label={t("steward.service-page.more-actions")}
          triggerVariant="ghost"
          size="sm"
          actions={overflow}
        />
      </div>
      <div className="flex items-center gap-1 max-sm:hidden md:gap-2">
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
      <span className="ml-auto flex items-center gap-1 max-sm:flex-nowrap sm:flex-wrap md:gap-2">
        {!scheduled ? (
          <>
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
              disabled={!changed || refused || busy}
              onClick={onSave}
            >
              {t("steward.document-editor.save")}
            </Button>
          </>
        ) : null}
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
        <Button
          type="button"
          variant="outline"
          size="sm"
          className="max-sm:px-2"
          disabled={refused || busy || !canSend}
          onClick={onSchedule}
        >
          <TERM_ICON.schedule aria-hidden className="max-sm:hidden" />
          {scheduled ? t("steward.announcements.reschedule") : t("steward.announcements.schedule")}
        </Button>
        <Button
          type="button"
          size="sm"
          className="max-sm:px-2"
          aria-invalid={send.isError || undefined}
          disabled={refused || busy || !canSend}
          onClick={onSend}
        >
          <RequestIcon request={send} icon={TERM_ICON.announcement} />
          <span className="max-sm:hidden">{t("steward.announcements.send")}</span>
          <span className="sm:hidden">{t("steward.service-page.send")}</span>
        </Button>
      </span>
    </>
  )
}
