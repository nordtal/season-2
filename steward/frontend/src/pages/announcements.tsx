import { useCallback } from "react"
import { useNavigate, useSearch } from "@tanstack/react-router"

import { t } from "@/lib/texts"
import { PAGE_GAP } from "@/app/frames"
import { Announcements, type AnnouncementSelection } from "@/components/steward/announcements"
import { PageHead } from "@/components/steward/page-head"

/** What `/announcements` keeps in its URL: either an announcement id or a template id (`base` for `discord/announcement`). */
export type AnnouncementsSearch = {
  announcement?: number
  template?: number | "base"
  field?: string
  lang?: string
}

function parsePositiveId(value: unknown): number | undefined {
  if (typeof value === "number" && Number.isSafeInteger(value) && value > 0) return value
  if (typeof value === "string" && /^\d+$/.test(value)) {
    const parsed = Number(value)
    if (Number.isSafeInteger(parsed) && parsed > 0) return parsed
  }
  return undefined
}

export function announcementsSearch(search: Record<string, unknown>): AnnouncementsSearch {
  const answer: AnnouncementsSearch = {}
  if (typeof search.field === "string" && /^(?:parts\/\d+)+(?:\/[a-z-]+(?:\/\d+)?)*/.test(search.field)) {
    answer.field = search.field
  }
  if (typeof search.lang === "string" && /^[a-z]{2,3}(?:-[a-z0-9]+)*$/.test(search.lang)) answer.lang = search.lang
  const announcement = parsePositiveId(search.announcement)
  if (announcement !== undefined) {
    answer.announcement = announcement
    return answer
  }
  if (search.template === "base") {
    answer.template = "base"
    return answer
  }
  const template = parsePositiveId(search.template)
  if (template !== undefined) {
    answer.template = template
  }
  return answer
}

function selectionOf(search: AnnouncementsSearch): AnnouncementSelection | undefined {
  if (search.announcement !== undefined) return { kind: "announcement", id: search.announcement }
  if (search.template === "base") return { kind: "base" }
  if (search.template !== undefined) return { kind: "template", id: search.template }
  return undefined
}

function searchOf(selection: AnnouncementSelection | undefined): AnnouncementsSearch {
  if (!selection) return {}
  if (selection.kind === "announcement") return { announcement: selection.id }
  if (selection.kind === "base") return { template: "base" }
  return { template: selection.id }
}

/** Top-level Announcements workspace under Content. */
export function AnnouncementsPage() {
  const search = useSearch({ from: "/announcements" })
  const navigate = useNavigate({ from: "/announcements" })
  const onSelect = useCallback(
    (next: AnnouncementSelection | undefined, replace?: boolean) => void navigate({ search: searchOf(next), replace }),
    [navigate],
  )
  return (
    <div data-viewport-frame="" className={`flex min-h-0 flex-1 flex-col ${PAGE_GAP.workspace}`}>
      <PageHead title={t("steward.shell.page", { page: "announcements" })} />
      <Announcements
        selected={selectionOf(search)}
        onSelect={onSelect}
        field={search.field}
        initialLanguage={search.lang}
      />
    </div>
  )
}
