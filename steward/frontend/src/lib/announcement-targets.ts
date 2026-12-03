import type { ConfigDocument } from "@/lib/api"

export const ACCESS_FILE = "discord-bot/access"

export const FALLBACK_LANGUAGES = ["en", "de"]

export type AnnouncementTargets = {
  languages: { tag: string; channel: string }[]
  /** The host environment sets `languages`, so the file's channels are not where a line lands. */
  overridden: boolean
}

function stringOf(record: Record<string, unknown>, key: string): string {
  const value = record[key]
  return typeof value === "string" ? value.trim() : ""
}

/**
 * It returns null when the file has no `languages` entries. The page then writes in {@link FALLBACK_LANGUAGES} with no channel.
 */
export function announcementTargets(document: ConfigDocument | undefined): AnnouncementTargets | null {
  if (!document) return null
  const raw = document.values.languages
  if (!Array.isArray(raw)) return null
  const languages = raw
    .filter((item): item is Record<string, unknown> => typeof item === "object" && item !== null)
    .map((section) => ({ tag: stringOf(section, "tag"), channel: stringOf(section, "announcement-channel") }))
    .filter((language) => language.tag !== "")
  if (languages.length === 0) return null
  return { languages, overridden: document.environment.includes("languages") }
}
