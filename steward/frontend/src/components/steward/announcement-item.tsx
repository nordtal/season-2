import { EditorFooter } from "@/components/steward/save-bar"
import { ArrowSquareOutIcon, CopyIcon, LayoutIcon, PencilSimpleIcon } from "@/components/ui/icons"
import { useRef, useState, type ReactNode } from "react"
import { toast } from "sonner"

import type {
  AnnouncementCreated,
  AnnouncementView,
  Document,
  DocumentProblem,
  DocumentValue,
  DocumentView,
} from "@/lib/api"
import { notify } from "@/lib/notify"
import {
  announcementDraftKey,
  clearSavedAnnouncementDraft,
  sentAnnouncementDraftKey,
  setAnnouncementDraft,
  type StoredAnnouncementDraft,
  setSentAnnouncementDraft,
  updateAnnouncementDraftRevision,
  useAnnouncementDraft,
  useAnnouncementScope,
  useSentAnnouncementDraft,
} from "@/lib/announcement-drafts"
import { channelsOf, closeOnConflict, isConflict, missing, same, titleOf, viewFor } from "@/lib/announcements"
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
import { AnnouncementConflict } from "@/components/steward/announcement-conflict"
import { DraftActions } from "@/components/steward/announcement-draft-actions"
import { SaveTemplateDialog, ScheduleDialog } from "@/components/steward/announcement-dialogs"
import { DeliveryPills, UpdateWhere, Where } from "@/components/steward/announcement-templates"
import { AskThenAct } from "@/components/steward/ask-then-act"
import type { PartPath } from "@/lib/document-edit"
import { firstBlockingProblem, useDocumentValidation } from "@/components/steward/document-validation"
import { DocumentEditor } from "@/components/steward/document-editor"
import { RequestIcon } from "@/components/steward/game-actions"
import { Failure } from "@/components/steward/query-state"
import { ChannelField } from "@/components/steward/announcement-channels"
import { StatusBadge } from "@/components/steward/status"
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
  const [problemFocus, setProblemFocus] = useState<{ path: PartPath; seq: number }>()
  const sequence = useRef(0)
  const titleRef = useRef<HTMLHeadingElement>(null)
  const jumpToProblem = (problem: DocumentProblem) => {
    if (problem.language) onLanguage(problem.language)
    if (problem.part.length === 0) {
      titleRef.current?.scrollIntoView?.({ block: "nearest" })
      titleRef.current?.focus()
    } else {
      setProblemFocus({ path: problem.part, seq: --sequence.current })
    }
  }
  const [savingTemplate, setSavingTemplate] = useState(false)
  const [templateDoc, setTemplateDoc] = useState<Document>(announcement.document)
  const duplicate = useDuplicateAnnouncement()
  const create = useCreateAnnouncement()
  const draft = useAnnouncementDraft(announcement.id)
  const sentEdit = useSentAnnouncementDraft(announcement.id)
  const working = announcement.sent ? sentEdit : draft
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
          <h2
            ref={titleRef}
            tabIndex={-1}
            className="min-w-0 flex-1 truncate text-heading font-semibold text-foreground"
          >
            {heading}
          </h2>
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
          focusPart={problemFocus ?? focusPart}
          onJumpToProblem={jumpToProblem}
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
          focusPart={problemFocus ?? focusPart}
          onJumpToProblem={jumpToProblem}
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

function DeliveryProblem({
  problem,
  onJump,
}: {
  problem: DocumentProblem
  onJump: (problem: DocumentProblem) => void
}) {
  return (
    <button
      type="button"
      onClick={() => onJump(problem)}
      className="min-w-0 break-words rounded-sm text-start text-caption text-destructive underline-offset-4 hover:underline focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
    >
      {problem.text}
    </button>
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
  onJumpToProblem,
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
  onJumpToProblem: (problem: DocumentProblem) => void
}) {
  const stored = useAnnouncementDraft(announcement.id)
  const serverChannels = channelsOf(announcement)
  const document = stored?.document ?? announcement.document
  // A schedule pins its channels, so a local channel change from before the schedule no longer applies.
  const channels = announcement.scheduledAt ? serverChannels : (stored?.channels ?? serverChannels)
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
  const saved = async (revision = stored?.revision ?? announcement.changed, snapshot = stored) => {
    const written = await save.mutateAsync({ id: announcement.id, draft: { document, channels }, revision })
    clearSavedAnnouncementDraft(announcementDraftKey(announcement.id), snapshot)
    return written
  }
  const saveNow = (revision?: string, snapshot?: StoredAnnouncementDraft) =>
    void saved(revision, snapshot).then(
      () => notify.saved(t("steward.announcements.saved")),
      () => {},
    )
  const conflict = isConflict(save.error) || isConflict(schedule.error) || isConflict(send.error)
  const resetWrites = () => {
    save.reset()
    schedule.reset()
    send.reset()
  }
  const reloadSaved = () => {
    discard()
    resetWrites()
  }
  const keepMine = () => {
    resetWrites()
    const mine = { document, channels, revision: announcement.changed }
    setAnnouncementDraft(announcement.id, mine)
    saveNow(announcement.changed, mine)
  }

  const scopeId = useAnnouncementScope(changed, () => !busy && !conflict && saveNow(), discard)
  const validation = useDocumentValidation(view.declaration, document, language)
  const problem = firstBlockingProblem(validation.problems ?? [], language)
  const openSchedule = () => {
    schedule.reset()
    setScheduling(true)
  }
  const cancelSchedule = () => {
    const baseRevision = announcement.changed
    void schedule
      .mutateAsync({ id: announcement.id, revision: baseRevision, schedule: { scheduledAt: undefined } })
      .then((nextRevision) => {
        if (nextRevision) updateAnnouncementDraftRevision(announcement.id, baseRevision, nextRevision)
        toast.success(t("steward.announcements.schedule-cleared"))
      })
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
          {scheduled && announcement.sourceChanged ? (
            <p role="status" className="text-caption text-warning">
              {t("steward.announcements.delivery-source-changed")}
            </p>
          ) : null}
          <DocumentEditor
            view={view}
            draft={document}
            language={language}
            languages={languages}
            globals={globals}
            focusPart={focusPart}
            onActiveLanguage={onLanguage}
            onDraft={(next) => (next ? updateDraft(next, channels) : discard())}
            hideActions
          />
          {conflict ? (
            <AnnouncementConflict
              mine={document}
              saved={announcement.document}
              languages={languages}
              busy={busy}
              onReload={reloadSaved}
              onKeep={keepMine}
            />
          ) : (
            <>
              {save.error && !scheduling ? <Failure error={save.error} write /> : null}
              {schedule.error && !scheduling ? <Failure error={schedule.error} write /> : null}
              {send.error && !asking ? <Failure error={send.error} write /> : null}
            </>
          )}
          {remove.error ? <Failure error={remove.error} write /> : null}
        </div>
      </div>

      <EditorFooter
        scopeId={scopeId}
        status={
          problem ? (
            <DeliveryProblem problem={problem} onJump={onJumpToProblem} />
          ) : scheduled ? (
            <span className="text-caption text-muted-foreground">{t("steward.announcements.scheduled-channels")}</span>
          ) : (
            <span className="text-caption text-muted-foreground">{t("steward.announcements.draft")}</span>
          )
        }
      >
        <DraftActions
          scheduled={scheduled}
          refused={!scheduled && Boolean(problem)}
          busy={busy}
          saveBlocked={conflict}
          changed={changed}
          canSend={canSend}
          send={send}
          onDelete={() => setDeleting(true)}
          onSaveTemplate={() => onSaveTemplate(document)}
          onDuplicate={onDuplicate}
          onDiscard={discard}
          onSave={() => saveNow()}
          onSchedule={openSchedule}
          onCancelSchedule={cancelSchedule}
          onSend={() => setAsking(true)}
        />
      </EditorFooter>

      <AskThenAct
        open={asking}
        onOpenChange={setAsking}
        title={t("steward.announcements.ask")}
        description={<Where channels={channels} />}
        action={t("steward.announcements.send-short")}
        acting={t("steward.form.waiting")}
        act={() =>
          closeOnConflict(
            async () => {
              const revision = changed && !scheduled ? await saved() : announcement.changed
              await send.mutateAsync({ id: announcement.id, revision })
            },
            () => setAsking(false),
          )
        }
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
        onSchedule={(scheduledAt) =>
          closeOnConflict(
            async () => {
              const revision = changed && !scheduled ? await saved() : announcement.changed
              const nextRevision = await schedule.mutateAsync({
                id: announcement.id,
                revision,
                schedule: { scheduledAt: scheduledAt ?? undefined },
              })
              if (nextRevision) updateAnnouncementDraftRevision(announcement.id, revision, nextRevision)
              toast.success(
                scheduledAt ? t("steward.announcements.schedule-set") : t("steward.announcements.schedule-cleared"),
              )
              setScheduling(false)
            },
            () => setScheduling(false),
          )
        }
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
  onJumpToProblem,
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
  onJumpToProblem: (problem: DocumentProblem) => void
}) {
  const storedEdit = useSentAnnouncementDraft(announcement.id)
  const [editing, setEditing] = useState(() => storedEdit !== undefined || focusPart !== undefined)
  const document = storedEdit?.document ?? announcement.document
  const edit = useEditSentAnnouncement()
  const save = useSaveAnnouncement()
  const send = useSendAnnouncement()
  const guild = useGuildChannels()
  const open = missing(announcement)
  const channels = channelsOf(announcement)
  const view = viewFor(template, announcement.document)
  const changed = !same(document, announcement.document)
  const canEditSent = announcement.targets.some((target) => Boolean(target.discordMessageId))
  const errors = announcement.targets.filter((target) => target.lastError)
  const queued = announcement.targets.filter((target) => target.editing).map((target) => languageName(target.language))
  const updating = edit.isPending || queued.length > 0
  const [confirming, setConfirming] = useState(false)
  const editConflict = isConflict(edit.error)
  const saveConflict = isConflict(save.error)
  const conflict = editConflict || saveConflict

  const updateEdit = (next: Document | undefined) => {
    if (!next || (!edit.isPending && !save.isPending && same(next, announcement.document))) {
      setSentAnnouncementDraft(announcement.id, undefined)
    } else {
      setSentAnnouncementDraft(announcement.id, {
        document: next,
        revision: storedEdit?.revision ?? announcement.changed,
      })
    }
  }

  const submitEdit = (revision = storedEdit?.revision ?? announcement.changed, snapshot = storedEdit) =>
    edit.mutateAsync({ id: announcement.id, draft: { document, channels }, revision }).then(() => {
      if (clearSavedAnnouncementDraft(sentAnnouncementDraftKey(announcement.id), snapshot)) {
        setEditing(false)
      }
      toast.success(t("steward.announcements.updated-discord"))
    })
  const saveDraft = (revision = storedEdit?.revision ?? announcement.changed, snapshot = storedEdit) =>
    save
      .mutateAsync({
        id: announcement.id,
        draft: { document, channels },
        revision,
      })
      .then(() => {
        clearSavedAnnouncementDraft(sentAnnouncementDraftKey(announcement.id), snapshot)
        notify.saved(t("steward.announcements.saved"))
      })
      .catch(() => {})
  const reloadSaved = () => {
    setSentAnnouncementDraft(announcement.id, undefined)
    setEditing(false)
    edit.reset()
    save.reset()
  }
  const keepMine = () => {
    const mine = { document, revision: announcement.changed }
    setSentAnnouncementDraft(announcement.id, mine)
    if (editConflict) {
      edit.reset()
      save.reset()
      submitEdit(announcement.changed, mine).catch(() => {})
    } else {
      save.reset()
      void saveDraft(announcement.changed, mine)
    }
  }

  const validation = useDocumentValidation(view.declaration, document, language)
  const problem = firstBlockingProblem(validation.problems ?? [], language)
  const canSave = changed && !problem && !save.isPending && !edit.isPending && !conflict
  const canUpdate =
    canEditSent && (changed || announcement.sourceChanged === true) && !problem && !updating && !conflict
  const scopeId = useAnnouncementScope(
    editing && changed,
    () => {
      if (problem) onJumpToProblem(problem)
      else if (canSave) void saveDraft()
    },
    reloadSaved,
  )

  return (
    <>
      <div className="@container flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto p-4">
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
        {announcement.sourceChanged ? (
          <p role="status" className="text-caption text-warning">
            {t("steward.announcements.posted-source-changed")}
          </p>
        ) : null}
        {queued.length > 0 ? (
          <p role="status" className="text-caption text-muted-foreground">
            {t("steward.announcements.editing", { languages: queued.join(", ") })}
          </p>
        ) : null}
        {conflict ? (
          <AnnouncementConflict
            mine={document}
            saved={announcement.document}
            languages={languages}
            busy={updating || save.isPending}
            onReload={reloadSaved}
            onKeep={keepMine}
          />
        ) : edit.error || save.error ? (
          <Failure error={edit.error ?? save.error} write />
        ) : null}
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
            hideActions
          />
        ) : null}
      </div>
      <EditorFooter
        scopeId={scopeId}
        status={
          editing && problem ? (
            <DeliveryProblem problem={problem} onJump={onJumpToProblem} />
          ) : !canEditSent ? (
            <span className="text-caption text-muted-foreground">{t("steward.announcements.edit-unavailable")}</span>
          ) : null
        }
      >
        {editing ? (
          <>
            <Button
              type="button"
              size="sm"
              variant="ghost"
              disabled={edit.isPending || save.isPending}
              onClick={reloadSaved}
            >
              {t("steward.document-editor.discard")}
            </Button>
            <Button type="button" size="sm" variant="secondary" disabled={!canSave} onClick={() => void saveDraft()}>
              {t("steward.document-editor.save")}
            </Button>
            <Button type="button" size="sm" disabled={!canUpdate} onClick={() => setConfirming(true)}>
              <RequestIcon request={edit} icon={PencilSimpleIcon} />
              {t("steward.announcements.update-discord")}
            </Button>
          </>
        ) : (
          <>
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
          </>
        )}
      </EditorFooter>
      <AskThenAct
        open={confirming}
        onOpenChange={setConfirming}
        title={t("steward.announcements.update-ask")}
        description={<UpdateWhere announcement={announcement} />}
        action={t("steward.announcements.update-discord")}
        acting={t("steward.form.waiting")}
        act={() => {
          setConfirming(false)
          submitEdit().catch(() => {})
        }}
      />
    </>
  )
}

export { DeliveryPills }
