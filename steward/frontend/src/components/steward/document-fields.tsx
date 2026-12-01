import {
  ArrowDownIcon,
  ArrowUpIcon,
  BracketsCurlyIcon,
  LockSimpleIcon,
  PlusIcon,
  TrashIcon,
  UploadSimpleIcon,
} from "@/components/ui/icons"
import { useId, useMemo, useRef, type ReactNode } from "react"

import type { DocumentPart, DocumentProblem, DocumentValue, DocumentView, MessageArg } from "@/lib/api"
import {
  insertValue,
  readWhen,
  versionsOf,
  withVersions,
  writeWhen,
  type PartPath,
  type When,
} from "@/lib/document-edit"
import { documentNamed, type DocumentText } from "@/lib/documents"
import { languageName } from "@/lib/language-names"
import { ENGLISH, type Language } from "@/lib/message-text"
import { useMessageSyntax, useUploadImage } from "@/lib/queries"
import { choice, t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"
import { Failure } from "@/components/steward/query-state"
import { ColourControl } from "@/components/steward/colour-control"
import { Media } from "@/components/steward/message-editor/document-preview"
import { fillOf, useWords } from "@/components/steward/message-editor/examples"
import { RichField } from "@/components/steward/message-editor/rich-field"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuTrigger } from "@/components/ui/dropdown-menu"
import { Input } from "@/components/ui/input"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { Segmented } from "@/components/steward/segmented"
import { Textarea } from "@/components/ui/textarea"
import { Hint, StatusBadge, Tip } from "@/components/steward/status"

/** What every field of the editor reads: the document's values and the language edited. */
export type Context = {
  view: DocumentView
  /** The one language edited and previewed. */
  language: Language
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

/** A text in the language edited, each version a field of its own. */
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
  const { language, globals } = context
  const local = { ...context.view.declaration.values, ...context.view.slotLabels, ...values }
  const named = { ...documentNamed(context.view, globals), ...values }
  return (
    <Versions
      language={language}
      versions={versionsOf(text, language)}
      names={Object.keys(named)}
      game={context.view.game ? local : undefined}
      globals={globals}
      multiline={multiline}
      onVersions={(versions) => onText(withVersions(text, language, versions))}
    />
  )
}

function Versions({
  language,
  versions,
  names,
  game,
  globals,
  multiline,
  onVersions,
}: {
  language: Language
  versions: string[]
  names: string[]
  /** A game text's local values, which it is written with in tones, glyphs and values as the game draws it. */
  game?: Record<string, DocumentValue>
  globals: Record<string, DocumentValue>
  multiline?: boolean
  onVersions: (versions: string[]) => void
}) {
  return (
    <div className="flex min-w-0 flex-col gap-1">
      {versions.map((version, index) =>
        game ? (
          <GameVersion
            key={index}
            language={language}
            revision={`${language}/${index}`}
            source={version}
            values={game}
            globals={globals}
            onSource={(source) => onVersions(versions.map((each, at) => (at === index ? source : each)))}
            onRemove={versions.length > 1 ? () => onVersions(versions.filter((_, at) => at !== index)) : undefined}
          />
        ) : (
          <Version
            key={index}
            label={languageName(language)}
            source={version}
            names={names}
            multiline={multiline}
            onSource={(source) => onVersions(versions.map((each, at) => (at === index ? source : each)))}
            onRemove={versions.length > 1 ? () => onVersions(versions.filter((_, at) => at !== index)) : undefined}
          />
        ),
      )}
      <AddButton label={t("steward.message-editor.add-variant")} onPress={() => onVersions([...versions, ""])} />
    </div>
  )
}

/** A game text's version in the key editor's field, with the game's tones and glyphs and the document's values. */
function GameVersion({
  language,
  revision,
  source,
  values,
  globals,
  onSource,
  onRemove,
}: {
  language: Language
  revision: string
  source: string
  values: Record<string, DocumentValue>
  globals: Record<string, DocumentValue>
  onSource: (source: string) => void
  onRemove: (() => void) | undefined
}) {
  const syntax = useMessageSyntax()
  const words = useWords()
  const args = useMemo(() => argsOf(values, globals), [values, globals])
  return (
    <div className="flex min-w-0 flex-col gap-1">
      <RichField
        text={source}
        stored={source}
        onText={onSource}
        format="MINIMESSAGE"
        args={args}
        fill={fillOf(args, undefined, words(language))}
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

/** A document's local values and top-level globals as the key editor's field names them. */
export function argsOf(
  values: Record<string, DocumentValue>,
  globals: Record<string, DocumentValue> = {},
): MessageArg[] {
  const localRoles = new Set(
    Object.keys(values).map((name) => (name.includes(".") ? name.slice(0, name.indexOf(".")) : name)),
  )
  const args = Object.entries(values).map(([name, value]) => toDocumentArg(name, value, false))
  for (const [name, value] of Object.entries(globals)) {
    const role = name.includes(".") ? name.slice(0, name.indexOf(".")) : name
    if (!(name in values) && !localRoles.has(role)) {
      args.push(toDocumentArg(name, value, true))
    }
  }
  return args
}

function Version({
  label,
  source,
  names,
  multiline,
  onSource,
  onRemove,
}: {
  label: string
  source: string
  names: string[]
  multiline?: boolean
  onSource: (source: string) => void
  onRemove: (() => void) | undefined
}) {
  const field = useRef<HTMLTextAreaElement & HTMLInputElement>(null)
  const props = {
    ref: field,
    "aria-label": label,
    value: source,
    className: "min-w-0 flex-1",
    onChange: (event: { target: { value: string } }) => onSource(event.target.value),
  }
  return (
    <div className="flex min-w-0 items-start gap-1">
      {multiline ? <Textarea rows={2} {...props} /> : <Input {...props} />}
      {names.length > 0 ? (
        <DropdownMenu>
          <Hint tip={t("steward.message-editor.placeholder")}>
            <DropdownMenuTrigger asChild>
              <Button type="button" variant="ghost" size="icon-sm" aria-label={t("steward.message-editor.placeholder")}>
                <BracketsCurlyIcon aria-hidden />
              </Button>
            </DropdownMenuTrigger>
          </Hint>
          <DropdownMenuContent align="end" className="w-auto">
            {names.map((name) => (
              <DropdownMenuItem
                key={name}
                className="font-mono text-xs"
                onSelect={() => onSource(insertValue(source, name, field.current?.selectionStart ?? null))}
              >
                {name}
              </DropdownMenuItem>
            ))}
          </DropdownMenuContent>
        </DropdownMenu>
      ) : null}
      {onRemove ? (
        <IconButton label={t("steward.message-editor.remove-variant")} onPress={onRemove}>
          <TrashIcon aria-hidden />
        </IconButton>
      ) : null}
    </div>
  )
}

/** When a part, a line or a button shows: always, or by one of the document's values. */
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
  const read = readWhen(when)
  const names = Object.keys({ ...documentNamed(view, globals), ...values })
  const first = names[0]
  if (first === undefined) return null
  const value = read.mode === "ALWAYS" ? first : read.value
  const choose = (next: When) => onWhen(writeWhen(next))
  const label = t("steward.document-editor.when", { of: choice(of) })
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
                ? { mode, value, constant: read.mode === "EQUALS" ? read.constant : "" }
                : { mode: mode === "UNSET" ? "UNSET" : "SET", value },
          )
        }
      >
        <SelectTrigger size="sm" aria-label={label}>
          <SelectValue />
        </SelectTrigger>
        <SelectContent>
          {(["ALWAYS", "SET", "UNSET", "EQUALS"] as const).map((mode) => (
            <SelectItem key={mode} value={mode}>
              {t("steward.document-editor.condition", { condition: choice(mode) })}
            </SelectItem>
          ))}
        </SelectContent>
      </Select>
      {read.mode === "ALWAYS" ? null : (
        <Select value={read.value} onValueChange={(next) => choose({ ...read, value: next })}>
          <SelectTrigger size="sm" aria-label={label} className="w-36 font-mono text-xs">
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {names.map((name) => (
              <SelectItem key={name} value={name} className="font-mono text-xs">
                {name}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      )}
      {read.mode === "EQUALS" ? (
        <Input
          aria-label={t("steward.document-editor.constant")}
          value={read.constant}
          className="h-7 w-24 font-mono text-xs max-md:text-base"
          onChange={(event) => choose({ ...read, constant: event.target.value })}
        />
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
      <ColourControl id={id} value={accent ?? ""} onChange={(value) => onAccent(value || undefined)} />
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
