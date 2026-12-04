import {
  ArrowDownIcon,
  ArrowUpIcon,
  LockSimpleIcon,
  PlusIcon,
  TrashIcon,
  UploadSimpleIcon,
} from "@/components/ui/icons"
import { useEffect, useId, useMemo, useRef, type ReactNode } from "react"

import type { DocumentPart, DocumentProblem, DocumentValue, DocumentView, MessageArg } from "@/lib/api"
import { readWhen, versionsOf, withVersions, writeWhen, type PartPath, type When } from "@/lib/document-edit"
import type { DocumentText } from "@/lib/documents"
import { languageName } from "@/lib/language-names"
import { ENGLISH, type Language } from "@/lib/message-text"
import { useMessageExamples, useMessageSyntax, useUploadImage } from "@/lib/queries"
import type { Format } from "@/lib/rich-text"
import { choice, t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"
import { Failure } from "@/components/steward/query-state"
import { ColourControl, DISCORD_ACCENT_SEED } from "@/components/steward/colour-control"
import { Media } from "@/components/steward/message-editor/document-preview"
import { fillOf, useWords } from "@/components/steward/message-editor/examples"
import { RichField } from "@/components/steward/message-editor/rich-field"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { Segmented } from "@/components/steward/segmented"
import { Hint, StatusBadge, Tip } from "@/components/steward/status"

/** What every field of the editor reads: the document's values and the languages edited. */
export type Context = {
  view: DocumentView
  /** The language currently previewed and focused. */
  language: Language
  /** The languages edited simultaneously (clamped to `[en]` for English-only documents). */
  editLanguages?: readonly Language[]
  /** Called when an admin focuses a language field, syncing the docked preview language. */
  onActiveLanguage?: (language: Language) => void
  /** The global context placeholders sent once at the top of `/api/documents`. */
  globals: Record<string, DocumentValue>
  /** What the check found in the draft, each at the part it is in. */
  problems: readonly DocumentProblem[]
  /** Returns the draft with the part at `path` changed, or removed when `change` returns nothing. */
  onPart: (path: PartPath, change: (part: DocumentPart) => DocumentPart | undefined) => void
  onMove: (path: PartPath, by: -1 | 1) => void
  /** The languages the document's texts are written in, which every new text is written in too. */
  languages: readonly string[]
  /** Appends `part` inside the part at `path`, or at the top for an empty path. */
  onAdd: (path: PartPath, part: DocumentPart) => void
  /** Where the part added last sits, which starts open with every part it holds. */
  added: PartPath | undefined
  /** Path to the first text-bearing part, opened by default so Enter and Save and next land on text. */
  firstTextPath?: PartPath
  /** Part requested by jumping from a blocking error in the save bar. */
  focusPart?: { path: PartPath; seq: number } | null
}

/** An image's address, `attachment://` for a packaged one, with an upload that replaces it by a stored one. */
export function ImageField({ address, onAddress }: { address: string; onAddress: (address: string) => void }) {
  const upload = useUploadImage()
  const input = useRef<HTMLInputElement>(null)
  return (
    <div className="flex min-w-0 flex-1 flex-col gap-1">
      <div className="flex min-w-0 items-center gap-2">
        {address ? <Media url={address} className="size-10 shrink-0" /> : null}
        <Input
          aria-label={t("steward.document-editor.image")}
          value={address}
          inputMode="url"
          className="min-w-0 flex-1 font-mono text-xs max-md:text-base"
          onChange={(event) => onAddress(event.target.value)}
        />
        <IconButton
          label={t("steward.document-editor.upload")}
          disabled={upload.isPending}
          onPress={() => input.current?.click()}
        >
          <UploadSimpleIcon aria-hidden />
        </IconButton>
        <input
          ref={input}
          type="file"
          accept="image/png,image/jpeg,image/gif,image/webp"
          hidden
          onChange={(event) => {
            const file = event.target.files?.[0]
            event.target.value = ""
            if (file) upload.mutate(file, { onSuccess: (uploaded) => onAddress(uploaded.address) })
          }}
        />
      </div>
      {upload.error ? <Failure error={upload.error} write /> : null}
    </div>
  )
}

const FORMAT_TOKENS = /<[^>]+>|\{[^{}]+\}/g

/** Whether a non-English language is blank or absent while English has translatable prose. */
export function isLanguageMissing(text: DocumentText | undefined, language: Language): boolean {
  if (language === ENGLISH) return false
  const english = versionsOf(text, ENGLISH)
  if (!english.some((line) => /\p{L}/u.test(line.replace(FORMAT_TOKENS, "")))) return false
  const own = versionsOf(text, language)
  return !own.some((line) => line.trim() !== "")
}

/** Finds the path to the first text-bearing part inside `parts`, so Enter and Save and next land on text. */
export function findFirstTextPath(parts: readonly DocumentPart[], prefix: PartPath = []): PartPath | undefined {
  for (let index = 0; index < parts.length; index++) {
    const part = parts[index]
    const path = [...prefix, index]
    if (part.type === "TEXT" || part.type === "ITEM" || part.type === "LABEL") return path
    if (part.parts && part.parts.length > 0) {
      const nested = findFirstTextPath(part.parts, path)
      if (nested) return nested
    }
    if (part.items && part.items.some((item) => item.label || item.placeholder || item.option)) return path
  }
  return undefined
}

/** Returns any non-English language in `editLanguages` missing a translation inside `part`. */
export function partMissingLanguages(part: DocumentPart, editLanguages: readonly Language[]): Language[] {
  const nonEnglish = editLanguages.filter((lang) => lang !== ENGLISH)
  if (nonEnglish.length === 0) return []
  const missing = new Set<Language>()
  const check = (current: DocumentPart) => {
    for (const line of current.lines ?? []) {
      for (const lang of nonEnglish) {
        if (isLanguageMissing(line.text, lang)) missing.add(lang)
      }
    }
    for (const item of current.items ?? []) {
      for (const field of [item.label, item.placeholder, item.option]) {
        for (const lang of nonEnglish) {
          if (isLanguageMissing(field, lang)) missing.add(lang)
        }
      }
    }
    if (current.button) {
      for (const field of [current.button.label, current.button.placeholder, current.button.option]) {
        for (const lang of nonEnglish) {
          if (isLanguageMissing(field, lang)) missing.add(lang)
        }
      }
    }
    for (const child of current.parts ?? []) check(child)
  }
  check(part)
  return nonEnglish.filter((lang) => missing.has(lang))
}

/** Merges live preview problems with structured 400 save-refusal problems without duplicates. */
export function mergeProblems(
  live: readonly DocumentProblem[],
  external: readonly DocumentProblem[] | undefined,
): readonly DocumentProblem[] {
  if (!external || external.length === 0) return live
  const seen = new Set(live.map((p) => `${p.error}:${p.part.join(".")}:${p.text}`))
  const merged = [...live]
  for (const problem of external) {
    const key = `${problem.error}:${problem.part.join(".")}:${problem.text}`
    if (!seen.has(key)) {
      seen.add(key)
      merged.push(problem)
    }
  }
  return merged
}

/** A text in all edited languages simultaneously (side by side on wide screens), each version a unified rich field. */
export function TextField({
  text,
  context,
  values,
  onText,
  multiline,
}: {
  text: DocumentText | undefined
  context: Context
  /** A data list's or a select's own values, which only this text may name. */
  values?: Record<string, DocumentValue>
  onText: (text: DocumentText) => void
  multiline?: boolean
}) {
  const { globals, onActiveLanguage } = context
  const editLanguages = context.editLanguages ?? [context.language]
  const local = useMemo(
    () => ({ ...context.view.declaration.values, ...values }),
    [context.view.declaration.values, values],
  )
  const format: Format = context.view.game
    ? "MINIMESSAGE"
    : multiline && context.view.declaration.shape !== "CHANNEL_NAME"
      ? "DISCORD_MARKDOWN"
      : "PLAIN"
  if (editLanguages.length <= 1) {
    const single = editLanguages[0] ?? context.language
    return (
      <div data-language={single} onFocusCapture={() => onActiveLanguage?.(single)}>
        <Versions
          language={single}
          format={format}
          versions={versionsOf(text, single)}
          values={local}
          slotLabels={context.view.slotLabels}
          globals={globals}
          onVersions={(versions) => onText(withVersions(text, single, versions))}
        />
      </div>
    )
  }
  return (
    <div className="grid min-w-0 grid-cols-1 gap-3 @2xl:grid-cols-2">
      {editLanguages.map((lang) => {
        const missing = isLanguageMissing(text, lang)
        const langVersions = versionsOf(text, lang)
        return (
          <div
            key={lang}
            data-language={lang}
            onFocusCapture={() => onActiveLanguage?.(lang)}
            className="flex min-w-0 flex-col gap-1"
          >
            <div className="flex min-w-0 items-center justify-between gap-1.5">
              <div className="flex min-w-0 items-center gap-1.5">
                <span className="text-caption font-medium text-foreground">{languageName(lang)}</span>
                <Badge variant="outline" className="h-4 px-1.5 text-badge text-muted-foreground">
                  {lang.toUpperCase()}
                </Badge>
                {missing ? (
                  <StatusBadge tone="warn">{t("steward.texts.status", { status: choice("MISSING") })}</StatusBadge>
                ) : null}
              </div>
              {langVersions.length === 1 ? (
                <Hint tip={t("steward.message-editor.add-variant")}>
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon-xs"
                    aria-label={t("steward.message-editor.add-variant")}
                    className="shrink-0 text-muted-foreground"
                    onClick={() => onText(withVersions(text, lang, [...langVersions, ""]))}
                  >
                    <PlusIcon aria-hidden />
                  </Button>
                </Hint>
              ) : null}
            </div>
            <Versions
              language={lang}
              format={format}
              versions={langVersions}
              values={local}
              slotLabels={context.view.slotLabels}
              globals={globals}
              hideSingleAdd
              onVersions={(versions) => onText(withVersions(text, lang, versions))}
            />
          </div>
        )
      })}
    </div>
  )
}

function Versions({
  language,
  format,
  versions,
  values,
  slotLabels,
  globals,
  hideSingleAdd = false,
  onVersions,
}: {
  language: Language
  format: Format
  versions: string[]
  values: Record<string, DocumentValue>
  slotLabels: Record<string, DocumentValue>
  globals: Record<string, DocumentValue>
  hideSingleAdd?: boolean
  onVersions: (versions: string[]) => void
}) {
  return (
    <div className="flex min-w-0 flex-col gap-1">
      {versions.map((version, index) => (
        <DocumentVersion
          key={index}
          language={language}
          format={format}
          revision={`${language}/${index}`}
          source={version}
          values={values}
          slotLabels={slotLabels}
          globals={globals}
          onSource={(source) => onVersions(versions.map((each, at) => (at === index ? source : each)))}
          onRemove={versions.length > 1 ? () => onVersions(versions.filter((_, at) => at !== index)) : undefined}
        />
      ))}
      {!hideSingleAdd || versions.length > 1 ? (
        <AddButton label={t("steward.message-editor.add-variant")} onPress={() => onVersions([...versions, ""])} />
      ) : null}
    </div>
  )
}

/** One document text version in the unified `RichField`, supporting MiniMessage, Discord Markdown and plain text. */
function DocumentVersion({
  language,
  format,
  revision,
  source,
  values,
  slotLabels,
  globals,
  onSource,
  onRemove,
}: {
  language: Language
  format: Format
  revision: string
  source: string
  values: Record<string, DocumentValue>
  slotLabels: Record<string, DocumentValue>
  globals: Record<string, DocumentValue>
  onSource: (source: string) => void
  onRemove: (() => void) | undefined
}) {
  const syntax = useMessageSyntax()
  const examples = useMessageExamples()
  const words = useWords()
  const args = useMemo(() => argsOf(values, globals, slotLabels), [values, globals, slotLabels])
  const slotArgs = useMemo(() => slotLabelArgs(slotLabels), [slotLabels])
  const fill = useMemo(
    () => fillOf([...args, ...slotArgs], examples.data, words(language)),
    [args, slotArgs, examples.data, words, language],
  )
  return (
    <div data-document-text-field="true" className="flex min-w-0 flex-col gap-1">
      <RichField
        text={source}
        stored={source}
        onText={onSource}
        format={format}
        args={args}
        slotLabels={slotArgs}
        fill={fill}
        tones={syntax.data?.tones ?? {}}
        kinds={syntax.data?.kinds ?? {}}
        label={languageName(language)}
        language={language}
        revision={revision}
        end={
          onRemove ? (
            <IconButton label={t("steward.message-editor.remove-variant")} onPress={onRemove}>
              <TrashIcon aria-hidden />
            </IconButton>
          ) : null
        }
      />
    </div>
  )
}

function toDocumentArg(name: string, value: DocumentValue, global: boolean): MessageArg {
  return {
    name,
    kind: value.kind,
    type: value.type,
    global,
    example: value.example,
    action: false,
    takes: value.takes,
    exampleValue: value.exampleValue,
  }
}

/** Converts a document's button/slot label map into `MessageArg` entries for the Insert popover's Slot labels section. */
export function slotLabelArgs(slotLabels: Record<string, DocumentValue> = {}): MessageArg[] {
  return Object.entries(slotLabels).map(([name, value]) => toDocumentArg(name, value, false))
}

/**
 * A document's local values and top-level globals as the rich field names them.
 * Matches `DocumentDeclaration.named()` on the server: any global whose role prefix matches a local value or slot label
 * is omitted so the picker never offers a placeholder `DocumentCheck` would reject.
 */
export function argsOf(
  values: Record<string, DocumentValue>,
  globals: Record<string, DocumentValue> = {},
  slotLabels: Record<string, DocumentValue> = {},
): MessageArg[] {
  const localRoles = new Set<string>()
  for (const name of [...Object.keys(values), ...Object.keys(slotLabels)]) {
    const dot = name.indexOf(".")
    localRoles.add(dot < 0 ? name : name.slice(0, dot))
  }
  const args = Object.entries(values).map(([name, value]) => toDocumentArg(name, value, false))
  for (const [name, value] of Object.entries(globals)) {
    const dot = name.indexOf(".")
    const role = dot < 0 ? name : name.slice(0, dot)
    if (!(name in values) && !(name in slotLabels) && !localRoles.has(role)) {
      args.push(toDocumentArg(name, value, true))
    }
  }
  return args
}

/** Whether a document value is a valid condition key: boolean, choice, or an optional non-context local value. */
export function isConditionValue(value: DocumentValue, global: boolean): boolean {
  if (value.kind === "choice") return true
  if (global) return false
  return value.type === undefined
}

/** Returns the filtered condition entries available to `WhenField`, preserving any already-selected key. */
export function conditionValuesOf(
  view: DocumentView,
  values?: Record<string, DocumentValue>,
  globals?: Record<string, DocumentValue>,
  currentKey?: string,
): Array<[string, DocumentValue]> {
  const local: Record<string, DocumentValue> = { ...view.declaration.values, ...values }
  const entries: Array<[string, DocumentValue]> = []
  const seen = new Set<string>()

  for (const [name, value] of Object.entries(local)) {
    if (isConditionValue(value, false) || name === currentKey) {
      entries.push([name, value])
      seen.add(name)
    }
  }
  for (const [name, value] of Object.entries(globals ?? {})) {
    if (seen.has(name)) continue
    if (isConditionValue(value, true) || name === currentKey) {
      entries.push([name, value])
      seen.add(name)
    }
  }
  if (currentKey && !seen.has(currentKey)) {
    const fallback = view.slotLabels[currentKey]
    if (fallback) entries.push([currentKey, fallback])
  }
  return entries
}

/** Whether `DocumentCheck` allows `value=constant` on a value of this kind. */
function supportsEquals(value: DocumentValue | undefined): boolean {
  return value?.kind === "choice" || value?.kind === "text"
}

/** When a part, a line or a button shows: always, or by a boolean, optional or choice value. */
export function WhenField({
  view,
  of = "ITEM",
  values,
  globals,
  when,
  onWhen,
}: {
  view: DocumentView
  /** What the condition shows, named beside it, since a part's and its line's conditions stand one under the other. */
  of?: "PART" | "LINE" | "ITEM"
  /** A menu item's or label's own values, which its lines' conditions may name too. */
  values?: Record<string, DocumentValue>
  globals?: Record<string, DocumentValue>
  when: string | undefined
  onWhen: (when: string | undefined) => void
}) {
  const modeTriggerRef = useRef<HTMLButtonElement>(null)
  const focusModeRef = useRef(false)
  const read = readWhen(when)
  useEffect(() => {
    if (read.mode !== "ALWAYS" && focusModeRef.current) {
      focusModeRef.current = false
      modeTriggerRef.current?.focus()
    }
  }, [read.mode])

  const currentKey = read.mode === "ALWAYS" ? undefined : read.value
  const entries = conditionValuesOf(view, values, globals, currentKey)
  const first = entries[0]?.[0]
  if (first === undefined) return null
  const hasLocalCondition = Object.values({ ...view.declaration.values, ...values }).some((candidate) =>
    isConditionValue(candidate, false),
  )
  if (read.mode === "ALWAYS" && !hasLocalCondition) return null
  const value = read.mode === "ALWAYS" ? first : read.value
  const selected = entries.find(([name]) => name === value)?.[1]
  const canEqual = supportsEquals(selected)
  const choices = selected?.choices ?? []
  const modes: When["mode"][] =
    canEqual || read.mode === "EQUALS" ? ["ALWAYS", "SET", "UNSET", "EQUALS"] : ["ALWAYS", "SET", "UNSET"]
  const choose = (next: When) => onWhen(writeWhen(next))
  const label = t("steward.document-editor.when", { of: choice(of) })

  if (read.mode === "ALWAYS") {
    return (
      <Hint tip={label}>
        <Button
          type="button"
          variant="ghost"
          size="xs"
          className="self-start text-muted-foreground"
          onClick={() => {
            focusModeRef.current = true
            choose({ mode: "SET", value: first })
          }}
        >
          <PlusIcon aria-hidden />
          {t("steward.document-editor.add-condition")}
        </Button>
      </Hint>
    )
  }

  const handleKeyChange = (nextKey: string) => {
    const nextMeta = entries.find(([name]) => name === nextKey)?.[1]
    if (read.mode === "EQUALS") {
      if (!supportsEquals(nextMeta)) {
        choose({ mode: "SET", value: nextKey })
        return
      }
      const nextChoices = nextMeta?.choices ?? []
      const nextConstant =
        nextChoices.length > 0 && !nextChoices.includes(read.constant) ? nextChoices[0] : read.constant
      choose({ mode: "EQUALS", value: nextKey, constant: nextConstant })
      return
    }
    choose({ ...read, value: nextKey })
  }

  return (
    <span className="flex min-w-0 flex-wrap items-center gap-1" aria-label={label}>
      <span className="text-xs text-muted-foreground">{label}</span>
      <Select
        value={read.mode}
        onValueChange={(mode) =>
          choose(
            mode === "ALWAYS"
              ? { mode }
              : mode === "EQUALS"
                ? {
                    mode,
                    value,
                    constant: read.mode === "EQUALS" ? read.constant : choices.length > 0 ? choices[0] : "",
                  }
                : { mode: mode === "UNSET" ? "UNSET" : "SET", value },
          )
        }
      >
        <SelectTrigger ref={modeTriggerRef} size="sm" aria-label={label}>
          <SelectValue />
        </SelectTrigger>
        <SelectContent>
          {modes.map((mode) => (
            <SelectItem key={mode} value={mode}>
              {t("steward.document-editor.condition", { condition: choice(mode) })}
            </SelectItem>
          ))}
        </SelectContent>
      </Select>
      <Select value={read.value} onValueChange={handleKeyChange}>
        <SelectTrigger size="sm" aria-label={label} className="w-36 font-mono text-xs">
          <SelectValue />
        </SelectTrigger>
        <SelectContent>
          {entries.map(([name]) => (
            <SelectItem key={name} value={name} className="font-mono text-xs">
              {name}
            </SelectItem>
          ))}
        </SelectContent>
      </Select>
      {read.mode === "EQUALS" ? (
        choices.length > 0 ? (
          <Select value={read.constant} onValueChange={(constant) => choose({ ...read, constant })}>
            <SelectTrigger
              size="sm"
              aria-label={t("steward.document-editor.constant")}
              className="w-32 font-mono text-xs"
            >
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {(read.constant && !choices.includes(read.constant) ? [read.constant, ...choices] : choices).map(
                (option) => (
                  <SelectItem key={option} value={option} className="font-mono text-xs">
                    {option}
                  </SelectItem>
                ),
              )}
            </SelectContent>
          </Select>
        ) : (
          <Input
            aria-label={t("steward.document-editor.constant")}
            value={read.constant}
            className="h-7 w-24 font-mono text-xs max-md:text-base"
            onChange={(event) => choose({ ...read, constant: event.target.value })}
          />
        )
      ) : null}
    </span>
  )
}

export function AccentField({
  accent,
  onAccent,
}: {
  accent: string | undefined
  onAccent: (accent: string | undefined) => void
}) {
  const id = useId()
  return (
    <div className="flex min-w-0 flex-col gap-1">
      <label htmlFor={id} className="text-xs text-muted-foreground">
        {t("steward.document-editor.accent")}
      </label>
      <ColourControl
        id={id}
        value={accent ?? ""}
        optional={{ seed: DISCORD_ACCENT_SEED, clearLabel: t("steward.document-editor.clear-accent") }}
        onChange={(value) => {
          const hex = value.trim()
          onAccent(/^#[0-9a-f]{6}$/i.test(hex) ? hex.toLowerCase() : hex || undefined)
        }}
      />
    </div>
  )
}

export function CodeMark({ slot }: { slot: string }) {
  return (
    <Tip content={t("steward.document-editor.code")} className="shrink-0">
      <Badge variant="outline" className="font-mono text-badge">
        {slot}
      </Badge>
    </Tip>
  )
}

export function Labelled({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="flex min-w-0 flex-col gap-1">
      <span className="text-xs text-muted-foreground">{label}</span>
      {children}
    </div>
  )
}

export function IconButton({
  label,
  disabled,
  onPress,
  children,
}: {
  label: string
  disabled?: boolean
  onPress: () => void
  children: ReactNode
}) {
  return (
    <Button type="button" variant="ghost" size="icon-sm" aria-label={label} disabled={disabled} onClick={onPress}>
      {children}
    </Button>
  )
}

export function AddButton({ label, onPress }: { label: string; onPress: () => void }) {
  return (
    <Button type="button" variant="ghost" size="xs" className="self-start" onClick={onPress}>
      <PlusIcon aria-hidden />
      {label}
    </Button>
  )
}

/** The lock of a part or button the code needs, which stays. */
export function Required() {
  return (
    <Tip content={t("steward.document-editor.required")} className="size-7 shrink-0 items-center justify-center">
      <LockSimpleIcon aria-label={t("steward.document-editor.required")} className="size-4 text-muted-foreground" />
    </Tip>
  )
}

/** The language edited and previewed, one at a time, with a clear selected state. */
export function LanguageToggle({
  languages,
  language,
  onLanguage,
}: {
  languages: string[]
  language: Language
  onLanguage: (language: Language) => void
}) {
  if (languages.length < 2) return null
  const ordered = [ENGLISH, ...languages.filter((each) => each !== ENGLISH)]
  return (
    <Segmented
      value={language}
      onChange={onLanguage}
      ariaLabel={t("steward.document-editor.language")}
      options={ordered.map((each) => ({
        value: each,
        label: (
          <Hint tip={languageName(each)}>
            <span>{each.toUpperCase()}</span>
          </Hint>
        ),
      }))}
    />
  )
}

export function Images({
  part,
  most,
  set,
}: {
  part: DocumentPart
  most: number
  set: (change: (part: DocumentPart) => DocumentPart | undefined) => void
}) {
  const media = part.media ?? []
  return (
    <>
      {media.map((address, index) => (
        <div key={index} className="flex min-w-0 items-start gap-1">
          <ImageField
            address={address}
            onAddress={(next) => set((it) => ({ ...it, media: media.map((each, at) => (at === index ? next : each)) }))}
          />
          {media.length > 1 ? (
            <IconButton
              label={t("steward.document-editor.remove")}
              onPress={() => set((it) => ({ ...it, media: media.filter((_, at) => at !== index) }))}
            >
              <TrashIcon aria-hidden />
            </IconButton>
          ) : null}
        </div>
      ))}
      {media.length < most ? (
        <AddButton
          label={t("steward.document-editor.add-image")}
          onPress={() => set((it) => ({ ...it, media: [...media, ""] }))}
        />
      ) : null}
    </>
  )
}

export function Move({ first, last, onMove }: { first: boolean; last: boolean; onMove: (by: -1 | 1) => void }) {
  return (
    <>
      <IconButton label={t("steward.document-editor.move-up")} disabled={first} onPress={() => onMove(-1)}>
        <ArrowUpIcon aria-hidden />
      </IconButton>
      <IconButton label={t("steward.document-editor.move-down")} disabled={last} onPress={() => onMove(1)}>
        <ArrowDownIcon aria-hidden />
      </IconButton>
    </>
  )
}

/** Whether an admin changed the document, and whether a release changed the packaged one since. */
export function DocumentMarks({ view }: { view: DocumentView }) {
  return (
    <>
      {view.game ? (
        <span className="flex flex-wrap gap-1">
          {view.services.map((service) => (
            <Badge key={service} variant="outline" className="h-4 px-1.5 text-badge text-muted-foreground">
              {serviceTitle(service)}
            </Badge>
          ))}
        </span>
      ) : null}
      {view.declaration.englishOnly ? (
        <Hint tip={t("steward.document-editor.english-only-note")}>
          <Badge variant="outline" className="shrink-0 text-muted-foreground">
            {t("steward.document-editor.english-only")}
          </Badge>
        </Hint>
      ) : null}
      {view.written ? <StatusBadge tone="idle">{t("steward.document-editor.changed")}</StatusBadge> : null}
      {view.written && view.outdated ? (
        <StatusBadge tone="warn">{t("steward.document-editor.outdated")}</StatusBadge>
      ) : null}
    </>
  )
}
