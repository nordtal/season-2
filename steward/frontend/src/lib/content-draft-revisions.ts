import { draftValue, setDraftValue } from "@/lib/drafts"

/** Retains the revision read before editing one item in a shared draft file. */
export function editContentDraft(file: string, key: string, value: unknown, revision: string | undefined) {
  const clean = draftValue(file, key) === undefined
  if (value === undefined || clean || draftValue(revisionsOf(file), key) === undefined) {
    setDraftValue(revisionsOf(file), key, value === undefined ? undefined : revision)
  }
  setDraftValue(file, key, value)
}

export function contentDraftRevision(file: string, key: string): string | undefined {
  if (draftValue(file, key) === undefined) return undefined
  const revision = draftValue(revisionsOf(file), key)
  return typeof revision === "string" ? revision : undefined
}

export function advanceContentDraftRevision(file: string, key: string, saved: string | undefined) {
  setDraftValue(revisionsOf(file), key, draftValue(file, key) === undefined ? undefined : saved)
}

function revisionsOf(file: string): string {
  return `${file}-revisions`
}
