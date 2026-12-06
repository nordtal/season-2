import { EditorFooter } from "@/components/steward/save-bar"
import { ArrowSquareOutIcon, CopyIcon, LayoutIcon, PencilSimpleIcon } from "@/components/ui/icons"
import { useState } from "react"
import { toast } from "sonner"

import type {
  AnnouncementTarget,
  AnnouncementUnresolvedEdit,
  AnnouncementView,
  Document,
  DocumentProblem,
  DocumentValue,
  DocumentView,
  EditTargetExpectation,
} from "@/lib/api"
import { notify } from "@/lib/notify"
import {
  clearSavedAnnouncementDraft,
  sentAnnouncementDraftKey,
  setSentAnnouncementDraft,
  useAnnouncementScope,
  useSentAnnouncementDraft,
} from "@/lib/announcement-drafts"
import { channelsOf, closeOnConflict, isConflict, missing, same, viewFor } from "@/lib/announcements"
import type { PartPath } from "@/lib/document-edit"
import { dateTime } from "@/lib/format"
import { languageName } from "@/lib/language-names"
import type { Language } from "@/lib/message-text"
import {
  useCancelAnnouncement,
  useGuildChannels,
  useInspectAnnouncement,
  useSaveAnnouncement,
  useSendAnnouncement,
} from "@/lib/queries"
import { choice, t } from "@/lib/texts"
import { ChannelField } from "@/components/steward/announcement-channels"
import { AnnouncementConflict } from "@/components/steward/announcement-conflict"
import { UpdateDiscordDialog } from "@/components/steward/announcement-dialogs"
import { EditReceiptsList } from "@/components/steward/announcement-receipt"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { DocumentEditor } from "@/components/steward/document-editor"
import { firstBlockingProblem, useDocumentValidation } from "@/components/steward/document-validation"
import { RequestIcon } from "@/components/steward/game-actions"
import { Failure } from "@/components/steward/query-state"
import { StatusBadge } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Button } from "@/components/ui/button"

/** Clickable validation problem shown in the announcement footer to jump straight to the offending field. */
export function DeliveryProblem({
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

/** Whether a posted language's original Discord message was verified deleted in Discord. */
export function isDeletedTarget(target: AnnouncementTarget): boolean {
  return target.observedState === "DELETED" || target.lastError === "MESSAGE_NOT_FOUND"
}

/** Whether a language's target channel is pinned by a schedule, an active send, or a posted Discord message. */
export function isChannelLocked(target: AnnouncementTarget | undefined, scheduled: boolean): boolean {
  if (scheduled) return true
  if (!target) return false
  return target.delivery === "POSTED" || target.delivery === "SENDING" || target.lock !== undefined
}

/** Per-language delivery state caption shown under a channel picker or inside a target channel row. */
export function TargetDeliveryNote({
  target,
  channelName,
}: {
  target: AnnouncementTarget | undefined
  channelName: (channelId: string) => string
}) {
  if (!target) return null
  if (target.lock === "BLOCKED") {
    return (
      <div className="flex flex-wrap items-center gap-2 text-caption text-warning">
        <StatusBadge tone="warn">{t("steward.announcements.sending-paused")}</StatusBadge>
        <span>
          {t("steward.announcements.blocker", {
            error: choice(target.lastError ?? "TIMED_OUT"),
            channel: channelName(target.reasonChannel ?? target.channel),
          })}
        </span>
      </div>
    )
  }
  if (target.lock === "QUEUED") {
    return (
      <div className="flex flex-wrap items-center gap-2 text-caption text-muted-foreground">
        <StatusBadge tone="idle">{t("steward.announcements.sending")}</StatusBadge>
        <span>{t("steward.announcements.waiting-bot")}</span>
      </div>
    )
  }
  if (target.lock === "POSTING" || target.lock === "CHECKING") {
    return (
      <div className="flex flex-wrap items-center gap-2 text-caption text-muted-foreground">
        <StatusBadge tone="idle">{t("steward.announcements.sending")}</StatusBadge>
        <span>{t("steward.announcements.waiting-discord")}</span>
      </div>
    )
  }
  if (target.delivery === "NOT_POSTED" && target.lastError) {
    return (
      <p className="text-caption text-destructive">
        {t("steward.announcements.delivery-error", { error: choice(target.lastError) })}
      </p>
    )
  }
  return null
}

/** Per-target independently observed Discord state, latest approval and unresolved write details. */
function TargetObservationNote({
  target,
  approvedRevision,
  inspecting,
  onInspect,
}: {
  target: AnnouncementTarget
  approvedRevision?: number
  inspecting: boolean
  onInspect: () => void
}) {
  if (target.delivery !== "POSTED") return null
  if (isDeletedTarget(target)) {
    return (
      <div className="flex flex-wrap items-center gap-2 text-caption text-warning">
        <StatusBadge tone="warn">{t("steward.announcements.deleted-in-discord")}</StatusBadge>
        <span>{t("steward.announcements.deleted-in-discord-note")}</span>
      </div>
    )
  }
  const expectedRevision = target.approvedEditRevision ?? approvedRevision
  const differsFromApproval =
    target.observedState === "PRESENT" &&
    target.observedRevision !== undefined &&
    expectedRevision !== undefined &&
    target.observedRevision !== expectedRevision
  const unknownRevision = target.observedState === "PRESENT" && target.observedRevision === undefined
  const showInspect =
    target.observedState === "UNCERTAIN" ||
    differsFromApproval ||
    unknownRevision ||
    target.unresolvedEditId !== undefined ||
    target.approvedEditRevision !== undefined
  return (
    <div className="flex flex-col gap-1">
      {target.unresolvedEditId !== undefined ? (
        <div className="flex flex-wrap items-center gap-2 text-caption text-muted-foreground">
          <StatusBadge tone={target.unresolvedEditState === "UNSETTLED" ? "warn" : "idle"}>
            {t("steward.announcements.edit-state", { state: choice(target.unresolvedEditState ?? "PENDING") })}
          </StatusBadge>
          {target.unresolvedEditRevision !== undefined ? (
            <span className="tabular-nums">
              {t("steward.announcements.edit-revision", { revision: target.unresolvedEditRevision })}
            </span>
          ) : null}
        </div>
      ) : null}
      {target.observedState === "UNCERTAIN" ? (
        <p className="text-caption text-warning">
          {target.observedAt
            ? t("steward.announcements.observed-uncertain-at", { time: dateTime(target.observedAt) })
            : t("steward.announcements.observed-uncertain")}
        </p>
      ) : target.observedState === "PRESENT" ? (
        <div className="flex flex-wrap items-center gap-2 text-caption text-muted-foreground">
          {target.observedAt ? (
            <span className="tabular-nums">
              {t("steward.announcements.observed-at", { time: dateTime(target.observedAt) })}
            </span>
          ) : null}
          {target.observedDiscordEditedAt ? (
            <span className="tabular-nums">
              {t("steward.announcements.discord-edited-at", { time: dateTime(target.observedDiscordEditedAt) })}
            </span>
          ) : null}
          {target.observedRevision !== undefined ? (
            <span className="tabular-nums">
              {t("steward.announcements.observed-revision", { revision: target.observedRevision })}
            </span>
          ) : (
            <span>{t("steward.announcements.observed-unknown-revision")}</span>
          )}
          {target.approvedEditRevision !== undefined ? (
            <span className="tabular-nums">
              {t("steward.announcements.latest-approved", { revision: target.approvedEditRevision })}
            </span>
          ) : null}
        </div>
      ) : target.approvedEditRevision !== undefined ? (
        <p className="text-caption text-muted-foreground tabular-nums">
          {t("steward.announcements.latest-approved", { revision: target.approvedEditRevision })}
        </p>
      ) : null}
      {differsFromApproval ? (
        <p className="text-caption text-warning">{t("steward.announcements.observed-differs")}</p>
      ) : null}
      {target.readbackRequested ? (
        <p className="text-caption text-muted-foreground">{t("steward.announcements.inspect-requested")}</p>
      ) : showInspect ? (
        <div>
          <Button type="button" size="xs" variant="outline" disabled={inspecting} onClick={onInspect}>
            {t("steward.announcements.inspect-discord")}
          </Button>
        </div>
      ) : null}
    </div>
  )
}

/** Detail body of a sent announcement: target channels, observed vs approved state, live PATCHes and partial retries. */
export function SentItem({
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
  const [channelOverrides, setChannelOverrides] = useState<Record<string, string>>({})
  const [cancellingAsk, setCancellingAsk] = useState(false)
  const document = storedEdit?.document ?? announcement.document
  const save = useSaveAnnouncement()
  const send = useSendAnnouncement()
  const cancel = useCancelAnnouncement()
  const inspect = useInspectAnnouncement()
  const guild = useGuildChannels()
  const open = missing(announcement)
  const serverChannels = channelsOf(announcement)
  const targetByLanguage = new Map(announcement.targets.map((target) => [target.language, target]))
  const channels = { ...serverChannels }
  for (const [tag, ch] of Object.entries(channelOverrides)) {
    if (!isChannelLocked(targetByLanguage.get(tag), false)) {
      if (ch === "") delete channels[tag]
      else channels[tag] = ch
    }
  }
  const view = viewFor(template, announcement.document)
  const documentChanged = !same(document, announcement.document)
  const changed = documentChanged || !same(channels, serverChannels)
  const postedTargets = announcement.targets.filter((target) => Boolean(target.discordMessageId))
  const editablePostedTargets: EditTargetExpectation[] = postedTargets
    .filter((target) => !isDeletedTarget(target))
    .map((target) => ({
      language: target.language,
      channel: target.channel,
      messageId: target.discordMessageId!,
    }))
  const allPostedDeleted = postedTargets.length > 0 && editablePostedTargets.length === 0
  const canEditSent = editablePostedTargets.length > 0
  const anyObservedNeedsUpdate = announcement.targets.some((target) => {
    if (!target.discordMessageId || isDeletedTarget(target)) return false
    if (target.observedState === "UNCERTAIN") return true
    if (target.observedState !== "PRESENT") return false
    if (target.observedRevision === undefined) return true
    const expectedRevision = target.approvedEditRevision ?? announcement.approvedRevision
    return expectedRevision !== undefined && target.observedRevision !== expectedRevision
  })
  const unresolvedEdits: AnnouncementUnresolvedEdit[] = (announcement.edits ?? [])
    .filter((item) => item.state === "PENDING" || item.state === "IN_FLIGHT" || item.state === "UNSETTLED")
    .map((item) => ({
      id: item.id,
      language: item.language,
      channel: item.channel,
      messageId: item.messageId,
      revision: item.revision,
      state: item.state,
      created: item.created,
    }))
  for (const target of announcement.targets) {
    if (
      target.unresolvedEditId !== undefined &&
      target.discordMessageId &&
      !unresolvedEdits.some((item) => item.id === target.unresolvedEditId)
    ) {
      unresolvedEdits.push({
        id: target.unresolvedEditId,
        language: target.language,
        channel: target.channel,
        messageId: target.discordMessageId,
        revision: target.unresolvedEditRevision ?? announcement.approvedRevision ?? 0,
        state: target.unresolvedEditState ?? "PENDING",
        created: announcement.changed,
      })
    }
  }
  const errors = announcement.targets.filter(
    (target) =>
      target.lastError && !isDeletedTarget(target) && target.delivery !== "SENDING" && target.lock === undefined,
  )
  const queued = announcement.targets.filter((target) => target.editing).map((target) => languageName(target.language))
  const queuedSends = announcement.targets.filter((target) => target.lock === "QUEUED").map((target) => target.language)
  const [confirming, setConfirming] = useState(false)
  const conflict = isConflict(save.error)
  const channelName = (channelId: string) =>
    `#${guild.data?.entries.find((entry) => entry.id === channelId)?.name ?? channelId}`

  const updateEdit = (next: Document | undefined) => {
    if (!next || (!save.isPending && same(next, announcement.document))) {
      setSentAnnouncementDraft(announcement.id, undefined)
    } else {
      setSentAnnouncementDraft(announcement.id, {
        document: next,
        revision: storedEdit?.revision ?? announcement.changed,
      })
    }
  }

  const saveDraft = (revision = storedEdit?.revision ?? announcement.changed, snapshot = storedEdit) =>
    save
      .mutateAsync({
        id: announcement.id,
        draft: { document, channels },
        revision,
      })
      .then(() => {
        clearSavedAnnouncementDraft(sentAnnouncementDraftKey(announcement.id), snapshot)
        setChannelOverrides({})
        notify.saved(t("steward.announcements.saved"))
      })
      .catch(() => {})
  const reloadSaved = () => {
    setSentAnnouncementDraft(announcement.id, undefined)
    setChannelOverrides({})
    setEditing(false)
    save.reset()
    cancel.reset()
  }
  const keepMine = () => {
    const mine = { document, revision: announcement.changed }
    setSentAnnouncementDraft(announcement.id, mine)
    save.reset()
    void saveDraft(announcement.changed, mine)
  }

  const validation = useDocumentValidation(view.declaration, document, language)
  const problem = firstBlockingProblem(validation.problems ?? [], language)
  const canSave = changed && !problem && !save.isPending && !conflict
  const canUpdate =
    canEditSent &&
    (documentChanged || announcement.sourceChanged === true || anyObservedNeedsUpdate) &&
    !problem &&
    !conflict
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
                const deleted = isDeletedTarget(target)
                const jumpUrl =
                  !deleted && guildId && target.discordMessageId
                    ? `https://discord.com/channels/${guildId}/${target.channel}/${target.discordMessageId}`
                    : undefined
                return (
                  <li key={target.language} className="flex flex-col gap-1 px-3 py-1.5 text-label">
                    <div className="flex min-h-row flex-wrap items-center gap-2">
                      <span className="font-medium text-foreground">{languageName(target.language)}</span>
                      <span className="text-caption text-muted-foreground">
                        #{channelName(target.channel).slice(1)}
                      </span>
                      <span className="flex-1" />
                      {jumpUrl ? (
                        <a
                          href={jumpUrl}
                          target="_blank"
                          rel="noopener noreferrer"
                          aria-label={t("steward.announcements.open-in-discord-language", {
                            language: languageName(target.language),
                          })}
                          className="inline-flex items-center gap-1 text-caption text-primary-text underline-offset-4 hover:underline"
                        >
                          {t("steward.announcements.open-in-discord")}
                          <ArrowSquareOutIcon aria-hidden className="size-3.5" />
                        </a>
                      ) : null}
                    </div>
                    {target.lock && target.lock !== "UPDATING" ? (
                      <TargetDeliveryNote target={target} channelName={channelName} />
                    ) : null}
                    <TargetObservationNote
                      target={target}
                      approvedRevision={announcement.approvedRevision}
                      inspecting={inspect.isPending}
                      onInspect={() => inspect.mutate({ id: announcement.id, languages: [target.language] })}
                    />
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
        {inspect.error ? <Failure error={inspect.error} write /> : null}
        {cancel.error && !cancellingAsk ? <Failure error={cancel.error} write /> : null}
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
            busy={save.isPending}
            onReload={reloadSaved}
            onKeep={keepMine}
          />
        ) : save.error ? (
          <Failure error={save.error} write />
        ) : null}
        {editing ? (
          <>
            {open.length > 0 ? (
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                {open.map((tag) => (
                  <ChannelField
                    key={tag}
                    tag={tag}
                    channel={channels[tag] ?? ""}
                    disabled={save.isPending}
                    onChange={(channel) => setChannelOverrides((current) => ({ ...current, [tag]: channel }))}
                  />
                ))}
              </div>
            ) : null}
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
          </>
        ) : null}
        <EditReceiptsList edits={announcement.edits ?? []} channelName={channelName} />
      </div>
      <EditorFooter
        scopeId={scopeId}
        status={
          editing && problem ? (
            <DeliveryProblem problem={problem} onJump={onJumpToProblem} />
          ) : allPostedDeleted ? (
            <span className="text-caption text-warning">
              {t("steward.announcements.deleted-in-discord-update-blocked")}
            </span>
          ) : !canEditSent ? (
            <span className="text-caption text-muted-foreground">{t("steward.announcements.edit-unavailable")}</span>
          ) : null
        }
      >
        {editing ? (
          <>
            <Button type="button" size="sm" variant="ghost" disabled={save.isPending} onClick={reloadSaved}>
              {t("steward.document-editor.discard")}
            </Button>
            <Button type="button" size="sm" variant="secondary" disabled={!canSave} onClick={() => void saveDraft()}>
              {t("steward.document-editor.save")}
            </Button>
            <Button type="button" size="sm" disabled={!canUpdate} onClick={() => setConfirming(true)}>
              <PencilSimpleIcon aria-hidden />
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
            {queuedSends.length > 0 ? (
              <Button
                type="button"
                variant="outline"
                disabled={cancel.isPending}
                onClick={() => {
                  cancel.reset()
                  setCancellingAsk(true)
                }}
              >
                {t("steward.announcements.cancel-sending")}
              </Button>
            ) : null}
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
                languages: queuedSends,
              })
              toast.success(t("steward.announcements.sending-cancelled"))
            },
            () => setCancellingAsk(false),
          )
        }
      />
      <UpdateDiscordDialog
        open={confirming}
        onOpenChange={setConfirming}
        id={announcement.id}
        revision={storedEdit?.revision ?? announcement.changed}
        document={document}
        channels={channels}
        targets={editablePostedTargets}
        unresolvedEdits={unresolvedEdits}
        onAccepted={() => {
          if (clearSavedAnnouncementDraft(sentAnnouncementDraftKey(announcement.id), storedEdit)) {
            setEditing(false)
          }
          setChannelOverrides({})
        }}
      />
    </>
  )
}
