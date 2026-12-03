import { CaretRightIcon, XIcon } from "@/components/ui/icons"
import { useState, type ReactNode } from "react"

import type { Document, DocumentProblem, DocumentView } from "@/lib/api"
import type { Language } from "@/lib/message-text"
import { dateTime } from "@/lib/format"
import { useDocumentDrawing, useDocumentVersions } from "@/lib/queries"
import { choice, t } from "@/lib/texts"
import { useDebounced } from "@/lib/use-debounced"
import { cn } from "@/lib/utils"
import { Actor } from "@/components/steward/entity"
import { DocumentPreview, PAUSE_MS } from "@/components/steward/message-editor/document-preview"
import { Failure } from "@/components/steward/query-state"
import { StatusBadge } from "@/components/steward/status"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"

/** A Discord document's count of components against Discord's most, from the drawing its preview shares. */
export function ComponentCount({ view, draft, language }: { view: DocumentView; draft: Document; language: Language }) {
  const drawing = useDocumentDrawing(view.declaration, useDebounced(draft, PAUSE_MS), language)
  if (!drawing.data || view.game) return null
  return (
    <Badge
      variant="outline"
      className={cn("shrink-0 tabular-nums", drawing.data.components > drawing.data.most && "text-destructive")}
    >
      {t("steward.document-editor.components", {
        count: drawing.data.components,
        most: drawing.data.most,
      })}
    </Badge>
  )
}

/** Compact dismissible banner shown when a release updated the packaged document after the admin saved. */
export function Outdated({
  view,
  language,
  busy = false,
  onResetToPackaged,
  onKeepVersion,
}: {
  view: DocumentView
  language: Language
  busy?: boolean
  onResetToPackaged?: () => void
  onKeepVersion?: () => void
}) {
  const [dismissed, setDismissed] = useState(false)
  const [comparing, setComparing] = useState(false)
  if (dismissed) return null
  return (
    <section
      aria-label={t("steward.document-editor.outdated")}
      className="flex min-w-0 flex-col gap-2 rounded-md border border-border bg-card p-3"
    >
      <div className="flex min-w-0 flex-wrap items-center gap-2">
        <StatusBadge tone="warn">{t("steward.document-editor.outdated")}</StatusBadge>
        <div className="ml-auto flex flex-wrap items-center gap-1.5">
          <Button
            type="button"
            variant="outline"
            size="xs"
            aria-expanded={comparing}
            onClick={() => setComparing((open) => !open)}
          >
            {comparing ? t("steward.document-editor.hide-comparison") : t("steward.document-editor.compare-packaged")}
          </Button>
          {onResetToPackaged ? (
            <Button type="button" variant="outline" size="xs" disabled={busy} onClick={onResetToPackaged}>
              {t("steward.document-editor.reset-packaged")}
            </Button>
          ) : null}
          {onKeepVersion ? (
            <Button type="button" variant="secondary" size="xs" disabled={busy} onClick={onKeepVersion}>
              {t("steward.document-editor.keep-version")}
            </Button>
          ) : null}
          <Button
            type="button"
            variant="ghost"
            size="icon-xs"
            aria-label={t("steward.document-editor.dismiss")}
            onClick={() => setDismissed(true)}
          >
            <XIcon aria-hidden />
          </Button>
        </div>
      </div>
      {view.adapted.length > 0 ? (
        <ul aria-label={t("steward.document-editor.adaptations")} className="flex flex-col gap-1 text-caption">
          {view.adapted.map(({ change, subject }) => (
            <li key={change + subject} className="flex flex-wrap gap-x-2 text-warning">
              <span>{t("steward.document-editor.adapted", { change: choice(change) })}</span>
              {/* A slot is named by its id; a set-aside names the check's reason. */}
              <span className={cn("min-w-0 break-words", change !== "SET_ASIDE" && "font-mono")}>{subject}</span>
            </li>
          ))}
        </ul>
      ) : null}
      {comparing ? (
        <div className="grid grid-cols-1 gap-3 border-t border-border pt-2 sm:grid-cols-2 lg:grid-cols-1">
          {(
            [
              ["packaged", view.packaged],
              ["saved", view.written ?? view.packaged],
            ] as const
          ).map(([version, document]) => (
            <div key={version} className="flex min-w-0 flex-col gap-1">
              <h4 className="text-caption font-medium text-muted-foreground">
                {t("steward.document-editor.version", { version })}
              </h4>
              <DocumentPreview
                declaration={view.declaration}
                game={view.game}
                document={document}
                language={language}
              />
            </div>
          ))}
        </div>
      ) : null}
    </section>
  )
}

/** The check's problems, an error in red and a warning in amber. */
export function ProblemList({ problems, className }: { problems: readonly DocumentProblem[]; className?: string }) {
  if (problems.length === 0) return null
  return (
    <ul className={cn("flex flex-col gap-1 text-xs", className)}>
      {problems.map((problem, index) => (
        <li key={index} className={problem.error ? "text-destructive" : "text-warning"}>
          {problem.text}
        </li>
      ))}
    </ul>
  )
}

/**
 * Every save of the document, the newest first, and the packaged document last. The live one is marked; any other is
 * restored in one click.
 */
export function DocumentVersions({
  view,
  disabled,
  onRestore,
}: {
  view: DocumentView
  disabled: boolean
  onRestore: (document: Document | null) => void
}) {
  const [open, setOpen] = useState(false)
  const versions = useDocumentVersions(view.declaration, open)
  const saves = versions.data ?? []
  return (
    <div className="min-w-0 rounded-md border">
      <button
        type="button"
        aria-expanded={open}
        onClick={() => setOpen(!open)}
        className="flex w-full min-w-0 items-center gap-1.5 rounded-sm p-2 text-left outline-none focus-visible:ring-2 focus-visible:ring-ring"
      >
        <CaretRightIcon
          aria-hidden
          className={cn("size-3.5 shrink-0 transition-transform motion-reduce:transition-none", open && "rotate-90")}
        />
        <span className="text-xs font-medium">{t("steward.document-editor.versions")}</span>
      </button>
      {!open ? null : versions.error ? (
        <div className="border-t p-2">
          <Failure error={versions.error} />
        </div>
      ) : (
        <ol className="flex flex-col divide-y border-t">
          {saves.map((version, index) => (
            <VersionRow
              key={version.id}
              live={index === 0 && (version.document ? view.written !== undefined : view.written === undefined)}
              disabled={disabled || (!version.document && !view.written)}
              onRestore={() => onRestore(version.document ?? null)}
            >
              <span className="shrink-0 text-xs tabular-nums">{dateTime(version.saved)}</span>
              <span className="min-w-0 truncate text-xs text-muted-foreground">
                <Actor kind={version.actor.kind} id={version.actor.person ?? ""} />
              </span>
              {version.document ? null : (
                <Badge variant="outline" className="shrink-0">
                  {t("steward.document-editor.version", { version: "packaged" })}
                </Badge>
              )}
            </VersionRow>
          ))}
          <VersionRow
            live={saves.length === 0 && !view.written}
            disabled={disabled || !view.written}
            onRestore={() => onRestore(null)}
          >
            <span className="text-xs">{t("steward.document-editor.version", { version: "packaged" })}</span>
          </VersionRow>
        </ol>
      )}
    </div>
  )
}

function VersionRow({
  live,
  disabled,
  onRestore,
  children,
}: {
  live: boolean
  disabled: boolean
  onRestore: () => void
  children: ReactNode
}) {
  return (
    <li className="flex min-h-10 min-w-0 items-center gap-2 px-2 py-1">
      {children}
      <span className="flex-1" />
      {live ? (
        <Badge variant="secondary" className="shrink-0">
          {t("steward.document-editor.live")}
        </Badge>
      ) : (
        <Button type="button" variant="outline" size="sm" className="shrink-0" disabled={disabled} onClick={onRestore}>
          {t("steward.document-editor.restore")}
        </Button>
      )}
    </li>
  )
}
