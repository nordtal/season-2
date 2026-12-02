import { PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useState } from "react"
import { toast } from "sonner"

import type { AnnouncementTemplateView, AnnouncementView, Document, DocumentValue, DocumentView } from "@/lib/api"
import { setTemplateDraft, useTemplateDraft } from "@/lib/announcement-drafts"
import { same, TEMPLATE, viewFor } from "@/lib/announcements"
import { documentOf } from "@/lib/documents"
import { setDraftValue, useDraft } from "@/lib/drafts"
import { dateTime } from "@/lib/format"
import { languageName } from "@/lib/language-names"
import type { Language } from "@/lib/message-text"
import { useDeleteAnnouncementTemplate, useSaveAnnouncementTemplate } from "@/lib/queries"
import { t } from "@/lib/texts"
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

const DOCUMENTS_FILE = "documents"
const BASE_DOCUMENT_ID = `${TEMPLATE.namespace}/${TEMPLATE.name}`

function isDocumentRecord(value: unknown): value is Record<string, Document> {
  return (
    typeof value === "object" &&
    value !== null &&
    Object.values(value).every((doc) => typeof doc === "object" && doc !== null)
  )
}

/** Returns the unsaved draft of the base `discord/announcement` template, if any. */
export function useBaseTemplateDraft(): Document | undefined {
  return useDraft<Document>(DOCUMENTS_FILE, isDocumentRecord)[BASE_DOCUMENT_ID]
}

/** Editor pane for a saved copy-on-create announcement template, wired to `PUT /api/announcement-templates/{id}`. */
export function TemplateItem({
  entry,
  template,
  globals,
  languages,
  language,
  onLanguage,
  creating,
  onUseTemplate,
  onDeleted,
  headerActions,
}: {
  entry: AnnouncementTemplateView
  template: DocumentView
  globals: Record<string, DocumentValue>
  languages: string[]
  language: Language
  onLanguage: (language: Language) => void
  creating: boolean
  onUseTemplate: (document: Document) => void
  onDeleted: () => void
  headerActions?: React.ReactNode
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
    if (nextName === entry.name && same(nextDocument, entry.document)) {
      setTemplateDraft(entry.id, undefined)
    } else {
      setTemplateDraft(entry.id, { name: nextName, document: nextDocument })
    }
  }

  const discard = () => setTemplateDraft(entry.id, undefined)

  const submit = () => {
    if (!trimmedName) return
    save.mutate(
      { id: entry.id, draft: { name: trimmedName, document } },
      {
        onSuccess: () => {
          setTemplateDraft(entry.id, undefined)
          toast.success(t("steward.announcements.template-saved"))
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
          <Button type="button" variant="outline" size="xs" disabled={busy} onClick={() => onUseTemplate(document)}>
            <PlusIcon aria-hidden />
            {t("steward.announcements.use-template")}
          </Button>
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
            onDraft={(next) => updateDraft(name, next ?? entry.document)}
            hideActions
          />
          {save.error ? <Failure error={save.error} write /> : null}
          {remove.error ? <Failure error={remove.error} write /> : null}
        </div>
      </div>

      <SaveBar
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
          await remove.mutateAsync(entry.id)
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
  creating,
  onUseTemplate,
  headerActions,
}: {
  template: DocumentView
  globals: Record<string, DocumentValue>
  languages: string[]
  language: Language
  onLanguage: (language: Language) => void
  creating: boolean
  onUseTemplate: (document: Document) => void
  headerActions?: React.ReactNode
}) {
  const stored = useBaseTemplateDraft()
  const baseDoc = documentOf(template)
  const draft = stored ?? baseDoc

  const setDraft = (next: Document | undefined) => {
    setDraftValue(
      DOCUMENTS_FILE,
      BASE_DOCUMENT_ID,
      next && JSON.stringify(next) !== JSON.stringify(baseDoc) ? next : undefined,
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
            {template.declaration.title}
          </h2>
          <Button type="button" variant="outline" size="xs" disabled={creating} onClick={() => onUseTemplate(draft)}>
            <PlusIcon aria-hidden />
            {t("steward.announcements.use-template")}
          </Button>
        </div>
        <div className="flex min-w-0 flex-wrap items-center gap-2">
          <Badge variant="outline">{t("steward.announcements.base-template")}</Badge>
          <DocumentMarks view={template} />
        </div>
      </div>

      <div className="@container min-h-0 flex-1 overflow-y-auto p-4">
        <DocumentEditor
          view={template}
          draft={draft}
          language={language}
          languages={languages}
          globals={globals}
          onActiveLanguage={onLanguage}
          onDraft={setDraft}
          hideActions
        />
      </div>

      <DocumentSaveBar
        view={template}
        draft={draft}
        language={language}
        onDraft={setDraft}
        onSaved={() => setDraftValue(DOCUMENTS_FILE, BASE_DOCUMENT_ID, undefined)}
      />
    </article>
  )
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
