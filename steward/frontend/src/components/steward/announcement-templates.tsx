import type { PartPath } from "@/lib/document-edit"
import { PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useMemo, useState } from "react"
import { toast } from "sonner"

import {
  ApiError,
  type AnnouncementDraft,
  type AnnouncementTemplateView,
  type AnnouncementView,
  type Document,
  type DocumentValue,
  type DocumentView,
} from "@/lib/api"
import {
  ANNOUNCEMENTS_FILE,
  clearSavedAnnouncementDraft,
  setTemplateDraft,
  templateDraftKey,
  useTemplateDraft,
} from "@/lib/announcement-drafts"
import { draftFromTemplate, same, TEMPLATE_ID, viewFor } from "@/lib/announcements"
import { notify } from "@/lib/notify"
import { documentOf } from "@/lib/documents"
import { advanceContentDraftRevision, contentDraftRevision, editContentDraft } from "@/lib/content-draft-revisions"
import { clearSavedDraft, DOCUMENTS_FILE, useDraft } from "@/lib/drafts"
import { dateTime } from "@/lib/format"
import { languageName } from "@/lib/language-names"
import type { Language } from "@/lib/message-text"
import {
  useDeleteAnnouncementTemplate,
  useDocumentDrawing,
  useDocumentSaving,
  useGuildChannels,
  useSaveAnnouncementTemplate,
} from "@/lib/queries"
import { choice, t } from "@/lib/texts"
import { useDebounced } from "@/lib/use-debounced"
import { PAUSE_MS } from "@/components/steward/message-editor/document-preview"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { DocumentEditor, DocumentMarks } from "@/components/steward/document-editor"
import { DocumentSaveBar } from "@/components/steward/document-save-bar"
import { Failure } from "@/components/steward/query-state"
import { SaveBar } from "@/components/steward/save-bar"
import { Hint, StatusBadge } from "@/components/steward/status"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"

function isDocumentRecord(value: unknown): value is Record<string, Document> {
  return (
    typeof value === "object" &&
    value !== null &&
    Object.values(value).every((doc) => typeof doc === "object" && doc !== null)
  )
}

/** Returns the unsaved draft of the base `discord/announcement` template, if any. */
export function useBaseTemplateDraft(): Document | undefined {
  return useDraft<Document>(DOCUMENTS_FILE, isDocumentRecord)[TEMPLATE_ID]
}

/** Editor pane for a saved copy-on-create announcement template, wired to `PUT /api/announcement-templates/{id}`. */
export function TemplateItem({
  entry,
  template,
  globals,
  languages,
  language,
  onLanguage,
  defaultChannels,
  creating,
  createError,
  onUseTemplate,
  onDeleted,
  headerActions,
  focusPart,
}: {
  entry: AnnouncementTemplateView
  template: DocumentView
  globals: Record<string, DocumentValue>
  languages: string[]
  language: Language
  onLanguage: (language: Language) => void
  defaultChannels: Record<string, string>
  creating: boolean
  createError: unknown
  onUseTemplate: (draft: AnnouncementDraft) => void
  onDeleted: () => void
  headerActions?: React.ReactNode
  focusPart?: { path: PartPath; seq: number }
}) {
  const stored = useTemplateDraft(entry.id)
  const name = stored?.name ?? entry.name
  const document = stored?.document ?? entry.document
  const [deleting, setDeleting] = useState(false)
  const save = useSaveAnnouncementTemplate()
  const remove = useDeleteAnnouncementTemplate()
  const view = viewFor(template, entry.document)
  const changed = name !== entry.name || !same(document, entry.document)
  const trimmedName = name.trim()
  const busy = save.isPending || remove.isPending || creating

  const updateDraft = (nextName: string, nextDocument: Document) => {
    if (!save.isPending && nextName === entry.name && same(nextDocument, entry.document)) {
      setTemplateDraft(entry.id, undefined)
    } else {
      setTemplateDraft(entry.id, {
        name: nextName,
        document: nextDocument,
        revision: stored?.revision ?? entry.changed,
      })
    }
  }

  const discard = () => setTemplateDraft(entry.id, undefined)

  const submit = () => {
    if (!trimmedName) return
    save.mutate(
      { id: entry.id, draft: { name: trimmedName, document }, revision: stored?.revision ?? entry.changed },
      {
        onSuccess: () => {
          clearSavedAnnouncementDraft(templateDraftKey(entry.id), stored)
          notify.saved(t("steward.announcements.template-saved"))
        },
      },
    )
  }

  return (
    <article aria-label={entry.name} className="flex h-full min-h-0 min-w-0 flex-1 flex-col bg-background">
      <div className="flex shrink-0 flex-col gap-1.5 border-b border-border px-4 py-2.5">
        <div className="flex min-w-0 items-center gap-2">
          {headerActions}
          <h2 className="min-w-0 flex-1 truncate text-heading font-semibold text-foreground">{name || entry.name}</h2>
          <CreateFromTemplateButton
            view={template}
            document={document}
            channels={defaultChannels}
            languages={languages}
            language={language}
            disabled={busy}
            onCreate={onUseTemplate}
          />
          <Button
            type="button"
            variant="ghost"
            size="icon-xs"
            aria-label={t("steward.announcements.delete-template")}
            disabled={busy}
            onClick={() => setDeleting(true)}
          >
            <TrashIcon aria-hidden />
          </Button>
        </div>
        <div className="flex min-w-0 flex-wrap items-center gap-2">
          <Badge variant="outline">{t("steward.announcements.template")}</Badge>
          <span className="text-caption text-muted-foreground tabular-nums">{dateTime(entry.changed)}</span>
        </div>
        {createError ? <Failure error={createError} write /> : null}
      </div>

      <div className="@container min-h-0 flex-1 overflow-y-auto p-4">
        <div className="flex min-w-0 flex-col gap-4">
          <div className="flex min-w-0 flex-col gap-1.5">
            <Label htmlFor="announcement-template-editor-name">{t("steward.announcements.template-name")}</Label>
            <Input
              id="announcement-template-editor-name"
              value={name}
              disabled={busy}
              onChange={(event) => updateDraft(event.target.value, document)}
            />
          </div>
          <DocumentEditor
            view={view}
            draft={document}
            language={language}
            languages={languages}
            globals={globals}
            onActiveLanguage={onLanguage}
            focusPart={focusPart}
            onDraft={(next) => updateDraft(name, next ?? entry.document)}
            hideActions
          />
          {save.error ? <Failure error={save.error} write /> : null}
          {remove.error ? <Failure error={remove.error} write /> : null}
        </div>
      </div>

      <SaveBar
        alwaysVisible
        scope={{ files: [ANNOUNCEMENTS_FILE], label: t("steward.shell.page", { page: "announcements" }) }}
        changes={changed ? 1 : 0}
        saving={save.isPending}
        error={changed && trimmedName === "" ? t("steward.texts.block-name-required") : undefined}
        onDiscard={discard}
        onSave={submit}
        saveLabel={t("steward.document-editor.save")}
        discardLabel={t("steward.document-editor.discard")}
      />

      <AskThenAct
        open={deleting}
        onOpenChange={setDeleting}
        title={t("steward.announcements.delete-template")}
        description={t("steward.announcements.delete-template-ask", { name: entry.name })}
        action={t("steward.announcements.delete-template")}
        destructive
        act={async () => {
          await remove.mutateAsync({ id: entry.id, revision: entry.changed })
          setTemplateDraft(entry.id, undefined)
          toast.success(t("steward.announcements.template-deleted"))
          onDeleted()
        }}
      />
    </article>
  )
}

/** Editor pane for the base `discord/announcement` document surfaced under Announcements instead of Translations. */
export function BaseTemplateItem({
  template,
  globals,
  languages,
  language,
  onLanguage,
  defaultChannels,
  creating,
  createError,
  onUseTemplate,
  headerActions,
  focusPart,
}: {
  template: DocumentView
  globals: Record<string, DocumentValue>
  languages: string[]
  language: Language
  onLanguage: (language: Language) => void
  defaultChannels: Record<string, string>
  creating: boolean
  createError: unknown
  onUseTemplate: (draft: AnnouncementDraft) => void
  headerActions?: React.ReactNode
  focusPart?: { path: PartPath; seq: number }
}) {
  const [versionsTarget, setVersionsTarget] = useState<HTMLDivElement | null>(null)
  const stored = useBaseTemplateDraft()
  const draftRevision = contentDraftRevision(DOCUMENTS_FILE, TEMPLATE_ID)
  const baseDoc = documentOf(template)
  const draft = stored ?? baseDoc
  const saving = useDocumentSaving(template.declaration)

  const setDraft = (next: Document | undefined) => {
    editContentDraft(
      DOCUMENTS_FILE,
      TEMPLATE_ID,
      next && (saving || !same(next, baseDoc)) ? next : undefined,
      template.revision,
    )
  }

  return (
    <article
      aria-label={t("steward.announcements.base-template")}
      className="flex h-full min-h-0 min-w-0 flex-1 flex-col bg-background"
    >
      <div className="flex shrink-0 flex-col gap-1.5 border-b border-border px-4 py-2.5">
        <div className="flex min-w-0 items-center gap-2">
          {headerActions}
          <h2 className="min-w-0 flex-1 truncate text-heading font-semibold text-foreground">
            {t("steward.announcements.base-template")}
          </h2>
          <div ref={setVersionsTarget} className="shrink-0 empty:hidden" />
          <CreateFromTemplateButton
            view={template}
            document={draft}
            channels={defaultChannels}
            languages={languages}
            language={language}
            disabled={creating}
            onCreate={onUseTemplate}
          />
        </div>
        <div className="flex min-w-0 flex-wrap items-center gap-2">
          <span className="text-caption text-muted-foreground">{t("steward.announcements.base-template-note")}</span>
          <DocumentMarks view={template} />
        </div>
        {createError ? <Failure error={createError} write /> : null}
      </div>

      <div className="@container min-h-0 flex-1 overflow-y-auto p-4">
        <DocumentEditor
          view={template}
          draftRevision={draftRevision}
          draft={draft}
          language={language}
          languages={languages}
          globals={globals}
          focusPart={focusPart}
          onActiveLanguage={onLanguage}
          onDraft={setDraft}
          onSaved={clearSavedBaseTemplate}
          versionsTarget={versionsTarget}
          hideActions
        />
      </div>

      <DocumentSaveBar
        view={template}
        draftRevision={draftRevision}
        draft={draft}
        language={language}
        onDraft={setDraft}
        onSaved={clearSavedBaseTemplate}
      />
    </article>
  )
}

function clearSavedBaseTemplate(snapshot: Document, revision: string | undefined) {
  clearSavedDraft(DOCUMENTS_FILE, { [TEMPLATE_ID]: snapshot })
  advanceContentDraftRevision(DOCUMENTS_FILE, TEMPLATE_ID, revision)
}

function CreateFromTemplateButton({
  view,
  document,
  channels,
  languages,
  language,
  disabled,
  onCreate,
}: {
  view: DocumentView
  document: Document
  channels: Record<string, string>
  languages: string[]
  language: Language
  disabled: boolean
  onCreate: (draft: AnnouncementDraft) => void
}) {
  const draft = useMemo(() => draftFromTemplate(document, channels, languages), [document, channels, languages])
  const drawing = useDocumentDrawing(view.declaration, useDebounced(draft.document, PAUSE_MS), language)
  const refused =
    drawing.data?.problems?.some((problem) => problem.error) ||
    (drawing.error instanceof ApiError && drawing.error.status === 422)
  return (
    <Button type="button" variant="outline" size="xs" disabled={disabled || refused} onClick={() => onCreate(draft)}>
      <PlusIcon aria-hidden />
      {t("steward.announcements.use-template")}
    </Button>
  )
}

/** One calm dot-plus-word status per language of a sent announcement: posted, posting, paused, or not posted. */
export function DeliveryPills({ announcement, short }: { announcement: AnnouncementView; short?: boolean }) {
  return (
    <ul className="flex shrink-0 flex-wrap gap-2">
      {announcement.targets.map((target) => {
        const name = languageName(target.language)
        const [label, tone] =
          target.lock === "BLOCKED"
            ? [t("steward.announcements.sending-paused"), "warn" as const]
            : target.editing || target.lock === "UPDATING"
              ? [t("steward.announcements.editing", { languages: name }), "idle" as const]
              : target.delivery === "POSTED"
                ? [t("steward.announcements.posted", { language: name }), "ok" as const]
                : target.delivery === "SENDING" || target.delivery === "UNSENT"
                  ? [t("steward.announcements.posting", { language: name }), "idle" as const]
                  : [t("steward.announcements.not-posted", { language: name }), "down" as const]
        const errorText =
          target.delivery !== "SENDING" && target.lock === undefined && target.lastError
            ? t("steward.announcements.delivery-error", { error: choice(target.lastError) })
            : undefined
        const tip = errorText ? `${label}: ${errorText}` : short ? label : undefined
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

/** The channels a send posts in, by their names where the guild's list knows them. */
export function Where({ channels }: { channels: Record<string, string> }) {
  const guild = useGuildChannels()
  const named = Object.values(channels).map(
    (id) => `#${guild.data?.entries.find((entry) => entry.id === id)?.name ?? id}`,
  )
  return <>{t("steward.announcements.where", { channels: named.join(", ") })}</>
}

/** The language and channel of each posted message a live edit changes, by channel name where the guild's list knows it. */
export function UpdateWhere({ announcement }: { announcement: AnnouncementView }) {
  const guild = useGuildChannels()
  const targets = announcement.targets
    .filter((target) => Boolean(target.discordMessageId))
    .map((target) =>
      t("steward.announcements.update-target", {
        language: languageName(target.language),
        channel: `#${guild.data?.entries.find((entry) => entry.id === target.channel)?.name ?? target.channel}`,
      }),
    )
  return <>{t("steward.announcements.update-where", { targets: targets.join(", ") })}</>
}
