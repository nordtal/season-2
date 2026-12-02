import {
  ArrowSquareOutIcon,
  CopyIcon,
  LayoutIcon,
  PaperPlaneTiltIcon,
  PencilSimpleIcon,
  TrashIcon,
} from "@/components/ui/icons"
import { useState, type ReactNode } from "react"
import { toast } from "sonner"

import type { AnnouncementCreated, AnnouncementView, Document, DocumentValue, DocumentView } from "@/lib/api"
import { notify } from "@/lib/notify"
import {
  announcementDraftKey,
  clearSavedAnnouncementDraft,
  sentAnnouncementDraftKey,
  setAnnouncementDraft,
  setSentAnnouncementDraft,
  useAnnouncementDraft,
  useAnnouncementScope,
  useSentAnnouncementDraft,
} from "@/lib/announcement-drafts"
import { channelsOf, missing, same, titleOf, viewFor } from "@/lib/announcements"
import { dateTime } from "@/lib/format"
import { languageName } from "@/lib/language-names"
import type { Language } from "@/lib/message-text"
import {
  useCreateAnnouncement,
  useDeleteAnnouncement,
  useDuplicateAnnouncement,
  useEditSentAnnouncement,
  useGuildChannels,
  useSaveAnnouncement,
  useScheduleAnnouncement,
  useSendAnnouncement,
} from "@/lib/queries"
import { choice, t } from "@/lib/texts"
import { SaveTemplateDialog, ScheduleDialog } from "@/components/steward/announcement-dialogs"
import { DeliveryPills } from "@/components/steward/announcement-templates"
import { AskThenAct } from "@/components/steward/ask-then-act"
import type { PartPath } from "@/lib/document-edit"
import { DocumentEditor } from "@/components/steward/document-editor"
import { RequestIcon } from "@/components/steward/game-actions"
import { Failure } from "@/components/steward/query-state"
import { ChannelField, ScheduledSourcePart } from "@/components/steward/announcement-channels"
import { RowActions, type RowAction } from "@/components/steward/row-actions"
import { Hint, StatusBadge } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"

/** One announcement: a draft with bilingual editing and scheduling, or a sent one with target links and live Discord edits. */
export function AnnouncementItem({
  announcement,
  template,
  globals,
  guildId,
  languages,
  language,
  onLanguage,
  heading,
  onBack,
  onOpened,
  headerActions,
  focusPart,
}: {
  announcement: AnnouncementView
  template: DocumentView
  globals: Record<string, DocumentValue>
  guildId?: string
  languages: string[]
  language: Language
  onLanguage: (language: Language) => void
  heading: string
  onBack: () => void
  onOpened: (id: number) => void
  headerActions?: ReactNode
  focusPart?: { path: PartPath; seq: number }
}) {
  const [savingTemplate, setSavingTemplate] = useState(false)
  const [templateDoc, setTemplateDoc] = useState<Document>(announcement.document)
  const duplicate = useDuplicateAnnouncement()
  const create = useCreateAnnouncement()
  const draft = useAnnouncementDraft(announcement.id)
  const sentEdit = useSentAnnouncementDraft(announcement.id)
  const working = announcement.sent ? sentEdit : announcement.scheduledAt ? undefined : draft
  const latestEdit = announcement.targets
    .map((target) => target.editedAt)
    .filter((value): value is string => Boolean(value))
    .toSorted()
    .at(-1)

  const onSuccess = (made: AnnouncementCreated) => {
    toast.success(t("steward.announcements.duplicated"))
    onOpened(made.id)
  }
  const handleDuplicate = () => {
    if (working) {
      const channels =
        !announcement.sent && !announcement.scheduledAt && draft ? draft.channels : channelsOf(announcement)
      create.mutate({ document: working.document, channels }, { onSuccess })
    } else {
      duplicate.mutate(announcement.id, { onSuccess })
    }
  }

  return (
    <article aria-label={heading} className="flex h-full min-h-0 min-w-0 flex-1 flex-col bg-background">
      <div className="flex shrink-0 flex-col gap-1.5 border-b border-border px-4 py-2.5">
        <div className="flex min-w-0 items-center gap-2">
          {headerActions}
          <h2 className="min-w-0 flex-1 truncate text-heading font-semibold text-foreground">{heading}</h2>
        </div>
        <div className="flex min-w-0 flex-wrap items-center gap-2">
          {announcement.sent ? (
            <>
              <span className="text-caption text-muted-foreground tabular-nums">
                {t("steward.announcements.sent-at", { time: dateTime(announcement.sent) })}
              </span>
              {latestEdit ? (
                <span className="text-caption text-muted-foreground tabular-nums">
                  {t("steward.announcements.edited-at", { time: dateTime(latestEdit) })}
                </span>
              ) : null}
              <DeliveryPills announcement={announcement} />
            </>
          ) : (
            <>
              <Badge variant="outline">{t("steward.announcements.draft")}</Badge>
              {announcement.scheduledAt ? (
                <StatusBadge tone="idle">
                  {t("steward.announcements.scheduled-at", { time: dateTime(announcement.scheduledAt) })}
                </StatusBadge>
              ) : null}
            </>
          )}
        </div>
      </div>
      {duplicate.error || create.error ? (
        <div className="px-4 pt-3">
          <Failure error={duplicate.error ?? create.error} write />
        </div>
      ) : null}
      {announcement.sent ? (
        <SentItem
          announcement={announcement}
          focusPart={focusPart}
          template={template}
          globals={globals}
          guildId={guildId}
          languages={languages}
          language={language}
          onLanguage={onLanguage}
          duplicating={duplicate.isPending || create.isPending}
          onDuplicate={handleDuplicate}
          onSaveTemplate={(doc) => {
            setTemplateDoc(doc)
            setSavingTemplate(true)
          }}
        />
      ) : (
        <DraftItem
          announcement={announcement}
          focusPart={focusPart}
          template={template}
          globals={globals}
          languages={languages}
          language={language}
          onLanguage={onLanguage}
          duplicating={duplicate.isPending || create.isPending}
          onDuplicate={handleDuplicate}
          onSaveTemplate={(doc) => {
            setTemplateDoc(doc)
            setSavingTemplate(true)
          }}
          onDeleted={onBack}
        />
      )}
      <SaveTemplateDialog
        open={savingTemplate}
        onOpenChange={setSavingTemplate}
        defaultName={titleOf(templateDoc, language) || heading}
        document={templateDoc}
      />
    </article>
  )
}

function DraftItem({
  announcement,
  template,
  globals,
  languages,
  language,
  onLanguage,
  duplicating,
  onDuplicate,
  onSaveTemplate,
  onDeleted,
  focusPart,
}: {
  announcement: AnnouncementView
  template: DocumentView
  globals: Record<string, DocumentValue>
  languages: string[]
  language: Language
  onLanguage: (language: Language) => void
  duplicating: boolean
  onDuplicate: () => void
  onSaveTemplate: (doc: Document) => void
  onDeleted: () => void
  focusPart?: { path: PartPath; seq: number }
}) {
  const workingDraft = useAnnouncementDraft(announcement.id)
  const stored = announcement.scheduledAt ? undefined : workingDraft
  const serverChannels = channelsOf(announcement)
  const document = stored?.document ?? announcement.document
  const channels = stored?.channels ?? serverChannels
  const [asking, setAsking] = useState(false)
  const [scheduling, setScheduling] = useState(false)
  const [deleting, setDeleting] = useState(false)

  const save = useSaveAnnouncement()
  const remove = useDeleteAnnouncement()
  const send = useSendAnnouncement()
  const schedule = useScheduleAnnouncement()
  const view = viewFor(template, announcement.document)
  const scheduled = Boolean(announcement.scheduledAt)
  const changed = !same(document, announcement.document) || !same(channels, serverChannels)
  const shown = [...new Set([...languages, ...Object.keys(channels)])]
  const busy = save.isPending || send.isPending || remove.isPending || schedule.isPending || duplicating
  const canSend = Object.keys(channels).length > 0

  const updateDraft = (nextDocument: Document, nextChannels: Record<string, string>) => {
    if (!save.isPending && same(nextDocument, announcement.document) && same(nextChannels, serverChannels)) {
      setAnnouncementDraft(announcement.id, undefined)
    } else {
      setAnnouncementDraft(announcement.id, {
        document: nextDocument,
        channels: nextChannels,
        revision: stored?.revision ?? announcement.changed,
      })
    }
  }

  const discard = () => setAnnouncementDraft(announcement.id, undefined)
  const saved = async () => {
    const revision = await save.mutateAsync({
      id: announcement.id,
      draft: { document, channels },
      revision: stored?.revision ?? announcement.changed,
    })
    clearSavedAnnouncementDraft(announcementDraftKey(announcement.id), stored)
    return revision
  }
  const saveNow = () => void saved().then(() => notify.saved(t("steward.announcements.saved")))
  useAnnouncementScope(changed && !scheduled, () => !busy && saveNow(), discard)
  const openSchedule = () => {
    schedule.reset()
    setScheduling(true)
  }
  const cancelSchedule = () => {
    void schedule
      .mutateAsync({ id: announcement.id, revision: announcement.changed, schedule: { scheduledAt: undefined } })
      .then(() => toast.success(t("steward.announcements.schedule-cleared")))
      .catch(() => {})
  }

  return (
    <div className="flex min-h-0 flex-1 flex-col">
      <div className="@container min-h-0 flex-1 overflow-y-auto p-4">
        <div className="flex min-w-0 flex-col gap-4">
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            {shown.map((tag) => (
              <ChannelField
                key={tag}
                tag={tag}
                channel={channels[tag] ?? ""}
                disabled={busy || scheduled}
                onChange={(channel) => {
                  const next = { ...channels }
                  if (channel === "") delete next[tag]
                  else next[tag] = channel
                  updateDraft(document, next)
                }}
              />
            ))}
          </div>
          {scheduled ? (
            <div className="flex flex-col gap-2">
              <div className="flex flex-wrap items-center gap-2">
                <DraftActions
                  scheduled
                  refused={false}
                  busy={busy}
                  changed={false}
                  canSend={canSend}
                  send={send}
                  onDelete={() => setDeleting(true)}
                  onSaveTemplate={() => onSaveTemplate(document)}
                  onDuplicate={onDuplicate}
                  onDiscard={discard}
                  onSave={saveNow}
                  onSchedule={openSchedule}
                  onCancelSchedule={cancelSchedule}
                  onSend={() => setAsking(true)}
                />
              </div>
              <p className="text-caption text-muted-foreground">{t("steward.announcements.scheduled-locked")}</p>
              {focusPart ? (
                <ScheduledSourcePart document={announcement.document} path={focusPart.path} language={language} />
              ) : null}
              {announcement.sourceChanged ? (
                <p role="status" className="text-caption text-warning">
                  {t("steward.announcements.delivery-source-changed")}
                </p>
              ) : null}
            </div>
          ) : (
            <DocumentEditor
              view={view}
              draft={document}
              language={language}
              languages={languages}
              globals={globals}
              focusPart={focusPart}
              onActiveLanguage={onLanguage}
              onDraft={(next) => (next ? updateDraft(next, channels) : discard())}
              foldPreviewOnPhone
              renderActions={(refused, preview) => (
                <DraftActions
                  scheduled={false}
                  refused={refused}
                  busy={busy}
                  changed={changed}
                  canSend={canSend}
                  send={send}
                  preview={preview}
                  onDelete={() => setDeleting(true)}
                  onSaveTemplate={() => onSaveTemplate(document)}
                  onDuplicate={onDuplicate}
                  onDiscard={discard}
                  onSave={saveNow}
                  onSchedule={openSchedule}
                  onCancelSchedule={cancelSchedule}
                  onSend={() => setAsking(true)}
                />
              )}
            />
          )}
          {save.error && !scheduling ? <Failure error={save.error} write /> : null}
          {remove.error ? <Failure error={remove.error} write /> : null}
          {schedule.error && !scheduling ? <Failure error={schedule.error} write /> : null}
          {send.error && !asking ? <Failure error={send.error} write /> : null}
        </div>
      </div>

      <AskThenAct
        open={asking}
        onOpenChange={setAsking}
        title={t("steward.announcements.ask")}
        description={<Where channels={channels} />}
        action={t("steward.announcements.send-short")}
        acting={t("steward.form.waiting")}
        act={async () => {
          const revision = changed && !scheduled ? await saved() : announcement.changed
          await send.mutateAsync({ id: announcement.id, revision })
        }}
      />
      <ScheduleDialog
        open={scheduling}
        onOpenChange={(next) => {
          if (!next) schedule.reset()
          setScheduling(next)
        }}
        current={announcement.scheduledAt}
        pending={schedule.isPending || save.isPending}
        error={schedule.error ?? save.error}
        onResetError={() => {
          schedule.reset()
          save.reset()
        }}
        onSchedule={async (scheduledAt) => {
          const revision = changed && !scheduled ? await saved() : announcement.changed
          await schedule.mutateAsync({
            id: announcement.id,
            revision,
            schedule: { scheduledAt: scheduledAt ?? undefined },
          })
          toast.success(
            scheduledAt ? t("steward.announcements.schedule-set") : t("steward.announcements.schedule-cleared"),
          )
          setScheduling(false)
        }}
      />
      <AskThenAct
        open={deleting}
        onOpenChange={setDeleting}
        title={t("steward.announcements.delete")}
        action={t("steward.announcements.delete")}
        destructive
        act={() =>
          remove.mutateAsync(
            { id: announcement.id, revision: announcement.changed },
            {
              onSuccess: () => {
                setAnnouncementDraft(announcement.id, undefined)
                toast.success(t("steward.announcements.deleted"))
                onDeleted()
              },
            },
          )
        }
      />
    </div>
  )
}

function DraftActions({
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

function SentItem({
  announcement,
  template,
  globals,
  guildId,
  languages,
  language,
  onLanguage,
  duplicating,
  onDuplicate,
  onSaveTemplate,
  focusPart,
}: {
  announcement: AnnouncementView
  template: DocumentView
  globals: Record<string, DocumentValue>
  guildId?: string
  languages: string[]
  language: Language
  onLanguage: (language: Language) => void
  duplicating: boolean
  onDuplicate: () => void
  onSaveTemplate: (doc: Document) => void
  focusPart?: { path: PartPath; seq: number }
}) {
  const storedEdit = useSentAnnouncementDraft(announcement.id)
  const [editing, setEditing] = useState(() => storedEdit !== undefined || focusPart !== undefined)
  const document = storedEdit?.document ?? announcement.document
  const edit = useEditSentAnnouncement()
  const send = useSendAnnouncement()
  const guild = useGuildChannels()
  const open = missing(announcement)
  const channels = channelsOf(announcement)
  const view = viewFor(template, announcement.document)
  const changed = !same(document, announcement.document)
  const canEditSent = announcement.targets.some((target) => Boolean(target.discordMessageId))
  const errors = announcement.targets.filter((target) => target.lastError)

  const updateEdit = (next: Document | undefined) => {
    if (!next || (!edit.isPending && same(next, announcement.document))) {
      setSentAnnouncementDraft(announcement.id, undefined)
    } else {
      setSentAnnouncementDraft(announcement.id, {
        document: next,
        revision: storedEdit?.revision ?? announcement.changed,
      })
    }
  }

  const submitEdit = () => {
    edit.mutate(
      { id: announcement.id, draft: { document, channels }, revision: storedEdit?.revision ?? announcement.changed },
      {
        onSuccess: () => {
          if (clearSavedAnnouncementDraft(sentAnnouncementDraftKey(announcement.id), storedEdit)) {
            setEditing(false)
          }
          toast.success(t("steward.announcements.updated-discord"))
        },
      },
    )
  }

  return (
    <div className="@container min-h-0 flex-1 overflow-y-auto p-4">
      <div className="flex min-w-0 flex-col gap-4">
        {announcement.targets.length > 0 ? (
          <section aria-label={t("steward.announcements.channels")} className="flex min-w-0 flex-col gap-2">
            <h3 className="text-label font-medium text-foreground">{t("steward.announcements.channels")}</h3>
            <ul className="flex flex-col divide-y divide-border rounded-md border border-border bg-card">
              {announcement.targets.map((target) => {
                const channelName =
                  guild.data?.entries.find((entry) => entry.id === target.channel)?.name ?? target.channel
                const jumpUrl =
                  guildId && target.discordMessageId
                    ? `https://discord.com/channels/${guildId}/${target.channel}/${target.discordMessageId}`
                    : undefined
                return (
                  <li
                    key={target.language}
                    className="flex min-h-row flex-wrap items-center gap-2 px-3 py-1.5 text-label"
                  >
                    <span className="font-medium text-foreground">{languageName(target.language)}</span>
                    <span className="text-caption text-muted-foreground">#{channelName}</span>
                    <span className="flex-1" />
                    {jumpUrl ? (
                      <a
                        href={jumpUrl}
                        target="_blank"
                        rel="noopener noreferrer"
                        aria-label={`${t("steward.announcements.open-in-discord")} (${languageName(target.language)})`}
                        className="inline-flex items-center gap-1 text-caption text-primary-text underline-offset-4 hover:underline"
                      >
                        {t("steward.announcements.open-in-discord")}
                        <ArrowSquareOutIcon aria-hidden className="size-3.5" />
                      </a>
                    ) : null}
                  </li>
                )
              })}
            </ul>
          </section>
        ) : null}

        {errors.length > 0 ? (
          <ul className="flex flex-col gap-1 rounded-md border border-border p-3 text-caption text-destructive">
            {errors.map((target) => (
              <li key={target.language}>
                {languageName(target.language)}:{" "}
                {target.lastError
                  ? t("steward.announcements.delivery-error", { error: choice(target.lastError) })
                  : null}
              </li>
            ))}
          </ul>
        ) : null}
        {send.error ? <Failure error={send.error} write /> : null}
        {edit.error ? <Failure error={edit.error} write /> : null}
        {editing ? (
          <DocumentEditor
            view={view}
            draft={document}
            language={language}
            languages={languages}
            globals={globals}
            onActiveLanguage={onLanguage}
            focusPart={focusPart}
            onDraft={updateEdit}
            renderActions={(refused) => (
              <span className="ml-auto flex flex-wrap items-center gap-2">
                <Button
                  type="button"
                  variant="ghost"
                  disabled={edit.isPending}
                  onClick={() => {
                    setSentAnnouncementDraft(announcement.id, undefined)
                    setEditing(false)
                  }}
                >
                  {t("steward.document-editor.discard")}
                </Button>
                <Button type="button" disabled={!changed || refused || edit.isPending} onClick={submitEdit}>
                  <RequestIcon request={edit} icon={PencilSimpleIcon} />
                  {t("steward.announcements.update-discord")}
                </Button>
              </span>
            )}
          />
        ) : (
          <div className="flex flex-col items-end gap-2">
            <div className="flex flex-wrap items-center justify-end gap-2">
              <Button type="button" variant="outline" onClick={() => onSaveTemplate(announcement.document)}>
                <LayoutIcon aria-hidden />
                {t("steward.announcements.save-template")}
              </Button>
              <Button type="button" variant="outline" disabled={duplicating} onClick={onDuplicate}>
                <CopyIcon aria-hidden />
                {t("steward.announcements.duplicate")}
              </Button>
              <Button
                type="button"
                variant="secondary"
                disabled={!canEditSent}
                onClick={() => {
                  setEditing(true)
                }}
              >
                <PencilSimpleIcon aria-hidden />
                {t("steward.announcements.edit-sent")}
              </Button>
              {open.length > 0 ? (
                <Button
                  type="button"
                  aria-invalid={send.isError || undefined}
                  disabled={send.isPending}
                  onClick={() => send.mutate({ id: announcement.id, revision: announcement.changed })}
                >
                  <RequestIcon request={send} icon={TERM_ICON.announcement} />
                  {t("steward.announcements.retry", { languages: open.map(languageName).join(", ") })}
                </Button>
              ) : null}
            </div>
            {!canEditSent ? (
              <p className="text-caption text-muted-foreground">{t("steward.announcements.edit-unavailable")}</p>
            ) : null}
          </div>
        )}
      </div>
    </div>
  )
}

/** The channels a send posts in, by their names where the guild's list knows them. */
function Where({ channels }: { channels: Record<string, string> }) {
  const guild = useGuildChannels()
  const named = Object.values(channels).map(
    (id) => `#${guild.data?.entries.find((entry) => entry.id === id)?.name ?? id}`,
  )
  return <>{t("steward.announcements.where", { channels: named.join(", ") })}</>
}

export { DeliveryPills }
