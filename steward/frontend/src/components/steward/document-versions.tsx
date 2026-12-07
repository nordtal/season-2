import { ClockCounterClockwiseIcon, XIcon } from "@/components/ui/icons"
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
import { AskThenAct } from "@/components/steward/ask-then-act"
import { Failure } from "@/components/steward/query-state"
import { StatusBadge } from "@/components/steward/status"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogTitle,
  ResponsiveDialogTrigger,
} from "@/components/ui/responsive-dialog"
import { useTier } from "@/lib/viewport"

/** A Discord document's count of components against Discord's most, from the drawing its preview shares. */
export function ComponentCount({ view, draft, language }: { view: DocumentView; draft: Document; language: Language }) {
  const drawing = useDocumentDrawing(view.declaration, useDebounced(draft, PAUSE_MS), language)
  if (!drawing.data || view.game) return null
  return (
    <Badge
      variant="outline"
      className={cn("shrink-0 tabular-nums", drawing.data.components > drawing.data.most && "text-destructive-text")}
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
      className="flex min-w-0 flex-col gap-2 rounded-md border-l-2 border-warning bg-card p-3"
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
    <ul className={cn("flex flex-col gap-1 text-caption", className)}>
      {problems.map((problem, index) => (
        <li key={index} className={problem.error ? "text-destructive-text" : "text-warning"}>
          {problem.text}
        </li>
      ))}
    </ul>
  )
}

export function VersionsMenu({
  open,
  onOpen,
  children,
}: {
  open: boolean
  onOpen: (open: boolean) => void
  children: ReactNode
}) {
  const title = t("steward.document-editor.versions")
  const button = (
    <Button type="button" variant="outline" size="xs" aria-label={title}>
      <ClockCounterClockwiseIcon aria-hidden />
      <span className="max-md:sr-only">{title}</span>
    </Button>
  )
  const phone = useTier() === "phone"
  return phone ? (
    <ResponsiveDialog open={open} onOpenChange={onOpen}>
      <ResponsiveDialogTrigger asChild>{button}</ResponsiveDialogTrigger>
      <ResponsiveDialogContent className="h-list">
        <ResponsiveDialogTitle>{title}</ResponsiveDialogTitle>
        <div className="min-h-0 overflow-y-auto">{children}</div>
      </ResponsiveDialogContent>
    </ResponsiveDialog>
  ) : (
    <Popover open={open} onOpenChange={onOpen}>
      <PopoverTrigger asChild>{button}</PopoverTrigger>
      <PopoverContent align="end" aria-label={title} className="max-h-list w-96 overflow-y-auto p-0">
        {children}
      </PopoverContent>
    </Popover>
  )
}

/** Every save of the document, the newest first, and the packaged document last. */
export function DocumentVersions({
  view,
  disabled,
  dirty,
  onRestore,
}: {
  view: DocumentView
  disabled: boolean
  dirty: boolean
  onRestore: (document: Document | null) => void
}) {
  const [open, setOpen] = useState(false)
  const [restore, setRestore] = useState<{ document: Document | null } | null>(null)
  const versions = useDocumentVersions(view.declaration, open)
  const saves = versions.data ?? []
  function choose(document: Document | null) {
    if (dirty) {
      setOpen(false)
      setRestore({ document })
    } else {
      onRestore(document)
    }
  }

  return (
    <>
      <VersionsMenu open={open} onOpen={setOpen}>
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
                onRestore={() => choose(version.document ?? null)}
              >
                <span className="shrink-0 text-caption tabular-nums">{dateTime(version.saved)}</span>
                <span className="min-w-0 truncate text-caption text-muted-foreground">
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
              onRestore={() => choose(null)}
            >
              <span className="text-caption">{t("steward.document-editor.version", { version: "packaged" })}</span>
            </VersionRow>
          </ol>
        )}
      </VersionsMenu>
      <AskThenAct
        open={restore !== null}
        onOpenChange={(shown) => {
          if (!shown) setRestore(null)
        }}
        title={t("steward.document-editor.restore-discard")}
        action={t("steward.document-editor.restore")}
        disabled={disabled}
        act={() => {
          if (restore) onRestore(restore.document)
        }}
      />
    </>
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
        <Button type="button" variant="outline" className="shrink-0" disabled={disabled} onClick={onRestore}>
          {t("steward.document-editor.restore")}
        </Button>
      )}
    </li>
  )
}
