import { revisionOfDocument } from "@/lib/documents"
import { PaperPlaneTiltIcon } from "@/components/ui/icons"
import { useCallback, useEffect, useMemo, useState, type RefObject } from "react"
import { toast } from "sonner"

import { ApiError, type Document, type DocumentProblem, type DocumentView } from "@/lib/api"
import type { PartPath } from "@/lib/document-edit"
import type { Language } from "@/lib/message-text"
import { useDocumentDrawing, useGameAction, useSaveDocument } from "@/lib/queries"
import { useShortcut } from "@/lib/shortcuts"
import { t } from "@/lib/texts"
import { useDebounced } from "@/lib/use-debounced"
import { RequestIcon } from "@/components/steward/game-actions"
import { ShortcutKeys } from "@/components/steward/kbd"
import { PAUSE_MS } from "@/components/steward/message-editor/document-preview"
import { Failure } from "@/components/steward/query-state"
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
      out.push({ error: item.error, text: item.text, part: item.part })
    }
  }
  return out
}

/** Header action that sends the open document draft to the admin in game or Discord. */
export function DocumentSendButton({
  view,
  draft,
  language,
}: {
  view: DocumentView
  draft: Document
  language: Language
}) {
  const drawing = useDocumentDrawing(view.declaration, useDebounced(draft, PAUSE_MS), language)
  const refused = (drawing.data?.problems ?? []).some((problem) => problem.error)
  const sendable = view.game || view.declaration.shape === "MESSAGE" || view.declaration.shape === "PLAIN"
  const sendLabel = view.game ? t("steward.message-editor.show-in-game") : t("steward.message-editor.send-in-discord")
  const send = useGameAction()
  if (!sendable) return null
  return (
    <Hint tip={sendLabel}>
      <Button
        type="button"
        variant="outline"
        size="icon-xs"
        aria-label={sendLabel}
        aria-invalid={send.isError || undefined}
        disabled={refused || send.isPending}
        onClick={() =>
          send.mutate(
            {
              path: "/api/document-preview",
              body: { declaration: view.declaration, document: draft, language },
            },
            {
              onError: (error) => {
                toast.error(error instanceof Error ? error.message : String(error))
              },
            },
          )
        }
      >
        <RequestIcon request={send} icon={PaperPlaneTiltIcon} />
      </Button>
    </Hint>
  )
}

/** Docked footer bar for a document in the Translations workspace, shown only when dirty or invalid. */
export function DocumentSaveBar({
  view,
  draft,
  language,
  onDraft,
  onSaved,
  onSaveAndNext,
  onSaveProblems,
  onJumpToPart,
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
  onJumpToPart?: (path: PartPath) => void
  saveHandleRef?: RefObject<DocumentSaveHandle | null>
}) {
  const save = useSaveDocument(view.declaration)
  const drawing = useDocumentDrawing(view.declaration, useDebounced(draft, PAUSE_MS), language)
  const shown = view.written ?? view.packaged
  const draftKey = useMemo(() => JSON.stringify(draft), [draft])
  const changed = draftKey !== JSON.stringify(shown)
  const [refusedDraft, setRefusedDraft] = useState<string | null>(null)
  const saveProblems = useMemo(
    () => (refusedDraft === draftKey ? problemsFromError(save.error) : []),
    [refusedDraft, draftKey, save.error],
  )
  useEffect(() => {
    onSaveProblems?.(saveProblems)
  }, [onSaveProblems, saveProblems])
  const problems = drawing.data?.problems ?? []
  const blocking = problems.find((problem) => problem.error) ?? saveProblems.find((problem) => problem.error)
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
            toast.success(t("steward.document-editor.saved", { document: name }))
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
      if (refused || save.isPending) return false
      submit(onDone)
      return true
    }
    return () => {
      saveHandleRef.current = null
    }
  }, [saveHandleRef, changed, refused, save.isPending, submit])

  useShortcut(
    {
      id: "document.save",
      keys: "Mod+S",
      label: t("steward.document-editor.save"),
      scope: "Editor",
      allowInInput: true,
      run: () => {
        if (changed && !refused && !save.isPending) submit()
      },
    },
    changed,
  )

  if (!changed && !refused && !save.error) return null

  return (
    <div
      data-slot="save-bar"
      className="flex min-h-savebar shrink-0 flex-wrap items-center justify-between gap-2 border-t border-border bg-card px-4 py-2"
    >
      <div className="flex min-w-0 items-center gap-2">
        {firstError ? (
          blocking && blocking.part.length > 0 && onJumpToPart ? (
            <button
              type="button"
              role="alert"
              onClick={() => onJumpToPart(blocking.part)}
              className="truncate text-left text-label text-destructive underline-offset-2 hover:underline focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
            >
              {firstError}
            </button>
          ) : (
            <span role="alert" className="truncate text-label text-destructive">
              {firstError}
            </span>
          )
        ) : null}
        {save.error && saveProblems.length === 0 ? <Failure error={save.error} write /> : null}
      </div>
      <div className="flex shrink-0 items-center gap-2">
        <Button
          type="button"
          variant="ghost"
          size="sm"
          disabled={!changed || save.isPending}
          onClick={() => onDraft(undefined)}
        >
          {t("steward.document-editor.discard")}
        </Button>
        {onSaveAndNext ? (
          <Hint
            tip={
              <span className="inline-flex items-center gap-1.5">
                <span>{t("steward.texts.shortcut-save-next")}</span>
                <ShortcutKeys keys="Mod+Enter" />
              </span>
            }
          >
            <Button
              type="button"
              variant="secondary"
              size="sm"
              disabled={!changed || refused || save.isPending}
              onClick={onSaveAndNext}
            >
              {t("steward.texts.save-and-next")}
            </Button>
          </Hint>
        ) : null}
        <Hint
          tip={
            <span className="inline-flex items-center gap-1.5">
              <span>{t("steward.document-editor.save")}</span>
              <ShortcutKeys keys="Mod+S" />
            </span>
          }
        >
          <Button type="button" size="sm" disabled={!changed || refused || save.isPending} onClick={() => submit()}>
            {t("steward.document-editor.save")}
          </Button>
        </Hint>
      </div>
    </div>
  )
}
