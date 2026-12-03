import type { Document } from "@/lib/api"
import { differentLanguages, titleOf } from "@/lib/announcements"
import { languageName } from "@/lib/language-names"
import { ENGLISH } from "@/lib/message-text"
import { t } from "@/lib/texts"
import { Button } from "@/components/ui/button"

/**
 * Offers the way out of a write refused because someone else saved the announcement first: drop the own edits for the
 * saved version, or keep them and write them over it. It names the title of each version and the languages that differ.
 */
export function AnnouncementConflict({
  mine,
  saved,
  languages,
  busy,
  onReload,
  onKeep,
}: {
  mine: Document
  saved: Document
  languages: string[]
  busy: boolean
  onReload: () => void
  onKeep: () => void
}) {
  const untitled = t("steward.announcements.untitled")
  const differing = differentLanguages(mine, saved, languages)
  return (
    <section
      role="alert"
      aria-label={t("steward.announcements.conflict")}
      className="flex min-w-0 flex-col gap-2 rounded-md border border-warning p-3"
    >
      <h3 className="text-label font-medium text-foreground">{t("steward.announcements.conflict")}</h3>
      <p className="text-caption text-muted-foreground">{t("steward.announcements.conflict-note")}</p>
      <ul className="flex flex-col gap-0.5 text-caption text-foreground">
        <li>{t("steward.announcements.conflict-saved", { title: titleOf(saved, ENGLISH) || untitled })}</li>
        <li>{t("steward.announcements.conflict-mine", { title: titleOf(mine, ENGLISH) || untitled })}</li>
        {differing.length > 0 ? (
          <li>
            {t("steward.announcements.conflict-languages", { languages: differing.map(languageName).join(", ") })}
          </li>
        ) : null}
      </ul>
      <div className="flex flex-wrap items-center justify-end gap-2">
        <Button type="button" variant="outline" size="sm" disabled={busy} onClick={onReload}>
          {t("steward.announcements.conflict-reload")}
        </Button>
        <Button type="button" size="sm" disabled={busy} onClick={onKeep}>
          {t("steward.announcements.conflict-keep")}
        </Button>
      </div>
    </section>
  )
}
