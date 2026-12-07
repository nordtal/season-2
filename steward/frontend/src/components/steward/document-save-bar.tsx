import { revisionOfDocument } from "@/lib/documents"
import { PaperPlaneTiltIcon } from "@/components/ui/icons"
import { useCallback, useEffect, useMemo, useRef, useState, type RefObject } from "react"
import { toast } from "sonner"

import {
  ApiError,
  errorMessage,
  type CommandRun,
  type Document,
  type DocumentItem,
  type DocumentPart,
  type DocumentProblem,
  type DocumentView,
  type PreviewTested,
} from "@/lib/api"
import { same } from "@/lib/announcements"
import { dateTime } from "@/lib/format"
import { languageName } from "@/lib/language-names"
import { notify } from "@/lib/notify"
import type { Language } from "@/lib/message-text"
import { useDocumentSaving, useGameAction, useSaveDocument } from "@/lib/queries"
import { DOCUMENTS_FILE } from "@/lib/drafts"
import { t } from "@/lib/texts"
import { RequestIcon } from "@/components/steward/game-actions"
import { ShortcutKeys } from "@/components/steward/kbd"
import { firstBlockingProblem, useDocumentValidation } from "@/components/steward/document-validation"
import { SaveBar } from "@/components/steward/save-bar"
import { Hint } from "@/components/steward/status"

import { Button } from "@/components/ui/button"

/** Saves the open document if dirty and valid, calling `onDone` on completion; returns false when blocked. */
export type DocumentSaveHandle = (onDone?: () => void) => boolean

/** Extracts structured `DocumentProblem[]` from a 400 save refusal body, if present. */
function problemsFromError(error: unknown): DocumentProblem[] {
  if (!(error instanceof ApiError) || !error.body || !Array.isArray(error.body.problems)) return []
  const out: DocumentProblem[] = []
  for (const item of error.body.problems) {
    if (
      typeof item === "object" &&
      item !== null &&
      "error" in item &&
      "text" in item &&
      "part" in item &&
      typeof item.error === "boolean" &&
      typeof item.text === "string" &&
      Array.isArray(item.part) &&
      item.part.every((index: unknown) => typeof index === "number")
    ) {
      out.push({
        error: item.error,
        text: item.text,
        part: item.part,
        language: "language" in item && typeof item.language === "string" ? item.language : undefined,
      })
    }
  }
  return out
}

/** Projects a document onto the fields that affect one language so other-language edits stay invisible. */
function languageSnapshot(document: Document, language: string): unknown {
  const itemOf = (item: DocumentItem | undefined) =>
    item
      ? {
          ...item,
          label: item.label?.[language],
          placeholder: item.placeholder?.[language],
          option: item.option?.[language],
        }
      : undefined
  const partOf = (part: DocumentPart): unknown => ({
    ...part,
    lines: part.lines?.map((line) => ({ ...line, text: line.text[language] })),
    button: itemOf(part.button),
    items: part.items?.map(itemOf),
    parts: part.parts?.map(partOf),
  })
  return document.parts.map(partOf)
}

function previewTestedOf(run: CommandRun): PreviewTested | undefined {
  const answer = run.answer
  if (!answer || typeof answer.language !== "string") return undefined
  return {
    language: answer.language,
    revision: typeof answer.revision === "string" ? answer.revision : undefined,
    approval: typeof answer.approval === "number" ? answer.approval : undefined,
  }
}

/** Header action that sends the open document draft to the admin in game or Discord. */
export function DocumentSendButton({
  view,
  draft,
  language,
  send,
  request,
  frozen,
}: {
  view: DocumentView
  draft: Document
  language: Language
  send: ReturnType<typeof useGameAction>
  /** Where the test goes instead of the draft preview route, such as an announcement's own test. */
  request?: { path: string; body: unknown }
  /** Skips live-document validation when the request sends an already approved payload. */
  frozen?: boolean
}) {
  const latest = useRef({ draft, language, path: request?.path })
  useEffect(() => {
    latest.current = { draft, language, path: request?.path }
  })
  const validation = useDocumentValidation(view.declaration, draft, language, !frozen)
  const refused = validation.problems?.some((problem) => problem.error)
  const sendable = view.game || view.declaration.shape === "MESSAGE" || view.declaration.shape === "PLAIN"
  const sendLabel = view.game ? t("steward.message-editor.show-in-game") : t("steward.message-editor.send-in-discord")
  if (!sendable) return null
  return (
    <Hint tip={sendLabel}>
      <Button
        type="button"
        variant="outline"
        size="icon-xs"
        aria-label={sendLabel}
        aria-invalid={send.isError || undefined}
        disabled={validation.checking || validation.failed || refused || send.isPending}
        onClick={() => {
          const startedSnapshot = languageSnapshot(draft, language)
          const startedPath = request?.path
          send.mutate(
            request ?? {
              path: "/api/document-preview",
              body: { declaration: view.declaration, document: draft, language },
            },
            {
              onSuccess: (run) => {
                const tested = previewTestedOf(run)
                if (!tested) return
                const title =
                  tested.approval !== undefined
                    ? t("steward.announcements.test-sent-approved", { approval: tested.approval })
                    : tested.revision !== undefined
                      ? t("steward.announcements.test-sent-saved", { time: dateTime(tested.revision) })
                      : t("steward.announcements.test-sent-unsaved")
                const editedSameLanguage =
                  latest.current.path === startedPath &&
                  !same(startedSnapshot, languageSnapshot(latest.current.draft, tested.language))
                const description = editedSameLanguage
                  ? t("steward.announcements.test-edited-since", { language: languageName(tested.language) })
                  : undefined
                notify.saved(title, description)
              },
              onError: (error) => {
                toast.error(error instanceof Error ? error.message : String(error))
              },
            },
          )
        }}
      >
        <RequestIcon request={send} icon={PaperPlaneTiltIcon} />
      </Button>
    </Hint>
  )
}

/** The `SaveBar` of a document in the Translations workspace, docked below the scroll area. */
export function DocumentSaveBar({
  view,
  draft,
  language,
  onDraft,
  onSaved,
  onSaveAndNext,
  onSaveProblems,
  onJumpToProblem,
  saveHandleRef,
  draftRevision,
}: {
  view: DocumentView
  draftRevision?: string
  draft: Document
  language: Language
  onDraft: (draft: Document | undefined) => void
  onSaved?: (sent: Document, revision: string | undefined) => void
  onSaveAndNext?: () => void
  onSaveProblems?: (problems: readonly DocumentProblem[]) => void
  onJumpToProblem?: (problem: DocumentProblem) => void
  saveHandleRef?: RefObject<DocumentSaveHandle | null>
}) {
  const save = useSaveDocument(view.declaration)
  const saving = useDocumentSaving(view.declaration)
  const validation = useDocumentValidation(view.declaration, draft, language)
  const shown = view.written ?? view.packaged
  const draftKey = useMemo(() => JSON.stringify(draft), [draft])
  const changed = draftKey !== JSON.stringify(shown)
  // Keep prior validation problems for the same draft while another language settles, so jumping to an error does not flicker SaveBar.
  const [settledProblems, setSettledProblems] = useState<{
    key: string
    problems: readonly DocumentProblem[]
  } | null>(null)
  if (validation.problems !== undefined) {
    if (settledProblems?.key !== draftKey || settledProblems.problems !== validation.problems) {
      setSettledProblems({ key: draftKey, problems: validation.problems })
    }
  } else if (settledProblems !== null && settledProblems.key !== draftKey) {
    setSettledProblems(null)
  }
  const activeProblems = validation.problems ?? (settledProblems?.key === draftKey ? settledProblems.problems : [])
  const [refusedDraft, setRefusedDraft] = useState<string | null>(null)
  const saveProblems = useMemo(
    () => (refusedDraft === draftKey ? problemsFromError(save.error) : []),
    [refusedDraft, draftKey, save.error],
  )
  useEffect(() => {
    onSaveProblems?.(saveProblems)
  }, [onSaveProblems, saveProblems])
  const blocking = firstBlockingProblem([...activeProblems, ...saveProblems], language)
  const firstError = blocking?.text
  const refused = firstError !== undefined
  const name = view.declaration.title

  const submit = useCallback(
    (onDone?: () => void) => {
      const sent = draft
      const sentKey = JSON.stringify(sent)
      save.mutate(
        { document: sent, revision: draftRevision ?? view.revision },
        {
          onSuccess: (saved) => {
            setRefusedDraft(null)
            onSaveProblems?.([])
            if (onSaved) onSaved(sent, revisionOfDocument(saved, view.declaration))
            else onDraft(undefined)
            notify.saved(t("steward.document-editor.saved", { document: name }))
            onDone?.()
          },
          onError: () => {
            setRefusedDraft(sentKey)
          },
        },
      )
    },
    [save, view.revision, view.declaration, draftRevision, draft, onDraft, onSaved, onSaveProblems, name],
  )

  useEffect(() => {
    if (!saveHandleRef) return undefined
    saveHandleRef.current = (onDone) => {
      if (!changed) {
        onDone?.()
        return true
      }
      if (refused || saving) return false
      submit(onDone)
      return true
    }
    return () => {
      saveHandleRef.current = null
    }
  }, [saveHandleRef, changed, refused, saving, submit])

  return (
    <SaveBar
      scope={{ files: [DOCUMENTS_FILE], label: name }}
      changes={changed ? 1 : 0}
      saving={saving}
      error={firstError}
      status={changed && validation.checking ? t("steward.texts.checking") : undefined}
      onJumpToError={blocking && onJumpToProblem ? () => onJumpToProblem(blocking) : undefined}
      saveError={save.error && saveProblems.length === 0 ? errorMessage(save.error) : null}
      onDiscard={() => onDraft(undefined)}
      onSave={() => submit()}
      saveLabel={t("steward.document-editor.save")}
      discardLabel={t("steward.document-editor.discard")}
      extraActions={
        onSaveAndNext ? (
          <Hint
            tip={
              <span className="inline-flex items-center gap-1.5">
                <span>{t("steward.texts.shortcut-save-next")}</span>
                <ShortcutKeys keys="Mod+Enter" />
              </span>
            }
          >
            <Button type="button" variant="secondary" disabled={!changed || refused || saving} onClick={onSaveAndNext}>
              {t("steward.texts.save-and-next")}
            </Button>
          </Hint>
        ) : undefined
      }
    />
  )
}
