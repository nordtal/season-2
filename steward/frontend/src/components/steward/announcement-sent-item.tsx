import { EditorFooter } from "@/components/steward/save-bar"
import { ArrowSquareOutIcon, CopyIcon, LayoutIcon, PencilSimpleIcon } from "@/components/ui/icons"
import { useState } from "react"
import { toast } from "sonner"

import type {
  AnnouncementTarget,
  AnnouncementView,
  Document,
  DocumentProblem,
  DocumentValue,
  DocumentView,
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
import { languageName } from "@/lib/language-names"
import type { Language } from "@/lib/message-text"
import {
  useCancelAnnouncement,
  useEditSentAnnouncement,
  useGuildChannels,
  useSaveAnnouncement,
  useSendAnnouncement,
} from "@/lib/queries"
import { choice, t } from "@/lib/texts"
import { ChannelField } from "@/components/steward/announcement-channels"
import { AnnouncementConflict } from "@/components/steward/announcement-conflict"
import { UpdateWhere } from "@/components/steward/announcement-templates"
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

/** Detail body of a sent announcement: target channels, delivery state, live Discord edits and partial retries. */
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
  const edit = useEditSentAnnouncement()
  const save = useSaveAnnouncement()
  const send = useSendAnnouncement()
  const cancel = useCancelAnnouncement()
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
  const canEditSent = announcement.targets.some((target) => Boolean(target.discordMessageId))
  const errors = announcement.targets.filter(
    (target) => target.lastError && target.delivery !== "SENDING" && target.lock === undefined,
  )
  const queued = announcement.targets.filter((target) => target.editing).map((target) => languageName(target.language))
  const queuedSends = announcement.targets.filter((target) => target.lock === "QUEUED").map((target) => target.language)
  const updating = edit.isPending || queued.length > 0
  const [confirming, setConfirming] = useState(false)
  const editConflict = isConflict(edit.error)
  const saveConflict = isConflict(save.error)
  const conflict = editConflict || saveConflict
  const channelName = (channelId: string) =>
    `#${guild.data?.entries.find((entry) => entry.id === channelId)?.name ?? channelId}`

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
      setChannelOverrides({})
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
        setChannelOverrides({})
        notify.saved(t("steward.announcements.saved"))
      })
      .catch(() => {})
  const reloadSaved = () => {
    setSentAnnouncementDraft(announcement.id, undefined)
    setChannelOverrides({})
    setEditing(false)
    edit.reset()
    save.reset()
    cancel.reset()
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
    canEditSent && (documentChanged || announcement.sourceChanged === true) && !problem && !updating && !conflict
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
                const jumpUrl =
                  guildId && target.discordMessageId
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
                    {target.lock ? <TargetDeliveryNote target={target} channelName={channelName} /> : null}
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
            busy={updating || save.isPending}
            onReload={reloadSaved}
            onKeep={keepMine}
          />
        ) : edit.error || save.error ? (
          <Failure error={edit.error ?? save.error} write />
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
                    disabled={save.isPending || edit.isPending}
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
