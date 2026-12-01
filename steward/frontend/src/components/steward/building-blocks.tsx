import { CaretRightIcon, PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useCallback, useEffect, useMemo, useState, type ReactNode, type RefObject } from "react"
import { toast } from "sonner"

import type { AdminBlock, AdminBlockDraft, MessageChanges, Parameter, TranslationBlock, Usage } from "@/lib/api"
import { dateTime } from "@/lib/format"
import { languageName } from "@/lib/language-names"
import { ENGLISH, type Language } from "@/lib/message-text"
import {
  useDeleteTranslationBlock,
  useMessageChanges,
  useMessageVersions,
  useRestoreTranslationBlockVersion,
  useSaveMessageTexts,
  useSaveTranslationBlock,
  useTranslationBlockVersions,
} from "@/lib/queries"
import { choice, message, t } from "@/lib/texts"
import type { Area, Section } from "@/lib/translation-items"
import { cn } from "@/lib/utils"
import type { WorkspaceItem } from "@/components/steward/translations-list"
import { AskThenAct } from "@/components/steward/ask-then-act"
import type { DocumentSaveHandle } from "@/components/steward/document-save-bar"
import { Actor } from "@/components/steward/entity"
import { ShortcutKeys } from "@/components/steward/kbd"
import { Failure } from "@/components/steward/query-state"
import { SaveBar } from "@/components/steward/save-bar"
import { Hint, StatusBadge } from "@/components/steward/status"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { Textarea } from "@/components/ui/textarea"

const PARAMETER_KINDS = [
  "text",
  "number",
  "money",
  "duration",
  "instant",
  "list",
  "name",
  "mention",
  "item",
  "glyph",
  "choice",
  "message",
] as const

const KEY_PREFIX = "snippets."
const ADMIN_BLOCK_KEY = /^snippets\.[a-z][a-z0-9]*(?:-[a-z0-9]+)*(?:\.[a-z][a-z0-9]*(?:-[a-z0-9]+)*)*$/
const ADMIN_BLOCK_MAX_KEY = 64

type ParameterRow = Parameter & { id: number }

let nextParamId = 1

function withParamIds(params: readonly Parameter[]): ParameterRow[] {
  return params.map((param) => ({ ...param, id: nextParamId++ }))
}

function emptyDraft(languages: readonly Language[]): AdminBlockDraft {
  const texts: Record<string, string> = {}
  for (const lang of languages) texts[lang] = ""
  return { name: "", parameters: [], texts }
}

function draftFromBlock(block: TranslationBlock, languages: readonly Language[]): AdminBlockDraft {
  const texts: Record<string, string> = {}
  for (const lang of languages) texts[lang] = block.texts[lang] ?? ""
  return {
    name: block.name,
    parameters: block.parameters.map((param) => ({
      name: param.name,
      kind: param.kind,
      example: param.example,
    })),
    texts,
  }
}

/** Live impact diff for a dirty packaged or admin building block via `POST /api/message-changes`. */
export function BlockImpactDiff({ payload }: { payload: MessageChanges | { adminBlock: AdminBlock } | null }) {
  const impact = useMessageChanges(payload)
  if (!payload) return null
  const data = impact.data
  const texts = data?.texts ?? []
  const documents = data?.documents ?? []
  const empty = data !== undefined && texts.length === 0 && documents.length === 0

  return (
    <section aria-label={t("steward.texts.block-impact")} className="flex min-w-0 flex-col gap-2 rounded-md border p-3">
      <div className="flex items-center justify-between gap-2">
        <h3 className="text-label font-medium text-foreground">{t("steward.texts.block-impact")}</h3>
        {data ? (
          <Badge variant="outline" className="h-4 px-1.5 text-badge tabular-nums text-muted-foreground">
            {texts.length + documents.length}
          </Badge>
        ) : null}
      </div>
      {impact.error ? <Failure error={impact.error} /> : null}
      {empty ? <p className="text-caption text-muted-foreground">{t("steward.texts.block-impact-none")}</p> : null}
      {texts.length > 0 ? (
        <ul className="flex flex-col divide-y border-t">
          {texts.map((item, index) => (
            <li key={`${item.bundle}/${item.key}/${item.language}/${index}`} className="flex flex-col gap-1 py-2">
              <div className="flex flex-wrap items-center gap-1.5">
                <span className="font-mono text-caption text-foreground">
                  {item.bundle}/{item.key}
                </span>
                <Badge variant="outline" className="h-4 px-1 text-badge text-muted-foreground">
                  {item.language.toUpperCase()}
                </Badge>
              </div>
              <div className="grid grid-cols-1 gap-1.5 text-caption sm:grid-cols-2">
                <div className="flex min-w-0 flex-col gap-0.5">
                  <span className="text-badge text-muted-foreground">{t("steward.texts.block-impact-before")}</span>
                  <span className="break-words text-muted-foreground">{item.before}</span>
                </div>
                <div className="flex min-w-0 flex-col gap-0.5">
                  <span className="text-badge text-muted-foreground">{t("steward.texts.block-impact-after")}</span>
                  <span className="break-words text-foreground">{item.after}</span>
                </div>
              </div>
              {item.breaks.length > 0 ? (
                <ul className="flex flex-col gap-0.5 text-caption text-destructive">
                  {item.breaks.map((problem, problemIndex) => (
                    <li key={problemIndex}>{message(problem)}</li>
                  ))}
                </ul>
              ) : null}
            </li>
          ))}
        </ul>
      ) : null}
      {documents.length > 0 ? (
        <ul className="flex flex-col divide-y border-t">
          {documents.map((item, index) => {
            const beforeErrors = new Set(item.before.problems.filter((p) => p.error).map((p) => p.text))
            const addedErrors = item.after.problems.filter((p) => p.error && !beforeErrors.has(p.text))
            return (
              <li
                key={`${item.declaration.namespace}/${item.declaration.name}/${item.language}/${index}`}
                className="flex flex-col gap-1 py-2"
              >
                <div className="flex flex-wrap items-center gap-1.5">
                  <span className="text-caption font-medium text-foreground">{item.declaration.title}</span>
                  <Badge variant="outline" className="h-4 px-1 text-badge text-muted-foreground">
                    {item.language.toUpperCase()}
                  </Badge>
                </div>
                {addedErrors.length > 0 ? (
                  <ul className="flex flex-col gap-0.5 text-caption text-destructive">
                    {addedErrors.map((problem, problemIndex) => (
                      <li key={problemIndex}>{problem.text}</li>
                    ))}
                  </ul>
                ) : null}
              </li>
            )
          })}
        </ul>
      ) : null}
    </section>
  )
}

/** Usage inspector showing every text, document, building block, and announcement referencing a block. */
export function BlockUsageInspector({
  uses,
  resolveLabel,
  onOpenId,
}: {
  uses: Usage
  resolveLabel: (id: string) => string
  onOpenId: (id: string) => void
}) {
  const itemIds = [...uses.texts, ...uses.documents, ...uses.blocks]
  if (itemIds.length === 0 && uses.announcements.length === 0) return null
  return (
    <div className="flex min-w-0 flex-wrap items-center gap-1.5">
      <span className="text-caption text-muted-foreground">{t("steward.texts.used-in")}</span>
      <ul aria-label={t("steward.texts.used-in")} className="flex flex-wrap items-center gap-1">
        {itemIds.map((id) => (
          <li key={id}>
            <button
              type="button"
              onClick={() => onOpenId(id)}
              className="rounded-md border border-border bg-control px-1.5 py-0.5 text-caption text-foreground transition-colors hover:bg-control-hover focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
            >
              {resolveLabel(id)}
            </button>
          </li>
        ))}
        {uses.announcements.map((id) => (
          <li key={`announcement-${id}`}>
            <Badge variant="outline" className="h-5 px-1.5 text-caption tabular-nums text-muted-foreground">
              {t("steward.texts.block-announcement", { id })}
            </Badge>
          </li>
        ))}
      </ul>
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

/** Version history and one-click restore for an admin building block (`snippets.*`). */
export function AdminBlockVersions({ blockKey, onRestored }: { blockKey: string; onRestored?: () => void }) {
  const [open, setOpen] = useState(false)
  const versions = useTranslationBlockVersions(blockKey, open)
  const restore = useRestoreTranslationBlockVersion()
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
        <span className="text-caption font-medium">{t("steward.document-editor.versions")}</span>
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
              live={index === 0}
              disabled={restore.isPending}
              onRestore={() =>
                restore.mutate(
                  { key: blockKey, id: version.id },
                  {
                    onSuccess: () => {
                      toast.success(t("steward.texts.block-saved", { block: blockKey }))
                      onRestored?.()
                    },
                  },
                )
              }
            >
              <span className="shrink-0 text-caption tabular-nums">{dateTime(version.saved)}</span>
              <span className="min-w-0 truncate text-caption text-muted-foreground">
                <Actor kind={version.actor.kind} id={version.actor.person ?? ""} />
              </span>
            </VersionRow>
          ))}
        </ol>
      )}
      {restore.error ? (
        <div className="border-t p-2">
          <Failure error={restore.error} write />
        </div>
      ) : null}
    </div>
  )
}

/** Version history and one-click restore for a packaged building block (`terms.*`, `values.*`) in one language. */
export function PackagedBlockVersions({
  bundle,
  blockKey,
  language,
  hasOverride,
}: {
  bundle: string
  blockKey: string
  language: Language
  hasOverride: boolean
}) {
  const [open, setOpen] = useState(false)
  const versions = useMessageVersions(bundle, blockKey, language, open)
  const save = useSaveMessageTexts()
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
        <span className="text-caption font-medium">{t("steward.document-editor.versions")}</span>
        <Badge variant="outline" className="h-4 px-1 text-badge text-muted-foreground">
          {language.toUpperCase()}
        </Badge>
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
              live={index === 0 && hasOverride && version.texts.length > 0}
              disabled={save.isPending}
              onRestore={() =>
                save.mutate({
                  changes: {
                    [bundle]: { [blockKey]: { [language]: version.texts.length > 0 ? version.texts : null } },
                  },
                })
              }
            >
              <span className="shrink-0 text-caption tabular-nums">{dateTime(version.saved)}</span>
              <span className="min-w-0 truncate text-caption text-muted-foreground">
                <Actor kind={version.actor.kind} id={version.actor.person ?? ""} />
              </span>
              {version.texts.length === 0 ? (
                <Badge variant="outline" className="shrink-0">
                  {t("steward.document-editor.version", { version: "packaged" })}
                </Badge>
              ) : null}
            </VersionRow>
          ))}
          <VersionRow
            live={saves.length === 0 && !hasOverride}
            disabled={save.isPending || !hasOverride}
            onRestore={() =>
              save.mutate({
                changes: { [bundle]: { [blockKey]: { [language]: null } } },
              })
            }
          >
            <span className="text-caption">{t("steward.document-editor.version", { version: "packaged" })}</span>
          </VersionRow>
        </ol>
      )}
      {save.error ? (
        <div className="border-t p-2">
          <Failure error={save.error} write />
        </div>
      ) : null}
    </div>
  )
}

/**
 * Unified editor for creating or editing an admin-defined building block (`snippets.*`) with EN/DE text fields,
 * optional placeholders, live impact diff via `/api/message-changes`, usage inspector, version history, and delete.
 */
export function AdminBlockEditor({
  block,
  languages,
  onActiveLanguage,
  onSaved,
  onDeleted,
  onCancelCreate,
  onSaveAndNext,
  saveHandleRef,
  resolveLabel,
  onOpenId,
}: {
  /** Undefined when creating a new standalone admin block. */
  block: TranslationBlock | undefined
  languages: readonly Language[]
  onActiveLanguage?: (language: Language) => void
  onSaved: (savedKey: string) => void
  onDeleted?: () => void
  onCancelCreate?: () => void
  onSaveAndNext?: () => void
  saveHandleRef?: RefObject<DocumentSaveHandle | null>
  resolveLabel: (id: string) => string
  onOpenId: (id: string) => void
}) {
  const isNew = block === undefined
  const orderedLanguages = useMemo(() => [...new Set([ENGLISH, ...languages])], [languages])
  const [slug, setSlug] = useState("")
  const [draft, setDraft] = useState<AdminBlockDraft>(() =>
    block ? draftFromBlock(block, orderedLanguages) : emptyDraft(orderedLanguages),
  )
  const [paramRows, setParamRows] = useState<ParameterRow[]>(() => (block ? withParamIds(block.parameters) : []))
  const [syncedBlock, setSyncedBlock] = useState(block)
  if (block !== syncedBlock) {
    setSyncedBlock(block)
    setDraft(block ? draftFromBlock(block, orderedLanguages) : emptyDraft(orderedLanguages))
    setParamRows(block ? withParamIds(block.parameters) : [])
    setSlug("")
  }
  const [confirmDelete, setConfirmDelete] = useState(false)

  const save = useSaveTranslationBlock()
  const remove = useDeleteTranslationBlock()

  const fullKey = isNew ? `${KEY_PREFIX}${slug.trim().toLowerCase()}` : block.key
  const baseline = useMemo(
    () => (block ? draftFromBlock(block, orderedLanguages) : emptyDraft(orderedLanguages)),
    [block, orderedLanguages],
  )
  const changed = isNew
    ? slug.trim() !== "" || draft.name.trim() !== "" || (draft.texts[ENGLISH] ?? "").trim() !== ""
    : JSON.stringify(draft) !== JSON.stringify(baseline)
  const validKey = fullKey.length <= ADMIN_BLOCK_MAX_KEY && ADMIN_BLOCK_KEY.test(fullKey)
  const hasEnglish = (draft.texts[ENGLISH] ?? "").trim() !== ""
  const hasName = draft.name.trim() !== ""
  const canSave = validKey && hasEnglish && hasName && changed && !save.isPending

  const impactPayload = useMemo<{ adminBlock: AdminBlock } | null>(() => {
    if (isNew || !changed || !validKey || !hasEnglish || !hasName) return null
    const texts: Record<string, string> = {}
    for (const [lang, value] of Object.entries(draft.texts)) {
      if (value.trim() !== "") texts[lang] = value
    }
    return {
      adminBlock: {
        key: fullKey,
        name: draft.name.trim(),
        parameters: draft.parameters ?? [],
        texts,
      },
    }
  }, [isNew, changed, validKey, hasEnglish, hasName, draft, fullKey])

  const syncParameters = (rows: ParameterRow[]) => {
    setParamRows(rows)
    setDraft((current) => ({
      ...current,
      parameters: rows.map(({ name, kind, example }) => ({ name, kind, example })),
    }))
  }
  const updateParameter = (id: number, next: Parameter) =>
    syncParameters(paramRows.map((row) => (row.id === id ? { ...next, id } : row)))
  const removeParameter = (id: number) => syncParameters(paramRows.filter((row) => row.id !== id))
  const addParameter = () => syncParameters([...paramRows, { id: nextParamId++, name: "", kind: "text", example: "" }])

  const inUse =
    block !== undefined &&
    (block.uses.texts.length > 0 ||
      block.uses.documents.length > 0 ||
      block.uses.blocks.length > 0 ||
      block.uses.announcements.length > 0)

  const submit = useCallback(
    (onDone?: () => void) => {
      if (!canSave) return
      save.mutate(
        { key: fullKey, draft },
        {
          onSuccess: () => {
            toast.success(t("steward.texts.block-saved", { block: fullKey }))
            onSaved(fullKey)
            onDone?.()
          },
        },
      )
    },
    [canSave, save, fullKey, draft, onSaved],
  )

  useEffect(() => {
    if (!saveHandleRef) return undefined
    saveHandleRef.current = (onDone) => {
      if (!changed) {
        onDone?.()
        return true
      }
      if (!canSave) return false
      submit(onDone)
      return true
    }
    return () => {
      saveHandleRef.current = null
    }
  }, [saveHandleRef, changed, canSave, submit])

  return (
    <div className="flex min-h-0 flex-1 flex-col">
      <div data-slot="translations-editor-scroll" className="min-h-0 flex-1 overflow-y-auto p-4">
        <div className="flex min-w-0 flex-col gap-4">
          {block ? <BlockUsageInspector uses={block.uses} resolveLabel={resolveLabel} onOpenId={onOpenId} /> : null}

          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div className="flex min-w-0 flex-col gap-1">
              {isNew ? (
                <>
                  <label htmlFor="admin-block-key" className="text-caption font-medium text-foreground">
                    {t("steward.texts.block-key")}
                  </label>
                  <div className="flex items-center gap-1">
                    <span className="font-mono text-caption text-muted-foreground">{KEY_PREFIX}</span>
                    <Input
                      id="admin-block-key"
                      value={slug}
                      className="font-mono text-caption"
                      onChange={(event) => setSlug(event.target.value)}
                    />
                  </div>
                </>
              ) : (
                <>
                  <span className="text-caption font-medium text-foreground">{t("steward.texts.block-key")}</span>
                  <div className="flex h-control items-center">
                    <Badge variant="outline" className="font-mono text-caption">
                      {block.key}
                    </Badge>
                  </div>
                </>
              )}
            </div>
            <div className="flex min-w-0 flex-col gap-1">
              <label htmlFor="admin-block-name" className="text-caption font-medium text-foreground">
                {t("steward.texts.block-name")}
              </label>
              <Input
                id="admin-block-name"
                value={draft.name}
                onChange={(event) => setDraft((current) => ({ ...current, name: event.target.value }))}
              />
            </div>
          </div>

          <div className="grid grid-cols-1 gap-3 xl:grid-cols-2">
            {orderedLanguages.map((lang) => {
              const value = draft.texts[lang] ?? ""
              const missing = lang !== ENGLISH && (draft.texts[ENGLISH] ?? "").trim() !== "" && value.trim() === ""
              return (
                <section
                  key={lang}
                  aria-label={languageName(lang)}
                  data-language={lang}
                  onFocusCapture={() => onActiveLanguage?.(lang)}
                  className="flex min-w-0 flex-col gap-1.5"
                >
                  <div className="flex items-center gap-1.5">
                    <span className="text-label font-medium text-foreground">{languageName(lang)}</span>
                    <Badge variant="outline" className="h-4 px-1.5 text-badge text-muted-foreground">
                      {lang.toUpperCase()}
                    </Badge>
                    {missing ? (
                      <StatusBadge tone="warn">{t("steward.texts.status", { status: choice("MISSING") })}</StatusBadge>
                    ) : null}
                  </div>
                  <Textarea
                    aria-label={`${draft.name || fullKey} (${lang.toUpperCase()})`}
                    value={value}
                    rows={3}
                    onChange={(event) =>
                      setDraft((current) => ({
                        ...current,
                        texts: { ...current.texts, [lang]: event.target.value },
                      }))
                    }
                  />
                </section>
              )
            })}
          </div>

          <section aria-label={t("steward.texts.block-parameters")} className="flex min-w-0 flex-col gap-2">
            <div className="flex items-center justify-between gap-2">
              <h3 className="text-label font-medium text-foreground">{t("steward.texts.block-parameters")}</h3>
              <Button type="button" variant="outline" size="xs" onClick={addParameter}>
                <PlusIcon aria-hidden />
                {t("steward.texts.add-parameter")}
              </Button>
            </div>
            {paramRows.length > 0 ? (
              <div className="flex flex-col gap-2">
                {paramRows.map((param) => (
                  <div key={param.id} className="flex flex-col gap-2 sm:flex-row sm:items-center">
                    <Input
                      aria-label={t("steward.texts.parameter-name")}
                      placeholder={t("steward.texts.parameter-name")}
                      value={param.name}
                      className="min-w-0 flex-1 font-mono text-caption"
                      onChange={(event) =>
                        updateParameter(param.id, {
                          name: event.target.value,
                          kind: param.kind,
                          example: param.example,
                        })
                      }
                    />
                    <Select
                      value={param.kind}
                      onValueChange={(kind) =>
                        updateParameter(param.id, { name: param.name, kind, example: param.example })
                      }
                    >
                      <SelectTrigger size="sm" aria-label={t("steward.texts.parameter-kind")} className="w-32 shrink-0">
                        <SelectValue />
                      </SelectTrigger>
                      <SelectContent>
                        {PARAMETER_KINDS.map((kind) => (
                          <SelectItem key={kind} value={kind}>
                            {kind}
                          </SelectItem>
                        ))}
                      </SelectContent>
                    </Select>
                    <Input
                      aria-label={t("steward.texts.parameter-example")}
                      placeholder={t("steward.texts.parameter-example")}
                      value={param.example}
                      className="min-w-0 flex-1"
                      onChange={(event) =>
                        updateParameter(param.id, { name: param.name, kind: param.kind, example: event.target.value })
                      }
                    />
                    <Button
                      type="button"
                      variant="ghost"
                      size="icon-sm"
                      aria-label={t("steward.document-editor.remove")}
                      onClick={() => removeParameter(param.id)}
                    >
                      <TrashIcon aria-hidden />
                    </Button>
                  </div>
                ))}
              </div>
            ) : null}
          </section>

          <BlockImpactDiff payload={impactPayload} />

          {block ? <AdminBlockVersions blockKey={block.key} /> : null}

          {save.error ? <Failure error={save.error} write /> : null}
          {remove.error ? <Failure error={remove.error} write /> : null}

          {block ? (
            <div className="flex items-center justify-end pt-2">
              <Hint tip={inUse ? t("steward.texts.block-in-use") : t("steward.texts.block-delete")}>
                <span>
                  <Button
                    type="button"
                    variant="destructive"
                    size="sm"
                    disabled={inUse || remove.isPending}
                    onClick={() => setConfirmDelete(true)}
                  >
                    <TrashIcon aria-hidden />
                    {t("steward.texts.block-delete")}
                  </Button>
                </span>
              </Hint>
            </div>
          ) : null}
        </div>
      </div>

      <SaveBar
        changes={changed ? 1 : 0}
        saving={save.isPending}
        onDiscard={() => {
          if (isNew) onCancelCreate?.()
          else {
            setDraft(baseline)
            setParamRows(block ? withParamIds(block.parameters) : [])
          }
        }}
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
              <Button type="button" variant="secondary" size="sm" disabled={!canSave} onClick={onSaveAndNext}>
                {t("steward.texts.save-and-next")}
              </Button>
            </Hint>
          ) : undefined
        }
      />

      {block ? (
        <AskThenAct
          open={confirmDelete}
          onOpenChange={setConfirmDelete}
          title={t("steward.texts.block-delete-confirm", { block: block.key })}
          description={t("steward.texts.block-delete-detail")}
          action={t("steward.texts.block-delete")}
          destructive
          acting={remove.isPending}
          act={() => {
            remove.mutate(block.key, {
              onSuccess: () => {
                setConfirmDelete(false)
                toast.success(t("steward.texts.block-deleted", { block: block.key }))
                onDeleted?.()
              },
            })
          }}
        />
      ) : null}
    </div>
  )
}

/** Converts admin-created building blocks (`snippets.*`) into workspace items under Building blocks. */
export function customBlockItemsOf(
  blocks: readonly TranslationBlock[] | undefined,
  areas: readonly Area[],
  languages: readonly Language[],
): WorkspaceItem[] {
  const customBlocks = (blocks ?? []).filter((block) => block.custom)
  if (customBlocks.length === 0) return []
  const nonEnglish = languages.filter((lang) => lang !== ENGLISH)
  const valuesArea = areas.find((area) => area.id === "VALUES") ?? {
    id: "VALUES" as const,
    label: t("steward.texts.group", { group: choice("VALUES") }),
    sections: [],
    count: customBlocks.length,
  }
  const customSection: Section = { id: "VALUES:custom", label: t("steward.texts.custom-block"), items: [] }
  return customBlocks.map((block) => {
    const missing = nonEnglish.some((lang) => !(block.texts[lang] ?? "").trim())
    const identical = nonEnglish.some(
      (lang) =>
        Boolean((block.texts[lang] ?? "").trim()) &&
        (block.texts[lang] ?? "").trim() === (block.texts[ENGLISH] ?? "").trim(),
    )
    return {
      id: block.key,
      name: block.name,
      trail: [block.key],
      customBlock: block,
      area: valuesArea,
      section: customSection,
      surface: "VALUES",
      services: [],
      itemKind: "BLOCK",
      status: { changed: false, missing, identical, fallenBack: false, draft: false },
      haystack: [block.key, block.name, ...Object.values(block.texts), valuesArea.label, customSection.label]
        .join("\n")
        .toLowerCase(),
    }
  })
}

/** Docked live preview for a custom admin building block (`snippets.*`). */
export function AdminBlockPreview({ block, language }: { block: TranslationBlock; language: Language }) {
  const rendered =
    block.examples[language] ?? block.examples[ENGLISH] ?? block.texts[language] ?? block.texts[ENGLISH] ?? ""
  return (
    <div className="flex min-w-0 flex-col gap-3">
      <div className="flex flex-col gap-1 rounded-md border border-border bg-card p-3">
        <span className="font-mono text-caption text-muted-foreground">{`{@${block.key}}`}</span>
        <p className="text-body break-words text-foreground">{rendered}</p>
      </div>
    </div>
  )
}
