import { useCallback } from "react"
import { useNavigate, useSearch } from "@tanstack/react-router"

import { t } from "@/lib/texts"
import { PAGE_GAP } from "@/app/frames"
import { Announcements, type AnnouncementSelection } from "@/components/steward/announcements"
import { PageHead } from "@/components/steward/page-head"

import { announcementsSearch, type AnnouncementsSearch } from "@/lib/route-search"

export { announcementsSearch, type AnnouncementsSearch }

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
