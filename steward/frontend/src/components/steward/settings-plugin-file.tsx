import { useRef, useState } from "react"

import { errorMessage, type PluginFile, type PluginFileView } from "@/lib/api"
import { announceSave } from "@/lib/announce-save"
import { clearDraft, clearSavedDraft, setDraftValue, useDraft } from "@/lib/drafts"
import { usePluginFile, useSavePluginFile } from "@/lib/queries"
import { pluginLabel } from "@/lib/settings-tree"
import { QueryState } from "@/components/steward/query-state"
import { SaveBar } from "@/components/steward/save-bar"
import { BackToTop, PinnedRow } from "@/components/steward/settings-view"
import { CodeEditor } from "@/components/steward/code-editor"
import { t } from "@/lib/texts"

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
    <div className="flex flex-col gap-3 xl:min-h-0 xl:flex-1 xl:overflow-y-auto xl:px-4 xl:py-3">
      {/* The anchor BackToTop watches: the editor below is too tall to leave the view. */}
      <div ref={top} aria-hidden className="-mb-3" />
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h2 className="hidden min-w-0 items-baseline gap-1.5 truncate text-heading font-semibold md:flex">
          <span className="shrink-0">{pluginLabel(file)}</span>
          <span className="text-muted-foreground" aria-hidden>
            /
          </span>
          <span className="min-w-0 truncate text-body font-normal text-muted-foreground">{file.path}</span>
        </h2>
        <span className="shrink-0 text-caption text-muted-foreground">
          {t("steward.settings.applies-after-restart")}
        </span>
      </div>
      {file.writable ? null : <p className="text-body text-muted-foreground">{t("steward.settings.read-only")}</p>}
      <CodeEditor
        path={file.path}
        label={label}
        value={draft ?? view.text}
        readOnly={!file.writable}
        onErrors={setSyntaxErrors}
        onChange={(text) => setDraftValue(id, "text", text === view.text ? undefined : text)}
      />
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
  )
}
