import { lazy, Suspense, useRef, useState } from "react"

import { errorMessage, type PluginFile, type PluginFileView } from "@/lib/api"
import { announceSave } from "@/lib/announce-save"
import { clearDraft, clearSavedDraft, setDraftValue, useDraft } from "@/lib/drafts"
import { usePluginFile, useSavePluginFile } from "@/lib/queries"
import { pluginLabel } from "@/lib/settings-tree"
import { atMost, useTier } from "@/lib/viewport"
import { serviceTitle } from "@/lib/words"
import { QueryState } from "@/components/steward/query-state"
import { SaveBar } from "@/components/steward/save-bar"
import { BackToTop, PinnedRow } from "@/components/steward/settings-view"
import { Button } from "@/components/ui/button"
import { Skeleton } from "@/components/ui/skeleton"
import { t } from "@/lib/texts"

const LazyCodeEditor = lazy(() =>
  import("@/components/steward/code-editor").then((mod) => ({ default: mod.CodeEditor })),
)

/**
 * A third-party plugin's config file always opens in the comment-preserving code editor. The server reads it at its
 * next start.
 */
export function PluginFileEditor({ id, file, label }: { id: string; file: PluginFile; label: string }) {
  const view = usePluginFile(file.service, file.plugin, file.path)
  return (
    <QueryState query={view} rows={8}>
      {(read) => <PluginText id={id} label={label} view={read} />}
    </QueryState>
  )
}

function isTextDraft(value: unknown): value is Record<string, string> {
  return typeof value === "object" && value !== null && Object.values(value).every((text) => typeof text === "string")
}

function PluginText({ id, label, view }: { id: string; label: string; view: PluginFileView }) {
  const { file } = view
  const save = useSavePluginFile(file.service, file.plugin, file.path)
  const draft = useDraft(id, isTextDraft).text
  const [syntaxErrors, setSyntaxErrors] = useState(0)
  const narrow = atMost(useTier(), "tablet")
  const [lineWrap, setLineWrap] = useState<boolean | undefined>(undefined)
  const wrapping = lineWrap ?? narrow
  const top = useRef<HTMLDivElement>(null)

  function submit() {
    if (draft === undefined || syntaxErrors > 0) return
    const saving = draft
    save.mutate(
      { revision: view.revision, text: saving },
      {
        onSuccess: (saved) => {
          clearSavedDraft(id, { text: saving })
          announceSave(t("steward.settings.file-saved", { file: label }), saved.reload, file.service)
        },
      },
    )
  }

  return (
    <div className="flex min-w-0 flex-col bg-background xl:min-h-0 xl:flex-1">
      <header className="flex min-h-page-head shrink-0 flex-wrap items-center justify-between gap-x-4 gap-y-1 border-b border-border px-4 py-2">
        <div className="flex min-w-0 flex-col gap-0.5">
          <h2 className="flex min-w-0 items-baseline gap-1.5 truncate text-heading text-foreground">
            <span className="shrink-0">{pluginLabel(file)}</span>
            <span className="text-muted-foreground" aria-hidden>
              /
            </span>
            <span className="min-w-0 truncate text-body font-normal text-muted-foreground">{file.path}</span>
          </h2>
          <div
            data-slot="settings-workspace-meta"
            className="flex flex-wrap items-center gap-x-3 gap-y-0.5 text-caption text-muted-foreground"
          >
            <span>{t("steward.settings-kit.scope-badge", { scope: serviceTitle(file.service) })}</span>
            <span>{file.writable ? t("steward.settings-kit.permission-admin") : t("steward.settings.read-only")}</span>
            <span>{t("steward.settings-kit.restart-badge")}</span>
          </div>
        </div>
        <div className="flex shrink-0 items-center gap-2">
          <Button
            type="button"
            variant={wrapping ? "secondary" : "outline"}
            size="xs"
            aria-pressed={wrapping}
            onClick={() => setLineWrap((prev) => !(prev ?? narrow))}
          >
            {t("steward.settings.line-wrap")}
          </Button>
        </div>
      </header>
      <div className="flex min-w-0 flex-col gap-3 px-4 py-4 xl:min-h-0 xl:flex-1 xl:overflow-y-auto">
        {/* The anchor BackToTop watches: the editor below is too tall to leave the view. */}
        <div ref={top} aria-hidden className="-mb-3" />
        <Suspense fallback={<Skeleton className="h-96 w-full rounded-md" />}>
          <LazyCodeEditor
            path={file.path}
            label={label}
            value={draft ?? view.text}
            readOnly={!file.writable}
            lineWrap={wrapping}
            onErrors={setSyntaxErrors}
            onChange={(text) => setDraftValue(id, "text", text === view.text ? undefined : text)}
          />
        </Suspense>
        <PinnedRow>
          <BackToTop at={top} />
          {file.writable ? (
            <SaveBar
              scope={{ files: [id], label }}
              changes={draft === undefined ? 0 : 1}
              saving={save.isPending}
              error={
                draft !== undefined && syntaxErrors > 0
                  ? t("steward.settings.syntax-errors", { count: syntaxErrors })
                  : null
              }
              saveError={save.error ? errorMessage(save.error) : null}
              onSave={submit}
              onDiscard={() => clearDraft(id)}
              className="pointer-events-auto flex-1 rounded-lg border border-border"
            />
          ) : null}
        </PinnedRow>
      </div>
    </div>
  )
}
