import {
  ArrowLeftIcon,
  CopyIcon,
  LayoutIcon,
  PaperPlaneTiltIcon,
  PencilSimpleIcon,
  TrashIcon,
} from "@/components/ui/icons"
import { useState } from "react"
import { toast } from "sonner"

import type { AnnouncementView, Document, DocumentValue, DocumentView } from "@/lib/api"
import { channelsOf, missing, same, titleOf, viewFor } from "@/lib/announcements"
import { dateTime } from "@/lib/format"
import { languageName } from "@/lib/language-names"
import type { Language } from "@/lib/message-text"
import {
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
import { AskThenAct } from "@/components/steward/ask-then-act"
import { DocumentEditor } from "@/components/steward/document-editor"
import { LanguageToggle } from "@/components/steward/document-fields"
import { RequestIcon } from "@/components/steward/game-actions"
import { DocumentPreview } from "@/components/steward/message-editor/document-preview"
import { Failure } from "@/components/steward/query-state"
import { ReferencePicker } from "@/components/steward/reference-picker"
import { RowActions, type RowAction } from "@/components/steward/row-actions"
import { Hint, StatusBadge } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { Label } from "@/components/ui/label"

const CHANNEL = { to: "DISCORD_TEXT_CHANNEL", optional: true } as const

/** One announcement: a draft with bilingual editing and scheduling, or a sent one that can be edited live on Discord. */
export function AnnouncementItem({
  announcement,
  template,
  globals,
  languages,
  language,
  onLanguage,
  heading,
  onBack,
  onOpened,
}: {
  announcement: AnnouncementView
  template: DocumentView
  globals: Record<string, DocumentValue>
  languages: string[]
  language: Language
  onLanguage: (language: Language) => void
  heading: string
  onBack: () => void
  onOpened: (id: number) => void
}) {
  const [savingTemplate, setSavingTemplate] = useState(false)
  const [templateDoc, setTemplateDoc] = useState<Document>(announcement.document)
  const duplicate = useDuplicateAnnouncement()
  const latestEdit = announcement.targets
    .map((target) => target.editedAt)
    .filter((value): value is string => Boolean(value))
    .toSorted()
    .at(-1)

  const handleDuplicate = () => {
    duplicate.mutate(announcement.id, {
      onSuccess: (made) => {
        toast.success(t("steward.announcements.duplicated"))
        onOpened(made.id)
      },
    })
  }

  return (
    <article aria-label={heading} className="flex min-w-0 flex-col gap-4">
      <div className="flex min-w-0 flex-col gap-1.5">
        <div className="flex min-w-0 items-center gap-2">
          <Hint tip={t("steward.announcements.tab")}>
            <Button
              type="button"
              variant="ghost"
              size="icon"
              aria-label={t("steward.announcements.tab")}
              className="-ml-2 lg:hidden"
              onClick={onBack}
            >
              <ArrowLeftIcon aria-hidden />
            </Button>
          </Hint>
          <h2 className="min-w-0 flex-1 truncate text-heading font-semibold">{heading}</h2>
          <LanguageToggle languages={languages} language={language} onLanguage={onLanguage} />
        </div>
        <div className="flex min-w-0 flex-wrap items-center gap-2">
          {announcement.sent ? (
            <>
              <span className="text-xs text-muted-foreground tabular-nums">
                {t("steward.announcements.sent-at", { time: dateTime(announcement.sent) })}
              </span>
              {latestEdit ? (
                <span className="text-xs text-muted-foreground tabular-nums">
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
      {duplicate.error ? <Failure error={duplicate.error} write /> : null}
      {announcement.sent ? (
        <SentItem
          announcement={announcement}
          template={template}
          globals={globals}
          languages={languages}
          language={language}
          onLanguage={onLanguage}
          duplicating={duplicate.isPending}
          onDuplicate={handleDuplicate}
          onSaveTemplate={(doc) => {
            setTemplateDoc(doc)
            setSavingTemplate(true)
          }}
        />
      ) : (
        <DraftItem
          announcement={announcement}
          template={template}
          globals={globals}
          languages={languages}
          language={language}
          onLanguage={onLanguage}
          duplicating={duplicate.isPending}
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
}) {
  const [document, setDocument] = useState<Document>(announcement.document)
  const [channels, setChannels] = useState<Record<string, string>>(() => channelsOf(announcement))
  const [prevScheduledAt, setPrevScheduledAt] = useState(announcement.scheduledAt)
  const [asking, setAsking] = useState(false)
  const [scheduling, setScheduling] = useState(false)
  const [deleting, setDeleting] = useState(false)
  if (announcement.scheduledAt !== prevScheduledAt) {
    setPrevScheduledAt(announcement.scheduledAt)
    if (announcement.scheduledAt) {
      setDocument(announcement.document)
      setChannels(channelsOf(announcement))
    }
  }
  const save = useSaveAnnouncement()
  const remove = useDeleteAnnouncement()
  const send = useSendAnnouncement()
  const schedule = useScheduleAnnouncement()
  const view = viewFor(template, announcement.document)
  const scheduled = Boolean(announcement.scheduledAt)
  const changed = !same(document, announcement.document) || !same(channels, channelsOf(announcement))
  const shown = [...new Set([...languages, ...Object.keys(channels)])]
  const busy = save.isPending || send.isPending || remove.isPending || schedule.isPending || duplicating
  const canSend = Object.keys(channels).length > 0

  const discard = () => {
    setDocument(announcement.document)
    setChannels(channelsOf(announcement))
  }
  const saved = () => save.mutateAsync({ id: announcement.id, draft: { document, channels } })
  const openSchedule = () => {
    schedule.reset()
    setScheduling(true)
  }
  const cancelSchedule = () => {
    void schedule
      .mutateAsync({ id: announcement.id, schedule: { scheduledAt: undefined } })
      .then(() => toast.success(t("steward.announcements.schedule-cleared")))
      .catch(() => {})
  }

  return (
    <>
      <DocumentPreview declaration={view.declaration} game={false} document={document} language={language} />
      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
        {shown.map((tag) => (
          <ChannelField
            key={tag}
            tag={tag}
            channel={channels[tag] ?? ""}
            disabled={busy || scheduled}
            onChange={(channel) =>
              setChannels((current) => {
                const next = { ...current }
                if (channel === "") delete next[tag]
                else next[tag] = channel
                return next
              })
            }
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
              onSave={() => void saved().then(() => toast.success(t("steward.announcements.saved")))}
              onSchedule={openSchedule}
              onCancelSchedule={cancelSchedule}
              onSend={() => setAsking(true)}
            />
          </div>
          <p className="text-xs text-muted-foreground">{t("steward.announcements.scheduled-locked")}</p>
        </div>
      ) : (
        <DocumentEditor
          view={view}
          draft={document}
          language={language}
          languages={languages}
          globals={globals}
          onActiveLanguage={onLanguage}
          onDraft={(next) => (next ? setDocument(next) : discard())}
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
              onSave={() => void saved().then(() => toast.success(t("steward.announcements.saved")))}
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

      <AskThenAct
        open={asking}
        onOpenChange={setAsking}
        title={t("steward.announcements.ask")}
        description={<Where channels={channels} />}
        action={t("steward.announcements.send-short")}
        acting={t("steward.form.waiting")}
        act={async () => {
          if (changed && !scheduled) await saved()
          await send.mutateAsync(announcement.id)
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
          if (changed && !scheduled) await saved()
          await schedule.mutateAsync({ id: announcement.id, schedule: { scheduledAt: scheduledAt ?? undefined } })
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
          remove.mutateAsync(announcement.id, {
            onSuccess: () => {
              toast.success(t("steward.announcements.deleted"))
              onDeleted()
            },
          })
        }
      />
    </>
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
  languages,
  language,
  onLanguage,
  duplicating,
  onDuplicate,
  onSaveTemplate,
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
}) {
  const [editing, setEditing] = useState(false)
  const [document, setDocument] = useState<Document>(announcement.document)
  const edit = useEditSentAnnouncement()
  const send = useSendAnnouncement()
  const open = missing(announcement)
  const channels = channelsOf(announcement)
  const view = viewFor(template, announcement.document)
  const changed = !same(document, announcement.document)
  const canEditSent = announcement.targets.some((target) => Boolean(target.discordMessageId))
  const errors = announcement.targets.filter((target) => target.lastError)

  const submitEdit = () => {
    edit.mutate(
      { id: announcement.id, draft: { document, channels } },
      {
        onSuccess: () => {
          toast.success(t("steward.announcements.updated-discord"))
          setEditing(false)
        },
      },
    )
  }

  return (
    <>
      <DocumentPreview
        declaration={template.declaration}
        game={false}
        document={editing ? document : announcement.document}
        language={language}
      />
      {errors.length > 0 ? (
        <ul className="flex flex-col gap-1 rounded-md border border-border p-3 text-xs text-destructive">
          {errors.map((target) => (
            <li key={target.language}>
              {languageName(target.language)}:{" "}
              {target.lastError ? t("steward.announcements.delivery-error", { error: choice(target.lastError) }) : null}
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
          onDraft={(next) => (next ? setDocument(next) : setDocument(announcement.document))}
          renderActions={(refused) => (
            <span className="ml-auto flex flex-wrap items-center gap-2">
              <Button
                type="button"
                variant="ghost"
                disabled={edit.isPending}
                onClick={() => {
                  setDocument(announcement.document)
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
                setDocument(announcement.document)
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
                onClick={() => send.mutate(announcement.id)}
              >
                <RequestIcon request={send} icon={TERM_ICON.announcement} />
                {t("steward.announcements.retry", { languages: open.map(languageName).join(", ") })}
              </Button>
            ) : null}
          </div>
          {!canEditSent ? (
            <p className="text-xs text-muted-foreground">{t("steward.announcements.edit-unavailable")}</p>
          ) : null}
        </div>
      )}
    </>
  )
}

function ChannelField({
  tag,
  channel,
  disabled,
  onChange,
}: {
  tag: string
  channel: string
  disabled: boolean
  onChange: (channel: string) => void
}) {
  const id = `announcement-channel-${tag}`
  const label = t("steward.announcements.channel", { language: languageName(tag) })
  return (
    <div className="flex min-w-0 flex-col gap-1.5">
      <Label htmlFor={id}>{label}</Label>
      <ReferencePicker
        id={id}
        label={label}
        reference={CHANNEL}
        values={channel === "" ? [] : [channel]}
        multi={false}
        disabled={disabled}
        typed={null}
        face={
          channel === "" ? (
            <span className="text-muted-foreground">{t("steward.announcements.no-channel")}</span>
          ) : undefined
        }
        onChange={(values) => onChange(values[0] ?? "")}
      />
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

/** One calm dot-plus-word status per language of a sent announcement: posted, posting, or not posted. */
export function DeliveryPills({ announcement, short }: { announcement: AnnouncementView; short?: boolean }) {
  return (
    <ul className="flex shrink-0 flex-wrap gap-2">
      {announcement.targets.map((target) => {
        const name = languageName(target.language)
        const [label, tone] =
          target.delivery === "POSTED"
            ? [t("steward.announcements.posted", { language: name }), "ok" as const]
            : target.delivery === "SENDING" || target.delivery === "UNSENT"
              ? [t("steward.announcements.posting", { language: name }), "idle" as const]
              : [t("steward.announcements.not-posted", { language: name }), "down" as const]
        const tip = target.lastError ? `${label}: ${target.lastError}` : short ? label : undefined
        return (
          <li key={target.language}>
            <Hint tip={tip}>
              <StatusBadge tone={tone}>{short ? target.language.toUpperCase() : label}</StatusBadge>
            </Hint>
          </li>
        )
      })}
    </ul>
  )
}
