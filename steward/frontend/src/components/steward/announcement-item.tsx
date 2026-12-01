import { ArrowLeftIcon, CopyIcon, LayoutIcon, PencilSimpleIcon, TrashIcon } from "@/components/ui/icons"
import { useState } from "react"
import { toast } from "sonner"

import type { AnnouncementView, Document, DocumentValue, DocumentView } from "@/lib/api"
import { channelsOf, missing, same, viewFor } from "@/lib/announcements"
import { dateTime } from "@/lib/format"
import { languageName } from "@/lib/language-names"
import type { Language } from "@/lib/message-text"
import {
  useCreateAnnouncementTemplate,
  useDeleteAnnouncement,
  useDuplicateAnnouncement,
  useEditSentAnnouncement,
  useGuildChannels,
  useSaveAnnouncement,
  useScheduleAnnouncement,
  useSendAnnouncement,
} from "@/lib/queries"
import { choice, t } from "@/lib/texts"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { DocumentEditor } from "@/components/steward/document-editor"
import { LanguageToggle } from "@/components/steward/document-fields"
import { RequestIcon } from "@/components/steward/game-actions"
import { DocumentPreview } from "@/components/steward/message-editor/document-preview"
import { Failure } from "@/components/steward/query-state"
import { ReferencePicker } from "@/components/steward/reference-picker"
import { Hint, StatusBadge } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogDescription,
  ResponsiveDialogFooter,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
} from "@/components/ui/responsive-dialog"

const CHANNEL = { to: "DISCORD_CHANNEL", optional: true } as const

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
        defaultName={heading}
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
  const [asking, setAsking] = useState(false)
  const [scheduling, setScheduling] = useState(false)
  const [deleting, setDeleting] = useState(false)
  const save = useSaveAnnouncement()
  const remove = useDeleteAnnouncement()
  const send = useSendAnnouncement()
  const schedule = useScheduleAnnouncement()
  const view = viewFor(template, announcement.document)
  const changed = !same(document, announcement.document) || !same(channels, channelsOf(announcement))
  const shown = [...new Set([...languages, ...Object.keys(channels)])]
  const busy = save.isPending || send.isPending || remove.isPending || schedule.isPending || duplicating

  const discard = () => {
    setDocument(announcement.document)
    setChannels(channelsOf(announcement))
  }
  const saved = () => save.mutateAsync({ id: announcement.id, draft: { document, channels } })

  return (
    <>
      <DocumentPreview declaration={view.declaration} game={false} document={document} language={language} />
      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
        {shown.map((tag) => (
          <ChannelField
            key={tag}
            tag={tag}
            channel={channels[tag] ?? ""}
            disabled={busy}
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
      <DocumentEditor
        view={view}
        draft={document}
        language={language}
        languages={languages}
        globals={globals}
        onActiveLanguage={onLanguage}
        onDraft={(next) => (next ? setDocument(next) : discard())}
        renderActions={(refused) => (
          <>
            <Hint tip={t("steward.announcements.delete")}>
              <Button
                type="button"
                variant="ghost"
                size="icon"
                aria-label={t("steward.announcements.delete")}
                disabled={busy}
                onClick={() => setDeleting(true)}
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
                onClick={() => onSaveTemplate(document)}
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
            <span className="ml-auto flex flex-wrap items-center gap-1 md:gap-2">
              <Button type="button" variant="ghost" disabled={!changed || busy} onClick={discard}>
                {t("steward.document-editor.discard")}
              </Button>
              <Button
                type="button"
                variant="secondary"
                disabled={!changed || refused || busy}
                onClick={() => void saved().then(() => toast.success(t("steward.announcements.saved")))}
              >
                {t("steward.document-editor.save")}
              </Button>
              <Button
                type="button"
                variant="outline"
                disabled={refused || busy || Object.keys(channels).length === 0}
                onClick={() => setScheduling(true)}
              >
                <TERM_ICON.schedule aria-hidden />
                {t("steward.announcements.schedule")}
              </Button>
              <Button
                type="button"
                aria-invalid={send.isError || undefined}
                disabled={refused || busy || Object.keys(channels).length === 0}
                onClick={() => setAsking(true)}
              >
                <RequestIcon request={send} icon={TERM_ICON.announcement} />
                <span className="max-sm:hidden">{t("steward.announcements.send")}</span>
                <span className="sm:hidden">{t("steward.announcements.send-short")}</span>
              </Button>
            </span>
          </>
        )}
      />
      {save.error ? <Failure error={save.error} write /> : null}
      {remove.error ? <Failure error={remove.error} write /> : null}
      {schedule.error ? <Failure error={schedule.error} write /> : null}
      {send.error && !asking ? <Failure error={send.error} write /> : null}

      <AskThenAct
        open={asking}
        onOpenChange={setAsking}
        title={t("steward.announcements.ask")}
        description={<Where channels={channels} />}
        action={t("steward.announcements.send-short")}
        acting={t("steward.form.waiting")}
        act={async () => {
          if (changed) await saved()
          await send.mutateAsync(announcement.id)
        }}
      />
      <ScheduleDialog
        open={scheduling}
        onOpenChange={setScheduling}
        current={announcement.scheduledAt}
        pending={schedule.isPending || save.isPending}
        onSchedule={async (scheduledAt) => {
          if (changed) await saved()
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

function ScheduleDialog({
  open,
  onOpenChange,
  current,
  pending,
  onSchedule,
}: {
  open: boolean
  onOpenChange: (open: boolean) => void
  current?: string
  pending: boolean
  onSchedule: (scheduledAt: string | null) => Promise<void>
}) {
  const [value, setValue] = useState(() => toLocalInput(current))

  return (
    <ResponsiveDialog open={open} onOpenChange={onOpenChange}>
      <ResponsiveDialogContent className="sm:max-w-md">
        <ResponsiveDialogHeader>
          <ResponsiveDialogTitle>{t("steward.announcements.schedule-title")}</ResponsiveDialogTitle>
          <ResponsiveDialogDescription className="sr-only">
            {t("steward.announcements.schedule-title")}
          </ResponsiveDialogDescription>
        </ResponsiveDialogHeader>
        <div className="flex flex-col gap-2 py-2">
          <Label htmlFor="announcement-schedule-input">{t("steward.announcements.schedule")}</Label>
          <Input
            id="announcement-schedule-input"
            type="datetime-local"
            value={value}
            onChange={(event) => setValue(event.target.value)}
            disabled={pending}
          />
        </div>
        <ResponsiveDialogFooter className="gap-2">
          {current ? (
            <Button type="button" variant="ghost" disabled={pending} onClick={() => void onSchedule(null)}>
              {t("steward.announcements.unschedule")}
            </Button>
          ) : null}
          <Button
            type="button"
            disabled={pending || value === ""}
            onClick={() => {
              const iso = new Date(value).toISOString()
              void onSchedule(iso)
            }}
          >
            {t("steward.announcements.schedule")}
          </Button>
        </ResponsiveDialogFooter>
      </ResponsiveDialogContent>
    </ResponsiveDialog>
  )
}

function SaveTemplateDialog({
  open,
  onOpenChange,
  defaultName,
  document,
}: {
  open: boolean
  onOpenChange: (open: boolean) => void
  defaultName: string
  document: Document
}) {
  const [name, setName] = useState(defaultName)
  const create = useCreateAnnouncementTemplate()

  const handleSave = () => {
    const trimmed = name.trim()
    if (!trimmed) return
    create.mutate(
      { name: trimmed, document },
      {
        onSuccess: () => {
          toast.success(t("steward.announcements.template-saved"))
          onOpenChange(false)
        },
      },
    )
  }

  return (
    <ResponsiveDialog open={open} onOpenChange={onOpenChange}>
      <ResponsiveDialogContent className="sm:max-w-md">
        <ResponsiveDialogHeader>
          <ResponsiveDialogTitle>{t("steward.announcements.save-template")}</ResponsiveDialogTitle>
          <ResponsiveDialogDescription className="sr-only">
            {t("steward.announcements.save-template")}
          </ResponsiveDialogDescription>
        </ResponsiveDialogHeader>
        <div className="flex flex-col gap-2 py-2">
          <Label htmlFor="announcement-template-name">{t("steward.announcements.template-name")}</Label>
          <Input
            id="announcement-template-name"
            value={name}
            onChange={(event) => setName(event.target.value)}
            disabled={create.isPending}
          />
          {create.error ? <Failure error={create.error} write /> : null}
        </div>
        <ResponsiveDialogFooter>
          <Button type="button" disabled={create.isPending || name.trim() === ""} onClick={handleSave}>
            {t("steward.document-editor.save")}
          </Button>
        </ResponsiveDialogFooter>
      </ResponsiveDialogContent>
    </ResponsiveDialog>
  )
}

function toLocalInput(iso?: string): string {
  const date = iso ? new Date(iso) : new Date(Date.now() + 3_600_000)
  const offset = date.getTimezoneOffset() * 60_000
  return new Date(date.getTime() - offset).toISOString().slice(0, 16)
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
