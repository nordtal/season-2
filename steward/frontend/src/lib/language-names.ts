/** The fixed language tags the network supports. */
export const SUPPORTED_LANGUAGES = ["en", "de"] as const

/** Membership set for `SUPPORTED_LANGUAGES`. */
export const SUPPORTED_LANGUAGE_SET: ReadonlySet<string> = new Set(SUPPORTED_LANGUAGES)

/** Names a language tag's language in itself, capitalised, or its language subtag when `Intl` has no name, as the server's `Locales.ownName` does. A tag `Intl` cannot read is shown as itself. */
export function languageName(tag: string): string {
  try {
    const language = new Intl.Locale(tag).language
    const own = new Intl.DisplayNames([tag], { type: "language" }).of(language) ?? language
    return own === language ? language : own.charAt(0).toLocaleUpperCase(tag) + own.slice(1)
  } catch {
    return tag
  }
}

/** Names a language tag in English (for example `de` to `German`) for English UI labels. */
export function englishLanguageName(tag: string): string {
  try {
    const language = new Intl.Locale(tag).language
    const name = new Intl.DisplayNames(["en"], { type: "language" }).of(language) ?? language
    return name === language ? language : name.charAt(0).toLocaleUpperCase("en") + name.slice(1)
  } catch {
    return tag
  }
}
