import { useCallback, useEffect, useMemo, useRef } from "react"
import { ArrowCounterClockwiseIcon, EraserIcon, PlusIcon, TrashIcon } from "@/components/ui/icons"

import type { MessageEntry, MessageExamples, MessageFallback, MessagePreviewTarget, TranslationStatus } from "@/lib/api"
import { withGlobalArgs } from "@/lib/documents"
import { languageName } from "@/lib/language-names"
import { ENGLISH, overrideOf, packagedOf, type Language } from "@/lib/message-text"
import { useGlyphs, useMessageCheck, useMessageExamples, useMessageSyntax, useMessageTexts } from "@/lib/queries"
import { branchesOf, formatOf, longestLength, parse } from "@/lib/rich-text"
import { previewPlacesOf, type Places } from "@/lib/text-places"
import { choice, message, t } from "@/lib/texts"
import { useDebounced } from "@/lib/use-debounced"
import { cn } from "@/lib/utils"
import { fillOf, sentOf, useWords, valuesOf } from "@/components/steward/message-editor/examples"
import { FallbackPanel, PlacePreview, type MessageDraft } from "@/components/steward/message-editor/message-editor"
import { RichField } from "@/components/steward/message-editor/rich-field"
import { LIT, useLanding, type Highlight } from "@/components/steward/settings-view"
import { Hint, StatusBadge } from "@/components/steward/status"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"

const CHECK_DELAY = 300

export type ShortTextEditorProps = {
  entry: MessageEntry
  path: string
  languages: Language[]
  colours: Record<string, string>
  draft: MessageDraft | undefined
  status?: TranslationStatus
  highlight: Highlight | null
  fallbacks: MessageFallback[]
  takingOver: boolean
  onChange: (language: Language, value: string[] | null | undefined) => void
  onTakeOver: (language: Language, texts: string[]) => void
  onActiveLanguage?: (language: Language) => void
  onErrorChange?: (error: { language: Language; message: string } | null) => void
}

/**
 * Dual-language short-text editor showing all expected languages simultaneously with length meters, inline checks,
 * and variants stacked below without document chrome or a language toggle.
 */
export function ShortTextEditor({
  entry,
  path,
  languages,
  colours,
  draft,
  status,
  highlight,
  fallbacks,
  takingOver,
  onChange,
  onTakeOver,
  onActiveLanguage,
  onErrorChange,
}: ShortTextEditorProps) {
  const ref = useLanding(highlight)
  const syntax = useMessageSyntax()
  const examples = useMessageExamples()
  const tones = useMemo(
    () => (Object.keys(colours).length > 0 ? colours : (syntax.data?.tones ?? {})),
    [colours, syntax.data],
  )
  const toneTags = useMemo(() => Object.keys(tones), [tones])
  const kinds = syntax.data?.kinds ?? {}
  const format = formatOf(entry.format)

  const englishTyped = draft?.[ENGLISH]
  const englishPackaged = packagedOf(entry, ENGLISH)
  const englishOverride = overrideOf(entry, ENGLISH)
  const englishVariants =
    englishTyped === undefined ? (englishOverride ?? englishPackaged) : (englishTyped ?? englishPackaged)
  const englishPrimary = englishVariants[0] ?? ""

  const errorsRef = useRef<Partial<Record<Language, string>>>({})
  const reportError = useCallback(
    (lang: Language, errorText: string | null) => {
      if (errorText === null) delete errorsRef.current[lang]
      else errorsRef.current[lang] = errorText
      if (!onErrorChange) return
      for (const candidate of languages) {
        const found = errorsRef.current[candidate]
        if (found !== undefined) {
          onErrorChange({ language: candidate, message: found })
          return
        }
      }
      onErrorChange(null)
    },
    [languages, onErrorChange],
  )

  useEffect(() => {
    return () => {
      errorsRef.current = {}
      onErrorChange?.(null)
    }
  }, [onErrorChange])

  return (
    <div
      ref={ref}
      className={cn(
        "flex min-w-0 scroll-mt-4 flex-col gap-5 rounded-md transition-colors duration-300",
        highlight && LIT,
      )}
    >
      {languages.map((language) => (
        <LanguageSection
          key={language}
          entry={entry}
          path={path}
          language={language}
          multiLanguage={languages.length > 1}
          englishPrimary={englishPrimary}
          format={format}
          tones={tones}
          toneTags={toneTags}
          kinds={kinds}
          examples={examples.data}
          typed={draft?.[language]}
          languageStatus={status?.languages[language]}
          fallback={fallbacks.find((candidate) => candidate.language === language)}
          takingOver={takingOver}
          onChange={(value) => onChange(language, value)}
          onTakeOver={(texts) => onTakeOver(language, texts)}
          onFocus={() => onActiveLanguage?.(language)}
          onError={reportError}
        />
      ))}
      {entry.description ? <p className="text-caption text-muted-foreground">{entry.description}</p> : null}
    </div>
  )
}

function LanguageSection({
  entry,
  path,
  language,
  multiLanguage,
  englishPrimary,
  format,
  tones,
  toneTags,
  kinds,
  examples,
  typed,
  languageStatus,
  fallback,
  takingOver,
  onChange,
  onTakeOver,
  onFocus,
  onError,
}: {
  entry: MessageEntry
  path: string
  language: Language
  multiLanguage: boolean
  englishPrimary: string
  format: ReturnType<typeof formatOf>
  tones: Record<string, string>
  toneTags: string[]
  kinds: Record<string, string[]>
  examples: MessageExamples | undefined
  typed: string[] | null | undefined
  languageStatus: TranslationStatus["languages"][string] | undefined
  fallback: MessageFallback | undefined
  takingOver: boolean
  onChange: (value: string[] | null | undefined) => void
  onTakeOver: (texts: string[]) => void
  onFocus: () => void
  onError: (language: Language, error: string | null) => void
}) {
  const words = useWords()
  const messageTexts = useMessageTexts()
  const args = useMemo(
    () => withGlobalArgs(entry.args, messageTexts.data?.globals),
    [entry.args, messageTexts.data?.globals],
  )
  const fill = fillOf(args, examples, words(language, entry.bundle))
  const packaged = packagedOf(entry, language)
  const override = overrideOf(entry, language)
  const stored = override ?? packaged
  const variants = typed === undefined ? stored : (typed ?? packaged)
  const displayVariants = variants.length === 0 ? [""] : variants
  const primaryText = displayVariants[0] ?? ""
  const runs = useMemo(() => parse(primaryText, format, toneTags), [primaryText, format, toneTags])
  const length = runs ? longestLength(runs, format, toneTags, fill) : primaryText.length
  const checked = useDebounced(typed === undefined ? null : primaryText, CHECK_DELAY)
  const check = useMessageCheck(path, entry.key, checked)
  const problems = typed === undefined ? [] : (check.data ?? [])
  const blocking = problems.find((problem) => problem.error)
  const firstError = blocking ? message(blocking.text) : null
  const hasError = firstError !== null
  useEffect(() => {
    onError(language, firstError)
    return () => onError(language, null)
  }, [language, firstError, onError])

  const liveMissing = primaryText.trim() === ""
  const liveIdentical =
    language !== ENGLISH && !liveMissing && englishPrimary.trim() !== "" && primaryText === englishPrimary

  const baseLabel = entry.name ?? entry.key
  const fieldLabel = multiLanguage ? `${baseLabel} (${language.toUpperCase()})` : baseLabel

  const writeVariant = (index: number, value: string) => {
    const next = [...displayVariants]
    next[index] = value
    onChange(next)
  }

  return (
    <section
      aria-label={languageName(language)}
      data-language={language}
      onFocusCapture={onFocus}
      className="flex min-w-0 flex-col gap-2"
    >
      <div className="flex min-w-0 flex-wrap items-center justify-between gap-2">
        <div className="flex min-w-0 items-center gap-2">
          <h3 className="text-label font-medium text-foreground">{languageName(language)}</h3>
          <Badge variant="outline" className="h-4 px-1.5 text-badge text-muted-foreground">
            {language.toUpperCase()}
          </Badge>
          {typed !== undefined ? (
            <StatusBadge tone="idle">{t("steward.texts.status", { status: choice("DRAFT") })}</StatusBadge>
          ) : null}
          {multiLanguage && liveMissing ? (
            <StatusBadge tone="warn">{t("steward.texts.status", { status: choice("MISSING") })}</StatusBadge>
          ) : null}
          {liveIdentical ? (
            <StatusBadge tone="idle">{t("steward.texts.status", { status: choice("IDENTICAL") })}</StatusBadge>
          ) : null}
          {languageStatus?.changed && typed === undefined ? (
            <StatusBadge tone="idle">{t("steward.texts.status", { status: choice("CHANGED") })}</StatusBadge>
          ) : null}
        </div>
        <div className="flex shrink-0 items-center gap-1">
          <span
            className={cn(
              "text-caption tabular-nums",
              entry.limit > 0 && length > entry.limit ? "text-destructive" : "text-muted-foreground",
            )}
          >
            {entry.limit > 0 ? `${length}/${entry.limit}` : length}
          </span>
          {typed !== undefined ? (
            <Hint tip={t("steward.settings.undo")}>
              <Button
                type="button"
                tabIndex={-1}
                variant="ghost"
                size="icon-xs"
                aria-label={t("steward.settings.undo")}
                onClick={() => onChange(undefined)}
              >
                <ArrowCounterClockwiseIcon aria-hidden />
              </Button>
            </Hint>
          ) : null}
          {override !== undefined && typed !== null ? (
            <Hint tip={t("steward.settings.reset-to-packaged")}>
              <Button
                type="button"
                tabIndex={-1}
                variant="ghost"
                size="icon-xs"
                aria-label={t("steward.settings.reset-to-packaged")}
                onClick={() => onChange(null)}
              >
                <EraserIcon aria-hidden />
              </Button>
            </Hint>
          ) : null}
        </div>
      </div>

      {fallback ? (
        <FallbackPanel
          fallback={fallback}
          format={format}
          busy={takingOver}
          onTakeOver={() => onTakeOver(fallback.override)}
        />
      ) : null}

      <div className="flex min-w-0 flex-col gap-2">
        {displayVariants.map((variantText, index) => (
          <div key={index} className="flex min-w-0 flex-col gap-1">
            <RichField
              text={variantText}
              stored={stored[index] ?? ""}
              onText={(value) => writeVariant(index, value)}
              format={format}
              args={args}
              fill={fill}
              tones={tones}
              kinds={kinds}
              label={index === 0 ? fieldLabel : `${fieldLabel} ${index + 1}`}
              language={language}
              revision={`${language}/${index}`}
              invalid={index === 0 && hasError}
              end={
                displayVariants.length > 1 ? (
                  <Hint tip={t("steward.message-editor.remove-variant")}>
                    <Button
                      type="button"
                      tabIndex={-1}
                      variant="ghost"
                      size="icon-xs"
                      aria-label={t("steward.message-editor.remove-variant")}
                      onClick={() => onChange(displayVariants.toSpliced(index, 1))}
                    >
                      <TrashIcon aria-hidden />
                    </Button>
                  </Hint>
                ) : null
              }
            />
          </div>
        ))}
        <Button
          type="button"
          tabIndex={-1}
          variant="ghost"
          size="xs"
          className="self-start text-muted-foreground"
          onClick={() => onChange([...displayVariants, primaryText])}
        >
          <PlusIcon aria-hidden />
          {t("steward.message-editor.add-variant")}
        </Button>
      </div>

      {problems.length > 0 ? (
        <ul className="flex flex-col gap-0.5 text-caption">
          {problems.map((problem, index) => (
            <li key={index} className={problem.error ? "text-destructive" : "text-warning"}>
              {message(problem.text)}
            </li>
          ))}
        </ul>
      ) : null}
    </section>
  )
}

/** Docked live preview for a short text in the selected preview language, with send-to-game/Discord actions. */
export function ShortTextPreview({
  entry,
  path,
  service,
  colours,
  places,
  draft,
  previews,
  language,
}: {
  entry: MessageEntry
  path: string
  service?: string
  colours: Record<string, string>
  places: Places
  draft: MessageDraft | undefined
  previews?: Record<string, MessagePreviewTarget>
  language: Language
}) {
  const syntax = useMessageSyntax()
  const glyphs = useGlyphs()
  const examples = useMessageExamples()
  const messageTexts = useMessageTexts()
  const words = useWords()
  const args = useMemo(
    () => withGlobalArgs(entry.args, messageTexts.data?.globals),
    [entry.args, messageTexts.data?.globals],
  )
  const tones = useMemo(
    () => (Object.keys(colours).length > 0 ? colours : (syntax.data?.tones ?? {})),
    [colours, syntax.data],
  )
  const toneTags = useMemo(() => Object.keys(tones), [tones])
  const format = formatOf(entry.format)
  const fill = fillOf(args, examples.data, words(language, entry.bundle))
  const sent = sentOf(args, examples.data)

  const typed = draft?.[language]
  const packaged = packagedOf(entry, language)
  const override = overrideOf(entry, language)
  const stored = override ?? packaged
  const variants = typed === undefined ? stored : (typed ?? packaged)
  const text = variants[0] ?? ""

  const runs = useMemo(() => parse(text, format, toneTags), [text, format, toneTags])
  const drawn =
    runs === null
      ? null
      : branchesOf(runs, format, toneTags, valuesOf(args, examples.data), words(language, entry.bundle))
  const shownAt = previewPlacesOf(entry)

  if (drawn === null) return null
  return (
    <div className="flex flex-col gap-3">
      {shownAt.map((place) => (
        <PlacePreview
          key={place ?? ""}
          place={place}
          places={places}
          target={place === undefined ? undefined : previews?.[place]}
          runs={drawn}
          fill={fill}
          glyphs={glyphs.data ?? []}
          tones={tones}
          blocked={text === ""}
          request={{ path, service, entry, language, text, fill: sent }}
        />
      ))}
    </div>
  )
}
