import { PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useCallback, useEffect, useId, useMemo, useRef, useState, type RefObject } from "react"
import { toast } from "sonner"

import type { AdminBlock, AdminBlockDraft, MessageArg, Parameter, TranslationBlock } from "@/lib/api"
import { notify } from "@/lib/notify"
import { clearSavedDraft, setDraftValue, useDraft } from "@/lib/drafts"
import { languageName } from "@/lib/language-names"
import { ENGLISH, type Language } from "@/lib/message-text"
import {
  useDeleteTranslationBlock,
  useMessageChanges,
  useMessageExamples,
  useMessageSyntax,
  useSaveTranslationBlock,
  useTranslationBlocks,
} from "@/lib/queries"
import { choice, t } from "@/lib/texts"
import type { Area, Section } from "@/lib/translation-items"
import type { WorkspaceItem } from "@/components/steward/translations-list"
import { AskThenAct } from "@/components/steward/ask-then-act"
import {
  AdminBlockVersions,
  BlockImpactDiff,
  BlockUsageInspector,
  blockUseCount,
} from "@/components/steward/building-block-panels"
import type { DocumentSaveHandle } from "@/components/steward/document-save-bar"
import { ShortcutKeys } from "@/components/steward/kbd"
import { parseBlockRef, resolveBlockPreview } from "@/components/steward/message-editor/block-utils"
import { fillOf, useWords } from "@/components/steward/message-editor/examples"
import { RichField } from "@/components/steward/message-editor/rich-field"
import { Failure } from "@/components/steward/query-state"
import { SaveBar } from "@/components/steward/save-bar"
import { Hint, StatusBadge } from "@/components/steward/status"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"

export {
  AdminBlockVersions,
  BlockImpactDiff,
  BlockUsageInspector,
  PackagedBlockVersions,
} from "@/components/steward/building-block-panels"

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
export const ADMIN_BLOCKS_FILE = "translation-blocks"
const NEW_BLOCK_DRAFT_KEY = "__new__"

type StoredAdminBlockDraft = {
  slug?: string
  revision?: string
  draft: AdminBlockDraft
}

function isStoredAdminBlockDraft(value: unknown): value is StoredAdminBlockDraft {
  if (typeof value !== "object" || value === null || !("draft" in value)) return false
  const draft = value.draft
  if (typeof draft !== "object" || draft === null || !("name" in draft) || !("texts" in draft)) return false
  return typeof draft.name === "string" && typeof draft.texts === "object" && draft.texts !== null
}

function isAdminBlockDraftRecord(value: unknown): value is Record<string, StoredAdminBlockDraft> {
  return typeof value === "object" && value !== null && Object.values(value).every(isStoredAdminBlockDraft)
}

/** Returns all unsaved admin building block drafts keyed by block key (or `__new__` for the new-block form). */
export function useAdminBlockDrafts(): Record<string, StoredAdminBlockDraft> {
  return useDraft<StoredAdminBlockDraft>(ADMIN_BLOCKS_FILE, isAdminBlockDraftRecord)
}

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

/**
 * Why a block edit may not be saved yet: its effect on the content that uses it is still being read, or it breaks a
 * field the impact panel lists, named by its user and language. Null when the save may go ahead.
 */
export function blockedSave(
  checked: boolean,
  impact: Pick<ReturnType<typeof useMessageChanges>, "data" | "isFetching" | "isPlaceholderData">,
): string | null {
  if (!checked) return null
  if (impact.data === undefined || impact.isFetching || impact.isPlaceholderData) {
    return t("steward.texts.block-checking")
  }
  const own = impact.data.issues[0]
  if (own !== undefined) return t("steward.texts.block-broken", { issue: own })
  const broken = impact.data.impacts.find((item) => item.issues.length > 0)
  if (broken === undefined) return null
  return t("steward.texts.block-breaks", {
    consumer: broken.label,
    language: broken.language.toUpperCase(),
    issue: broken.issues[0] ?? "",
  })
}

/**
 * Unified editor for creating or editing an admin-defined building block (`snippets.*`) with EN/DE RichField inputs,
 * inline validation, optional placeholders, live impact diff, usage inspector, version history, and delete.
 */
export function AdminBlockEditor({
  block,
  languages,
  onActiveLanguage,
  onDraftChange,
  onSaved,
  onDeleted,
  onCancelCreate,
  onSaveAndNext,
  saveHandleRef,
  resolveLabel,
  onOpenId,
  resolveAnnouncementLabel,
  resolveTemplateLabel,
}: {
  /** Undefined when creating a new standalone admin block. */
  block: TranslationBlock | undefined
  languages: readonly Language[]
  onActiveLanguage?: (language: Language) => void
  /** Reports unsaved edits for the docked live preview, or null when clean. */
  onDraftChange?: (draft: AdminBlockDraft | null) => void
  onSaved: (savedKey: string) => void
  onDeleted?: () => void
  onCancelCreate?: () => void
  onSaveAndNext?: () => void
  saveHandleRef?: RefObject<DocumentSaveHandle | null>
  resolveLabel: (id: string) => string
  onOpenId: (id: string, language?: Language) => void
  resolveAnnouncementLabel?: (id: number) => string
  resolveTemplateLabel?: (id: number) => string
}) {
  const isNew = block === undefined
  const orderedLanguages = useMemo(() => [...new Set([ENGLISH, ...languages])], [languages])
  const draftKey = isNew ? NEW_BLOCK_DRAFT_KEY : block.key
  const storedDrafts = useAdminBlockDrafts()
  const storedEntry = storedDrafts[draftKey]
  const revision = storedEntry?.revision ?? block?.revision ?? undefined
  const baseline = useMemo(
    () => (block ? draftFromBlock(block, orderedLanguages) : emptyDraft(orderedLanguages)),
    [block, orderedLanguages],
  )
  const slug = isNew ? (storedEntry?.slug ?? "") : ""
  const draft = storedEntry?.draft ?? baseline
  const [paramRows, setParamRows] = useState<ParameterRow[]>(() => withParamIds(draft.parameters ?? []))
  const [touched, setTouched] = useState({ key: false, name: false, english: false })
  const [submitted, setSubmitted] = useState(false)
  const [syncedKey, setSyncedKey] = useState(draftKey)
  if (draftKey !== syncedKey) {
    setSyncedKey(draftKey)
    setParamRows(withParamIds(draft.parameters ?? []))
    setTouched({ key: false, name: false, english: false })
    setSubmitted(false)
  }
  const [confirmDelete, setConfirmDelete] = useState(false)
  const save = useSaveTranslationBlock()

  const persistDraft = useCallback(
    (nextDraft: AdminBlockDraft, nextSlug = slug) => {
      const dirty = isNew
        ? nextSlug.trim() !== "" ||
          nextDraft.name.trim() !== "" ||
          (nextDraft.parameters ?? []).length > 0 ||
          Object.values(nextDraft.texts).some((value) => value.trim() !== "")
        : JSON.stringify(nextDraft) !== JSON.stringify(baseline)
      if (!dirty && !save.isPending) {
        setDraftValue(ADMIN_BLOCKS_FILE, draftKey, undefined)
      } else {
        setDraftValue(
          ADMIN_BLOCKS_FILE,
          draftKey,
          isNew ? { slug: nextSlug, draft: nextDraft } : { draft: nextDraft, revision },
        )
      }
    },
    [baseline, draftKey, isNew, slug, save.isPending, revision],
  )

  const onDraftChangeRef = useRef(onDraftChange)
  useEffect(() => {
    onDraftChangeRef.current = onDraftChange
  })

  const syntax = useMessageSyntax()
  const examples = useMessageExamples()
  const words = useWords()
  const remove = useDeleteTranslationBlock()

  const fullKey = isNew ? `${KEY_PREFIX}${slug.trim().toLowerCase()}` : block.key
  const changed = isNew
    ? slug.trim() !== "" ||
      draft.name.trim() !== "" ||
      (draft.parameters ?? []).length > 0 ||
      Object.values(draft.texts).some((value) => value.trim() !== "")
    : JSON.stringify(draft) !== JSON.stringify(baseline)

  useEffect(() => {
    onDraftChangeRef.current?.(changed ? draft : null)
  }, [changed, draft])
  const validKey = fullKey.length <= ADMIN_BLOCK_MAX_KEY && ADMIN_BLOCK_KEY.test(fullKey)
  const hasEnglish = (draft.texts[ENGLISH] ?? "").trim() !== ""
  const hasName = draft.name.trim() !== ""
  const keyError = isNew && !validKey ? t("steward.texts.block-key-invalid") : null
  const nameError = !hasName ? t("steward.texts.block-name-required") : null
  const englishError = !hasEnglish ? t("steward.texts.block-english-required") : null
  const showKeyError = (touched.key || submitted) && keyError !== null
  const showNameError = (touched.name || submitted) && nameError !== null
  const showEnglishError = (touched.english || submitted) && englishError !== null
  const firstError = keyError ?? nameError ?? englishError
  const visibleError =
    (showKeyError ? keyError : null) ?? (showNameError ? nameError : null) ?? (showEnglishError ? englishError : null)
  const canSaveFields = firstError === null && changed && !save.isPending

  const blockArgs = useMemo<MessageArg[]>(
    () =>
      paramRows
        .filter((param) => param.name.trim() !== "")
        .map((param) => ({
          name: param.name.trim(),
          kind: param.kind,
          global: false,
          action: false,
          example: param.example || undefined,
        })),
    [paramRows],
  )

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
    persistDraft({
      ...draft,
      parameters: rows.map(({ name, kind, example }) => ({ name, kind, example })),
    })
  }
  const updateParameter = (id: number, next: Parameter) =>
    syncParameters(paramRows.map((row) => (row.id === id ? { ...next, id } : row)))
  const removeParameter = (id: number) => syncParameters(paramRows.filter((row) => row.id !== id))
  const addParameter = () => syncParameters([...paramRows, { id: nextParamId++, name: "", kind: "text", example: "" }])

  const useCount = block === undefined ? 0 : blockUseCount(block.uses)
  const inUse = useCount > 0
  const inUseId = useId()
  const impact = useMessageChanges(impactPayload)
  const saveBlock = blockedSave(impactPayload !== null, impact)

  const canSave = canSaveFields && saveBlock === null
  const submit = useCallback(
    (onDone?: () => void) => {
      setSubmitted(true)
      if (!canSave) return
      save.mutate(
        { key: fullKey, draft, revision },
        {
          onSuccess: () => {
            clearSavedDraft(ADMIN_BLOCKS_FILE, { [draftKey]: storedEntry })
            notify.saved(t("steward.texts.block-saved", { block: fullKey }))
            onSaved(fullKey)
            onDone?.()
          },
        },
      )
    },
    [canSave, save, fullKey, draft, draftKey, storedEntry, onSaved, revision],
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
      <div data-slot="translations-editor-scroll" className="@container min-h-0 flex-1 overflow-y-auto p-4">
        <div className="flex min-w-0 flex-col gap-4">
          {block ? (
            <BlockUsageInspector
              uses={block.uses}
              resolveLabel={resolveLabel}
              onOpenId={onOpenId}
              resolveAnnouncementLabel={resolveAnnouncementLabel}
              resolveTemplateLabel={resolveTemplateLabel}
            />
          ) : null}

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
                      aria-invalid={showKeyError ? true : undefined}
                      className="font-mono text-caption"
                      onBlur={() => setTouched((current) => ({ ...current, key: true }))}
                      onChange={(event) => {
                        persistDraft(draft, event.target.value)
                        if (event.target.value !== "") setTouched((current) => ({ ...current, key: true }))
                      }}
                    />
                  </div>
                  {showKeyError ? (
                    <p role="alert" className="text-caption text-destructive">
                      {keyError}
                    </p>
                  ) : null}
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
                aria-invalid={showNameError ? true : undefined}
                onBlur={() => setTouched((current) => ({ ...current, name: true }))}
                onChange={(event) => persistDraft({ ...draft, name: event.target.value })}
              />
              {showNameError ? (
                <p role="alert" className="text-caption text-destructive">
                  {nameError}
                </p>
              ) : null}
            </div>
          </div>

          <div className="grid grid-cols-1 gap-3 @2xl:grid-cols-2">
            {orderedLanguages.map((lang) => {
              const value = draft.texts[lang] ?? ""
              const storedValue = baseline.texts[lang] ?? ""
              const missing = lang !== ENGLISH && (draft.texts[ENGLISH] ?? "").trim() !== "" && value.trim() === ""
              const fill = fillOf(blockArgs, examples.data, words(lang))
              return (
                <section
                  key={lang}
                  aria-label={languageName(lang)}
                  data-language={lang}
                  onFocusCapture={() => onActiveLanguage?.(lang)}
                  onBlurCapture={(event) => {
                    if (lang === ENGLISH && !event.currentTarget.contains(event.relatedTarget)) {
                      setTouched((current) => ({ ...current, english: true }))
                    }
                  }}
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
                  <RichField
                    text={value}
                    stored={storedValue}
                    onText={(next) =>
                      persistDraft({
                        ...draft,
                        texts: { ...draft.texts, [lang]: next },
                      })
                    }
                    format="PLAIN"
                    args={blockArgs}
                    fill={fill}
                    tones={syntax.data?.tones ?? {}}
                    kinds={syntax.data?.kinds ?? {}}
                    label={`${draft.name || fullKey} (${lang.toUpperCase()})`}
                    language={lang}
                    revision={`${block?.key ?? "new"}/${lang}`}
                    invalid={lang === ENGLISH && showEnglishError}
                  />
                  {lang === ENGLISH && showEnglishError ? (
                    <p role="alert" className="text-caption text-destructive">
                      {englishError}
                    </p>
                  ) : null}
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

          <BlockImpactDiff payload={impactPayload} impact={impact} />

          {block ? <AdminBlockVersions blockKey={block.key} revision={block.revision ?? undefined} /> : null}

          {save.error ? <Failure error={save.error} write /> : null}
          {remove.error ? <Failure error={remove.error} write /> : null}

          {block ? (
            <div className="flex flex-wrap items-center justify-end gap-2 pt-2">
              {inUse ? (
                <p id={inUseId} className="text-caption text-muted-foreground">
                  {t("steward.texts.block-in-use", { count: useCount })}
                </p>
              ) : null}
              <Button
                type="button"
                variant="destructive"
                size="sm"
                disabled={inUse || remove.isPending}
                aria-describedby={inUse ? inUseId : undefined}
                onClick={() => setConfirmDelete(true)}
              >
                <TrashIcon aria-hidden />
                {t("steward.texts.block-delete")}
              </Button>
            </div>
          ) : null}
        </div>
      </div>

      <SaveBar
        scope={{ files: [ADMIN_BLOCKS_FILE], label: t("steward.shell.page", { page: "translations" }) }}
        changes={changed ? 1 : 0}
        saving={save.isPending}
        error={visibleError ?? (changed ? saveBlock : null)}
        onDiscard={() => {
          setDraftValue(ADMIN_BLOCKS_FILE, draftKey, undefined)
          if (isNew) onCancelCreate?.()
          else {
            setParamRows(block ? withParamIds(block.parameters) : [])
            setTouched({ key: false, name: false, english: false })
            setSubmitted(false)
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
            if (!block.revision) return
            remove.mutate(
              { key: block.key, revision: block.revision },
              {
                onSuccess: () => {
                  setDraftValue(ADMIN_BLOCKS_FILE, block.key, undefined)
                  setConfirmDelete(false)
                  toast.success(t("steward.texts.block-deleted", { block: block.key }))
                  onDeleted?.()
                },
              },
            )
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
  draftKeys?: ReadonlySet<string>,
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
      status: { changed: false, missing, identical, fallenBack: false, draft: Boolean(draftKeys?.has(block.key)) },
      haystack: [block.key, block.name, ...Object.values(block.texts), valuesArea.label, customSection.label]
        .join("\n")
        .toLowerCase(),
    }
  })
}

const LIVE_TOKEN = /\{(?:[^{}]|\{[^{}]*\})+\}/g

function renderBlockDraft(
  source: string,
  parameters: readonly Parameter[],
  blocks: readonly TranslationBlock[],
  language: Language,
): string {
  const examples = new Map(parameters.filter((p) => p.name.trim() !== "").map((p) => [p.name.trim(), p.example]))
  return source.replace(LIVE_TOKEN, (raw) => {
    const ref = parseBlockRef(raw)
    if (ref) {
      const target = blocks.find((candidate) => candidate.key === ref.key)
      if (target) return resolveBlockPreview(target, ref.bindings, language)
      return raw
    }
    const inner = raw.slice(1, -1)
    const name = inner.split(",")[0]?.trim() ?? ""
    const example = examples.get(name)
    return example && example.trim() !== "" ? example : raw
  })
}

/** Docked live preview for a custom admin building block (`snippets.*`), updating live from unsaved drafts. */
export function AdminBlockPreview({
  block,
  draft,
  language,
}: {
  block: TranslationBlock
  draft?: AdminBlockDraft
  language: Language
}) {
  const catalog = useTranslationBlocks()
  const missing = language !== ENGLISH && ((draft ?? block).texts[language] ?? "").trim() === ""
  const rendered = useMemo(() => {
    if (draft) {
      const raw = (missing ? draft.texts[ENGLISH] : draft.texts[language]) ?? ""
      return renderBlockDraft(raw, draft.parameters ?? [], catalog.data?.blocks ?? [], language)
    }
    const shown = missing ? ENGLISH : language
    return (
      [block.examples[shown], block.texts[shown], block.examples[ENGLISH], block.texts[ENGLISH]].find(Boolean) ?? ""
    )
  }, [block, draft, catalog.data?.blocks, language, missing])

  return (
    <div className="flex min-w-0 flex-col gap-3">
      {missing ? (
        <p role="status" className="text-caption text-warning">
          {t("steward.texts.block-missing-language", { language: languageName(language) })}
        </p>
      ) : null}
      <div className="flex flex-col gap-1 rounded-md border border-border bg-card p-3">
        <span className="font-mono text-caption text-muted-foreground">{`{@${block.key}}`}</span>
        <p className="text-body break-words whitespace-pre-wrap text-foreground">{rendered}</p>
      </div>
    </div>
  )
}
