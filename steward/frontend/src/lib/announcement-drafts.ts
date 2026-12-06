import type { Document } from "@/lib/api"
import { useDraftScope } from "@/lib/draft-scope"
import { clearSavedDraft, draftValue, setDraftValue, useDraft } from "@/lib/drafts"
import { t } from "@/lib/texts"

/**
 * Unsaved edits for announcement drafts, live edits of sent announcements and announcement templates, persisted in
 * `lib/drafts.ts` so edits survive route switches and browser reloads.
 */
export const ANNOUNCEMENTS_FILE = "announcements"

export type StoredAnnouncementDraft = {
  document: Document
  revision?: string
  channels: Record<string, string>
}

export type StoredSentEdit = {
  document: Document
  revision?: string
}

export type StoredTemplateDraft = {
  name: string
  document: Document
  revision?: string
}

type AnnouncementDraftEntry = StoredAnnouncementDraft | StoredSentEdit | StoredTemplateDraft

function isDocument(value: unknown): value is Document {
  return typeof value === "object" && value !== null && "parts" in value && Array.isArray(value.parts)
}

function isStringRecord(value: unknown): value is Record<string, string> {
  return (
    typeof value === "object" &&
    value !== null &&
    !Array.isArray(value) &&
    Object.values(value).every((entry) => typeof entry === "string")
  )
}

function isStoredDraft(value: unknown): value is StoredAnnouncementDraft {
  return (
    typeof value === "object" &&
    value !== null &&
    "document" in value &&
    "channels" in value &&
    isDocument(value.document) &&
    isStringRecord(value.channels)
  )
}

function isStoredSentEdit(value: unknown): value is StoredSentEdit {
  return (
    typeof value === "object" &&
    value !== null &&
    "document" in value &&
    !("channels" in value) &&
    !("name" in value) &&
    isDocument(value.document)
  )
}

function isStoredTemplateDraft(value: unknown): value is StoredTemplateDraft {
  return (
    typeof value === "object" &&
    value !== null &&
    "name" in value &&
    "document" in value &&
    typeof value.name === "string" &&
    isDocument(value.document)
  )
}

function isEntryRecord(value: unknown): value is Record<string, AnnouncementDraftEntry> {
  return (
    typeof value === "object" &&
    value !== null &&
    Object.values(value).every(
      (entry) => isStoredDraft(entry) || isStoredSentEdit(entry) || isStoredTemplateDraft(entry),
    )
  )
}

export function announcementDraftKey(id: number): string {
  return `draft:${id}`
}

export function sentAnnouncementDraftKey(id: number): string {
  return `sent:${id}`
}

export function templateDraftKey(id: number): string {
  return `template:${id}`
}

export function useAnnouncementDraftMap(): Record<string, AnnouncementDraftEntry> {
  return useDraft<AnnouncementDraftEntry>(ANNOUNCEMENTS_FILE, isEntryRecord)
}

export function useAnnouncementDraft(id: number): StoredAnnouncementDraft | undefined {
  const entry = useAnnouncementDraftMap()[announcementDraftKey(id)]
  return isStoredDraft(entry) ? entry : undefined
}

export function setAnnouncementDraft(id: number, draft: StoredAnnouncementDraft | undefined) {
  setDraftValue(ANNOUNCEMENTS_FILE, announcementDraftKey(id), draft)
}

/** Advances a stored draft's base revision after a schedule change bumps the server revision. */
export function updateAnnouncementDraftRevision(id: number, previous: string, next: string) {
  const key = announcementDraftKey(id)
  const current = draftValue(ANNOUNCEMENTS_FILE, key)
  if (!isStoredDraft(current)) return
  if (current.revision === undefined || current.revision === previous) {
    setDraftValue(ANNOUNCEMENTS_FILE, key, { ...current, revision: next })
  }
}

export function useSentAnnouncementDraft(id: number): StoredSentEdit | undefined {
  const entry = useAnnouncementDraftMap()[sentAnnouncementDraftKey(id)]
  return isStoredSentEdit(entry) ? entry : undefined
}

export function setSentAnnouncementDraft(id: number, draft: StoredSentEdit | undefined) {
  setDraftValue(ANNOUNCEMENTS_FILE, sentAnnouncementDraftKey(id), draft)
}

export function useTemplateDraft(id: number): StoredTemplateDraft | undefined {
  const entry = useAnnouncementDraftMap()[templateDraftKey(id)]
  return isStoredTemplateDraft(entry) ? entry : undefined
}

export function setTemplateDraft(id: number, draft: StoredTemplateDraft | undefined) {
  setDraftValue(ANNOUNCEMENTS_FILE, templateDraftKey(id), draft)
}

export function clearSavedAnnouncementDraft(key: string, snapshot: AnnouncementDraftEntry | undefined): boolean {
  clearSavedDraft(ANNOUNCEMENTS_FILE, { [key]: snapshot })
  return draftValue(ANNOUNCEMENTS_FILE, key) === undefined
}

/** Registers an open announcement's draft, so the shell's Ctrl+S saves it and its page shows it as unsaved. */
export function useAnnouncementScope(changed: boolean, save: () => void, discard: () => void) {
  return useDraftScope({
    files: [ANNOUNCEMENTS_FILE],
    label: t("steward.shell.page", { page: "announcements" }),
    changes: changed ? 1 : 0,
    errors: [],
    save,
    discard,
  })
}
