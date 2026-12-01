import { useRef } from "react"

import type { PluginFile, PluginFileView } from "@/lib/api"
import { announceSave } from "@/lib/announce-save"
import { clearDraft, clearSavedDraft, setDraftValue, useDraft } from "@/lib/drafts"
import { usePluginFile, useSavePluginFile } from "@/lib/queries"
import { pluginLabel } from "@/lib/settings-tree"
import { Failure, QueryState } from "@/components/steward/query-state"
import { SaveDraft } from "@/components/steward/group-draft"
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
  const top = useRef<HTMLDivElement>(null)

  function submit() {
    if (draft === undefined) return
    const saving = draft
    save.mutate(
      { revision: view.revision, text: saving },
      {
        onSuccess: (saved) => {
          clearSavedDraft(id, { text: saving })
          announceSave(t("steward.settings.file-saved", { file: label }), saved.reload)
        },
      },
    )
  }

  return (
    <div className="flex flex-col gap-3">
      {/* The anchor BackToTop watches: the editor below is too tall to leave the view. */}
      <div ref={top} aria-hidden className="-mb-3" />
      <div className="hidden flex-wrap items-baseline justify-between gap-2 lg:flex">
        <h2 className="flex min-w-0 items-baseline gap-1.5 truncate text-heading font-semibold">
          <span className="shrink-0">{pluginLabel(file)}</span>
          <span className="text-muted-foreground" aria-hidden>
            /
          </span>
          <span className="min-w-0 truncate font-mono text-label font-normal text-muted-foreground">{file.path}</span>
        </h2>
        <span className="shrink-0 text-caption text-muted-foreground">
          {t("steward.settings.applies-after-restart")}
        </span>
      </div>
      {file.writable ? null : <p className="text-sm text-muted-foreground">{t("steward.settings.read-only")}</p>}
      {save.error ? <Failure error={save.error} write /> : null}
      <CodeEditor
        path={file.path}
        label={label}
        value={draft ?? view.text}
        readOnly={!file.writable}
        onChange={(text) => setDraftValue(id, "text", text === view.text ? undefined : text)}
      />
      <PinnedRow>
        <BackToTop at={top} />
        <SaveDraft
          count={draft === undefined ? 0 : 1}
          writable={file.writable}
          pending={save.isPending}
          onSave={submit}
          onDiscard={() => clearDraft(id)}
        />
      </PinnedRow>
    </div>
  )
}
