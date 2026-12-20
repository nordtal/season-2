import { createPortal } from "react-dom"
import { PaperPlaneTiltIcon } from "@/components/ui/icons"
import { useMemo, useState } from "react"

import type { Document, DocumentProblem, DocumentValue, DocumentView } from "@/lib/api"
import { addPart, changePart, lastPath, movePart, type PartPath } from "@/lib/document-edit"
import { languagesOf, revisionOfDocument } from "@/lib/documents"
import { useDraftScope } from "@/lib/draft-scope"
import { DOCUMENTS_FILE } from "@/lib/drafts"
import { ENGLISH, type Language } from "@/lib/message-text"
import { notify } from "@/lib/notify"
import { useDocumentSaving, useDocuments, useGameAction, useSaveDocument } from "@/lib/queries"
import { t } from "@/lib/texts"
import { findFirstTextPath, mergeProblems, type Context } from "@/components/steward/document-fields"
import { AddPart, Parts } from "@/components/steward/document-part-editor"
import { useDocumentValidation } from "@/components/steward/document-validation"
import { DocumentVersions, Outdated, ProblemList } from "@/components/steward/document-versions"
import { RequestIcon } from "@/components/steward/game-actions"
import { Failure } from "@/components/steward/query-state"
import { PinnedRow } from "@/components/steward/settings-view"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"

export { DocumentMarks } from "@/components/steward/document-fields"
export { PartBody } from "@/components/steward/document-part-editor"

/**
 * A document's editor: every part of its structure folded to a line, its texts in all languages side by side and what a
 * save would be refused for. A save is live at once.
 */
export function DocumentEditor({
  view,
  draft,
  onDraft,
  language,
  languages,
  globals: providedGlobals,
  onActiveLanguage,
  externalProblems,
  focusPart,
  versionsTarget,
  hideActions = false,
  onSaved,
  draftRevision,
}: {
  view: DocumentView
  draftRevision?: string
  draft: Document
  onDraft: (draft: Document | undefined, saving?: boolean) => void
  /** The language previewed, which the page holds. */
  language: Language
  /** The languages edited simultaneously. Clamped to English for English-only documents. */
  languages?: readonly Language[]
  /** Global placeholders supplied directly by the caller, avoiding a separate `/api/documents` request. */
  globals?: Record<string, DocumentValue>
  /** Syncs the docked preview language when an admin focuses an EN or DE field. */
  onActiveLanguage?: (language: Language) => void
  /** Structured problems returned by a 400 save refusal, highlighted inline beside live problems. */
  externalProblems?: readonly DocumentProblem[]
  /** Part to expand and focus when jumping from a save-bar error. */
  focusPart?: { path: PartPath; seq: number } | null
  versionsTarget?: HTMLElement | null
  /** Omits the inline action bar and its draft scope when the workspace docks a `DocumentSaveBar` outside the scroll pane. */
  hideActions?: boolean
  /** Clears the draft snapshot that was open when a save, reset or restore began. */
  onSaved?: (snapshot: Document, revision: string | undefined) => void
}) {
  const save = useSaveDocument(view.declaration)
  const saving = useDocumentSaving(view.declaration)
  const validation = useDocumentValidation(view.declaration, draft, language)
  const shown = view.written ?? view.packaged
  const changed = JSON.stringify(draft) !== JSON.stringify(shown)
  const problems = useMemo(
    () => mergeProblems(validation.problems ?? [], externalProblems),
    [validation.problems, externalProblems],
  )
  const refused = problems.some((problem) => problem.error)
  const documentsQuery = useDocuments(providedGlobals === undefined)
  const globals = providedGlobals ?? documentsQuery.data?.globals ?? {}
  const [added, setAdded] = useState<PartPath>()
  const editLanguages = useMemo<readonly Language[]>(() => {
    if (view.declaration.englishOnly) return [ENGLISH]
    const all = languages && languages.length > 0 ? languages : [language]
    return [...new Set([ENGLISH, ...all, ...languagesOf(draft)])]
  }, [view.declaration.englishOnly, languages, language, draft])
  const firstTextPath = useMemo(() => findFirstTextPath(draft.parts), [draft.parts])
  const context: Context = {
    view,
    language,
    editLanguages,
    onActiveLanguage,
    globals,
    problems,
    onPart: (path, change) => onDraft({ parts: changePart(draft.parts, path, change) }, saving),
    onMove: (path, by) => onDraft({ parts: movePart(draft.parts, path, by) }, saving),
    languages: editLanguages,
    onAdd: (path, part) => {
      const parts = addPart(draft.parts, path, part)
      setAdded(lastPath(parts, path))
      onDraft({ parts }, saving)
    },
    added,
    firstTextPath,
    focusPart,
  }
  const name = view.declaration.title
  const sendable = view.game || view.declaration.shape === "MESSAGE" || view.declaration.shape === "PLAIN"
  const sendLabel = view.game ? t("steward.message-editor.show-in-game") : t("steward.message-editor.send-in-discord")
  const send = useGameAction()
  function submit(document: Document | null = draft) {
    save.mutate(
      { document, revision: draftRevision ?? view.revision },
      {
        onSuccess: (saved) => {
          onSaved?.(draft, revisionOfDocument(saved, view.declaration))
          notify.saved(t("steward.document-editor.saved", { document: name }))
        },
      },
    )
  }

  useDraftScope({
    files: [DOCUMENTS_FILE],
    label: name,
    changes: !hideActions && changed ? 1 : 0,
    errors: !hideActions && refused ? problems.filter((problem) => problem.error).map((problem) => problem.text) : [],
    save: () => {
      if (changed && !refused && !save.isPending) submit()
    },
    discard: () => onDraft(undefined),
  })

  const sendPreview = () =>
    send.mutate({
      path: "/api/document-preview",
      body: { declaration: view.declaration, document: draft, language },
    })

  const actionBar = hideActions ? null : (
    <div className="pointer-events-auto flex min-w-0 flex-1 flex-wrap items-center gap-1 rounded-md border border-border bg-card p-1 shadow-sm md:gap-2 md:p-2">
      {sendable ? (
        <Hint tip={sendLabel}>
          <Button
            type="button"
            variant="outline"
            size="icon"
            aria-label={sendLabel}
            aria-invalid={send.isError || undefined}
            disabled={refused || send.isPending}
            onClick={sendPreview}
          >
            <RequestIcon request={send} icon={PaperPlaneTiltIcon} />
          </Button>
        </Hint>
      ) : null}
      <span className="ml-auto flex items-center gap-1 md:gap-2">
        <Button type="button" variant="ghost" disabled={!changed || save.isPending} onClick={() => onDraft(undefined)}>
          {t("steward.document-editor.discard")}
        </Button>
        <Button type="button" disabled={!changed || refused || save.isPending} onClick={() => submit()}>
          {t("steward.document-editor.save")}
        </Button>
      </span>
    </div>
  )

  const body = (
    <>
      {view.outdated ? (
        <Outdated
          view={view}
          language={language}
          busy={save.isPending}
          onResetToPackaged={() => submit(null)}
          onKeepVersion={() => submit()}
        />
      ) : null}
      {/* A problem in no part, or in a part the draft no longer has. */}
      <ProblemList problems={problems.filter((problem) => draft.parts[problem.part[0] ?? -1] === undefined)} />
      <Parts parts={draft.parts} path={[]} context={context} />
      <AddPart parts={draft.parts} path={[]} context={context} />
      {versionsTarget === undefined && !hideActions ? (
        <DocumentVersions view={view} disabled={saving} dirty={changed} onRestore={submit} />
      ) : versionsTarget ? (
        createPortal(
          <DocumentVersions view={view} disabled={saving} dirty={changed} onRestore={submit} />,
          versionsTarget,
        )
      ) : null}
      {save.error ? <Failure error={save.error} write /> : null}
      {send.error ? <Failure error={send.error} write /> : null}
      {actionBar ? <PinnedRow>{actionBar}</PinnedRow> : null}
    </>
  )
  return hideActions ? (
    <div className="flex min-w-0 flex-col gap-3">{body}</div>
  ) : (
    <section aria-label={name} className="flex min-w-0 flex-col gap-3">
      {body}
    </section>
  )
}
