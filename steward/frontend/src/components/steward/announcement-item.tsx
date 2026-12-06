import { EditorFooter } from "@/components/steward/save-bar"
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
  setAnnouncementDraft,
  type StoredAnnouncementDraft,
  updateAnnouncementDraftRevision,
  useAnnouncementDraft,
  useAnnouncementScope,
  useSentAnnouncementDraft,
} from "@/lib/announcement-drafts"
import { channelsOf, closeOnConflict, isConflict, same, titleOf, viewFor } from "@/lib/announcements"
import { dateTime } from "@/lib/format"
import type { Language } from "@/lib/message-text"
import {
  useCancelAnnouncement,
  useCreateAnnouncement,
  useDuplicateAnnouncement,
  useGuildChannels,
  useSaveAnnouncement,
  useScheduleAnnouncement,
  useSendAnnouncement,
} from "@/lib/queries"
import { t } from "@/lib/texts"
import { AnnouncementConflict } from "@/components/steward/announcement-conflict"
import { DraftActions } from "@/components/steward/announcement-draft-actions"
import { RemoveAnnouncementDialog, SaveTemplateDialog, ScheduleDialog } from "@/components/steward/announcement-dialogs"
import {
  DeliveryProblem,
  isChannelLocked,
  SentItem,
  TargetDeliveryNote,
} from "@/components/steward/announcement-sent-item"
import { DeliveryPills, Where } from "@/components/steward/announcement-templates"
import { AskThenAct } from "@/components/steward/ask-then-act"
import type { PartPath } from "@/lib/document-edit"
import { firstBlockingProblem, useDocumentValidation } from "@/components/steward/document-validation"
import { DocumentEditor } from "@/components/steward/document-editor"
import { Failure } from "@/components/steward/query-state"
import { ChannelField } from "@/components/steward/announcement-channels"
import { StatusBadge } from "@/components/steward/status"
import { Badge } from "@/components/ui/badge"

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
  leadingActions,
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
  leadingActions?: ReactNode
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

  const hasBlocked = announcement.targets.some((target) => target.lock === "BLOCKED")
  const hasSending = announcement.targets.some(
    (target) => target.delivery === "SENDING" || (target.lock !== undefined && target.lock !== "UPDATING"),
  )

  return (
    <article aria-label={heading} className="flex h-full min-h-0 min-w-0 flex-1 flex-col bg-background">
      <div className="flex shrink-0 flex-col gap-1.5 border-b border-border px-4 py-2.5">
        <div className="flex min-w-0 items-center gap-2">
          {leadingActions}
          <h2
            ref={titleRef}
            tabIndex={-1}
            className="min-w-0 flex-1 truncate text-heading font-semibold text-foreground"
          >
            {heading}
          </h2>
          {headerActions ? <div className="flex shrink-0 items-center gap-1.5">{headerActions}</div> : null}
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
              {hasBlocked ? (
                <StatusBadge tone="warn">{t("steward.announcements.sending-paused")}</StatusBadge>
              ) : hasSending ? (
                <StatusBadge tone="idle">{t("steward.announcements.sending")}</StatusBadge>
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
  const targetByLanguage = new Map(announcement.targets.map((target) => [target.language, target]))
  const scheduled = Boolean(announcement.scheduledAt)
  const document = stored?.document ?? announcement.document
  // Schedules and active/posted per-language sends pin their channels to the server state.
  const channels = scheduled
    ? serverChannels
    : Object.fromEntries(
        Object.entries({ ...(stored?.channels ?? serverChannels) }).map(([tag, ch]) => [
          tag,
          isChannelLocked(targetByLanguage.get(tag), false) ? (serverChannels[tag] ?? ch) : ch,
        ]),
      )
  for (const target of announcement.targets) {
    if (isChannelLocked(target, scheduled)) channels[target.language] = target.channel
  }
  const [asking, setAsking] = useState(false)
  const [scheduling, setScheduling] = useState(false)
  const [deleting, setDeleting] = useState(false)
  const [cancellingAsk, setCancellingAsk] = useState(false)

  const save = useSaveAnnouncement()
  const cancel = useCancelAnnouncement()
  const send = useSendAnnouncement()
  const schedule = useScheduleAnnouncement()
  const guild = useGuildChannels()
  const view = viewFor(template, announcement.document)
  const changed = !same(document, announcement.document) || !same(channels, serverChannels)
  const shown = [...new Set([...languages, ...Object.keys(channels)])]
  const busy = save.isPending || send.isPending || cancel.isPending || schedule.isPending || duplicating
  const queuedLanguages = announcement.targets
    .filter((target) => target.lock === "QUEUED")
    .map((target) => target.language)
  const hasActiveSend = announcement.targets.some(
    (target) => target.delivery === "SENDING" || target.lock !== undefined,
  )
  const openChannels = Object.fromEntries(
    Object.entries(channels).filter(([tag]) => !isChannelLocked(targetByLanguage.get(tag), false)),
  )
  const canSend = scheduled ? Object.keys(channels).length > 0 : Object.keys(openChannels).length > 0
  const canSchedule = !hasActiveSend && Object.keys(channels).length > 0
  const channelName = (channelId: string) =>
    `#${guild.data?.entries.find((entry) => entry.id === channelId)?.name ?? channelId}`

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
    cancel.reset()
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
            {shown.map((tag) => {
              const target = targetByLanguage.get(tag)
              return (
                <div key={tag} className="flex flex-col gap-1">
                  <ChannelField
                    tag={tag}
                    channel={channels[tag] ?? ""}
                    disabled={busy || isChannelLocked(target, scheduled)}
                    onChange={(channel) => {
                      const next = { ...channels }
                      if (channel === "") delete next[tag]
                      else next[tag] = channel
                      updateDraft(document, next)
                    }}
                  />
                  <TargetDeliveryNote target={target} channelName={channelName} />
                </div>
              )
            })}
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
              {cancel.error && !cancellingAsk ? <Failure error={cancel.error} write /> : null}
            </>
          )}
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
          canSchedule={canSchedule}
          canCancelSending={queuedLanguages.length > 0}
          cancelling={cancel.isPending}
          send={send}
          onDelete={() => setDeleting(true)}
          onSaveTemplate={() => onSaveTemplate(document)}
          onDuplicate={onDuplicate}
          onDiscard={discard}
          onSave={() => saveNow()}
          onSchedule={openSchedule}
          onCancelSchedule={cancelSchedule}
          onCancelSending={() => {
            cancel.reset()
            setCancellingAsk(true)
          }}
          onSend={() => setAsking(true)}
        />
      </EditorFooter>

      <AskThenAct
        open={asking}
        onOpenChange={setAsking}
        title={t("steward.announcements.ask")}
        description={<Where channels={scheduled ? channels : openChannels} />}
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
      <AskThenAct
        open={cancellingAsk}
        onOpenChange={setCancellingAsk}
        title={t("steward.announcements.cancel-sending-ask")}
        action={t("steward.announcements.cancel-sending")}
        cancel={t("steward.announcements.keep-waiting")}
        acting={t("steward.form.waiting")}
        act={() =>
          closeOnConflict(
            async () => {
              await cancel.mutateAsync({
                id: announcement.id,
                revision: announcement.changed,
                languages: queuedLanguages,
              })
              toast.success(t("steward.announcements.sending-cancelled"))
            },
            () => setCancellingAsk(false),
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
      <RemoveAnnouncementDialog
        open={deleting}
        onOpenChange={setDeleting}
        id={announcement.id}
        revision={announcement.changed}
        scheduledAt={announcement.scheduledAt}
        consequences={announcement.removalConsequences}
        onRemoved={() => {
          setAnnouncementDraft(announcement.id, undefined)
          toast.success(t("steward.announcements.deleted"))
          onDeleted()
        }}
      />
    </div>
  )
}

export { DeliveryPills }
