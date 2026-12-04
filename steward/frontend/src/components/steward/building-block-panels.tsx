import { CaretRightIcon } from "@/components/ui/icons"
import { useRouter } from "@tanstack/react-router"
import { useCallback, useState, type ReactNode } from "react"

import type { AdminBlock, Consumer, MessageChanges, MessageEntry, Usage, UsePlace } from "@/lib/api"
import { notify } from "@/lib/notify"
import { TEMPLATE_ID, titleOf } from "@/lib/announcements"
import { dateTime } from "@/lib/format"
import { overrideOf, type Language } from "@/lib/message-text"
import { textId } from "@/lib/settings-tree"
import type { TextsModel } from "@/components/steward/texts"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { VersionsMenu } from "@/components/steward/document-versions"
import {
  useAnnouncements,
  useMessageChanges,
  useMessageVersions,
  useRestoreTranslationBlockVersion,
  useTranslationBlockVersions,
} from "@/lib/queries"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import { Actor } from "@/components/steward/entity"
import { Failure } from "@/components/steward/query-state"
import { CountBadge } from "@/components/steward/status"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"

/** Counts every reference shown in the block's usage inspector. */
export function blockUseCount(uses: Usage): number {
  return (
    uses.texts.length +
    uses.documents.length +
    (uses.blocks?.length ?? 0) +
    uses.announcements.length +
    (uses.announcementTemplates?.length ?? 0) +
    (uses.npcs?.length ?? 0)
  )
}

/** Where a link to one field of a user of a block lands, when the user lives outside the Translations page. */
export function placeHref(place: Pick<UsePlace, "consumer" | "id" | "path" | "language">): string | undefined {
  const search = new URLSearchParams({ field: place.path, lang: place.language })
  if (place.consumer === "NPC") return `/npcs/${encodeURIComponent(place.id)}?${search}`
  if (place.consumer === "ANNOUNCEMENT" || place.consumer === "TEMPLATE") {
    search.set(place.consumer === "ANNOUNCEMENT" ? "announcement" : "template", place.id)
    return `/announcements?${search}`
  }
  if (place.consumer === "DOCUMENT" && place.id === TEMPLATE_ID) {
    search.set("template", "base")
    return `/announcements?${search}`
  }
  return undefined
}

/** Shows the rendered effect of a block edit on each field that uses it. */
export function BlockImpactDiff({
  payload,
  impact: given,
}: {
  payload: MessageChanges | { adminBlock: AdminBlock } | null
  /** The answer the caller already reads for `payload`, so its save guard and this panel show the same. */
  impact?: ReturnType<typeof useMessageChanges>
}) {
  const own = useMessageChanges(given ? null : payload)
  const impact = given ?? own
  if (!payload) return null
  const data = impact.data
  const items = data?.impacts ?? []
  const problems = data?.issues ?? []
  return (
    <section aria-label={t("steward.texts.block-impact")} className="flex min-w-0 flex-col gap-2 rounded-md border p-3">
      <div className="flex items-center justify-between gap-2">
        <h3 className="text-label font-medium text-foreground">{t("steward.texts.block-impact")}</h3>
        {data ? <CountBadge count={items.length} muted /> : null}
      </div>
      {impact.error ? <Failure error={impact.error} /> : null}
      {data && items.length === 0 && problems.length === 0 ? (
        <p className="text-caption text-muted-foreground">{t("steward.texts.block-impact-none")}</p>
      ) : null}
      {problems.length > 0 ? <ImpactIssues issues={problems} /> : null}
      {items.length > 0 ? (
        <ul className="flex flex-col divide-y border-t">
          {items.map((item) => {
            const href = placeHref(item)
            return (
              <li
                key={`${item.consumer}/${item.id}/${item.path}/${item.language}`}
                className="flex flex-col gap-1 py-2"
              >
                <div className="flex flex-wrap items-center gap-1.5">
                  {href ? (
                    <a href={href} className="text-caption font-medium text-foreground underline">
                      {item.label}
                    </a>
                  ) : (
                    <span className="text-caption font-medium text-foreground">{item.label}</span>
                  )}
                  <Badge variant="outline" className="h-4 px-1 text-badge text-muted-foreground">
                    {item.language.toUpperCase()}
                  </Badge>
                  {item.frozen ? <Badge variant="secondary">{t("steward.announcements.delivery-frozen")}</Badge> : null}
                </div>
                <span className="break-all font-mono text-caption text-muted-foreground">{item.path}</span>
                <div className="grid grid-cols-1 gap-1.5 text-caption sm:grid-cols-2">
                  <div className="flex min-w-0 flex-col gap-0.5">
                    <span className="text-badge text-muted-foreground">{t("steward.texts.block-impact-before")}</span>
                    <span className="break-words whitespace-pre-wrap text-muted-foreground">{item.before}</span>
                  </div>
                  <div className="flex min-w-0 flex-col gap-0.5">
                    <span className="text-badge text-muted-foreground">{t("steward.texts.block-impact-after")}</span>
                    <span className="break-words whitespace-pre-wrap text-foreground">{item.after}</span>
                  </div>
                </div>
                {item.issues.length > 0 ? <ImpactIssues issues={item.issues} /> : null}
              </li>
            )
          })}
        </ul>
      ) : null}
    </section>
  )
}

function ImpactIssues({ issues }: { issues: string[] }) {
  return (
    <ul className="flex flex-col gap-0.5 text-caption text-destructive">
      {issues.map((problem, index) => (
        <li key={index}>{problem}</li>
      ))}
    </ul>
  )
}

const USAGE_CHIP_CLASS =
  "inline-flex items-center rounded-md border border-border bg-control px-1.5 py-0.5 text-caption text-foreground transition-colors hover:bg-control-hover focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"

/** Resolves human titles for announcements and templates referenced in `BlockUsageInspector`. */
export function useAnnouncementUsageLabels(uses: Usage | undefined, language: Language) {
  const needed = Boolean(uses && (uses.announcements.length > 0 || (uses.announcementTemplates?.length ?? 0) > 0))
  const announcements = useAnnouncements(needed)
  const resolveAnnouncementLabel = useCallback(
    (id: number) => {
      const all = [...(announcements.data?.drafts ?? []), ...(announcements.data?.sent ?? [])]
      const found = all.find((each) => each.id === id)
      return (found ? titleOf(found.document, language) : "") || t("steward.texts.block-announcement", { id })
    },
    [announcements.data, language],
  )
  const resolveTemplateLabel = useCallback(
    (id: number) => {
      const found = announcements.data?.templates.find((each) => each.id === id)
      return found?.name || t("steward.texts.block-announcement-template", { id })
    },
    [announcements.data],
  )
  return { resolveAnnouncementLabel, resolveTemplateLabel }
}

/** A chip that opens one user of a block at the field that uses it, in that field's language. */
function UsageLink({ place, fallback, children }: { place?: UsePlace; fallback: string; children: ReactNode }) {
  const router = useRouter()
  return (
    <a
      href={(place && placeHref(place)) ?? fallback}
      lang={place?.language}
      className={USAGE_CHIP_CLASS}
      onClick={(event) => {
        if (event.metaKey || event.ctrlKey || event.shiftKey || event.button !== 0) return
        event.preventDefault()
        void router.navigate({ href: event.currentTarget.getAttribute("href") ?? fallback })
      }}
    >
      {children}
    </a>
  )
}

/**
 * Usage inspector showing a chip with a human title for every user of a building block. Each chip opens its user at
 * the first field that uses the block, in that field's language, as the links of the impact panel do.
 */
export function BlockUsageInspector({
  uses,
  resolveLabel,
  onOpenId,
  resolveAnnouncementLabel,
  resolveTemplateLabel,
}: {
  uses: Usage
  resolveLabel: (id: string) => string
  /** Opens a text, document or block of the Translations page, in `language` when one is known. */
  onOpenId: (id: string, language?: Language) => void
  resolveAnnouncementLabel?: (id: number) => string
  resolveTemplateLabel?: (id: number) => string
}) {
  const places = uses.places ?? []
  const placeOf = (consumer: Consumer, id: string) =>
    places.find((place) => place.consumer === consumer && place.id === id)
  const items: { consumer: Consumer; id: string }[] = [
    ...uses.texts.map((id) => ({ consumer: "TEXT" as const, id })),
    ...uses.documents.map((id) => ({ consumer: "DOCUMENT" as const, id })),
    ...uses.blocks.map((id) => ({ consumer: "BLOCK" as const, id })),
  ]
  const announcementTemplates = uses.announcementTemplates ?? []
  const npcUses = uses.npcs ?? []
  if (blockUseCount(uses) === 0) return null
  return (
    <div className="flex min-w-0 flex-wrap items-center gap-1.5">
      <span className="text-caption text-muted-foreground">{t("steward.texts.used-in")}</span>
      <ul aria-label={t("steward.texts.used-in")} className="flex flex-wrap items-center gap-1">
        {items.map(({ consumer, id }) => {
          const place = placeOf(consumer, id)
          return (
            <li key={`${consumer}-${id}`}>
              {id === TEMPLATE_ID ? (
                <UsageLink place={place} fallback="/announcements?template=base">
                  {t("steward.announcements.base-template")}
                </UsageLink>
              ) : (
                <button type="button" onClick={() => onOpenId(id, place?.language)} className={USAGE_CHIP_CLASS}>
                  {resolveLabel(id)}
                </button>
              )}
            </li>
          )
        })}
        {npcUses.map((npc) => (
          <li key={`npc-${npc.id}`}>
            <UsageLink place={placeOf("NPC", npc.id)} fallback={`/npcs/${encodeURIComponent(npc.id)}`}>
              {npc.name}
            </UsageLink>
          </li>
        ))}
        {uses.announcements.map((id) => (
          <li key={`announcement-${id}`}>
            <UsageLink place={placeOf("ANNOUNCEMENT", String(id))} fallback={`/announcements?announcement=${id}`}>
              {resolveAnnouncementLabel ? resolveAnnouncementLabel(id) : t("steward.texts.block-announcement", { id })}
            </UsageLink>
          </li>
        ))}
        {announcementTemplates.map((id) => (
          <li key={`template-${id}`}>
            <UsageLink place={placeOf("TEMPLATE", String(id))} fallback={`/announcements?template=${id}`}>
              {resolveTemplateLabel ? resolveTemplateLabel(id) : t("steward.texts.block-announcement-template", { id })}
            </UsageLink>
          </li>
        ))}
      </ul>
    </div>
  )
}

function VersionRow({
  live,
  disabled,
  onRestore,
  children,
}: {
  live: boolean
  disabled: boolean
  onRestore: () => void
  children: ReactNode
}) {
  return (
    <li className="flex min-h-10 min-w-0 items-center gap-2 px-2 py-1">
      {children}
      <span className="flex-1" />
      {live ? (
        <Badge variant="secondary" className="shrink-0">
          {t("steward.document-editor.live")}
        </Badge>
      ) : (
        <Button type="button" variant="outline" size="sm" className="shrink-0" disabled={disabled} onClick={onRestore}>
          {t("steward.document-editor.restore")}
        </Button>
      )}
    </li>
  )
}

/** Version history and one-click restore for an admin building block (`snippets.*`). */
export function AdminBlockVersions({
  blockKey,
  revision,
  onRestored,
}: {
  blockKey: string
  revision?: string
  onRestored?: () => void
}) {
  const [open, setOpen] = useState(false)
  const versions = useTranslationBlockVersions(blockKey, open)
  const restore = useRestoreTranslationBlockVersion()
  const saves = versions.data ?? []

  return (
    <div className="min-w-0 rounded-md border">
      <button
        type="button"
        aria-expanded={open}
        onClick={() => setOpen(!open)}
        className="flex w-full min-w-0 items-center gap-1.5 rounded-sm p-2 text-left outline-none focus-visible:ring-2 focus-visible:ring-ring"
      >
        <CaretRightIcon
          aria-hidden
          className={cn("size-3.5 shrink-0 transition-transform motion-reduce:transition-none", open && "rotate-90")}
        />
        <span className="text-caption font-medium">{t("steward.document-editor.versions")}</span>
      </button>
      {!open ? null : versions.error ? (
        <div className="border-t p-2">
          <Failure error={versions.error} />
        </div>
      ) : (
        <ol className="flex flex-col divide-y border-t">
          {saves.map((version, index) => (
            <VersionRow
              key={version.id}
              live={index === 0}
              disabled={restore.isPending || !revision}
              onRestore={() =>
                revision &&
                restore.mutate(
                  { key: blockKey, id: version.id, revision },
                  {
                    onSuccess: () => {
                      notify.saved(t("steward.texts.block-saved", { block: blockKey }))
                      onRestored?.()
                    },
                  },
                )
              }
            >
              <span className="shrink-0 text-caption tabular-nums">{dateTime(version.saved)}</span>
              <span className="min-w-0 truncate text-caption text-muted-foreground">
                <Actor kind={version.actor.kind} id={version.actor.person ?? ""} />
              </span>
            </VersionRow>
          ))}
        </ol>
      )}
      {restore.error ? (
        <div className="border-t p-2">
          <Failure error={restore.error} write />
        </div>
      ) : null}
    </div>
  )
}

/** Version history for the selected language of a packaged building block. */
export function PackagedBlockVersions({
  entry,
  language,
  model,
}: {
  entry: MessageEntry
  language: Language
  model: TextsModel
}) {
  const [open, setOpen] = useState(false)
  const [restore, setRestore] = useState<{ language: Language; texts: string[] | null } | null>(null)
  const versions = useMessageVersions(entry.bundle, entry.key, language, open)
  const hasOverride = overrideOf(entry, language) !== undefined
  const saves = versions.data ?? []
  function choose(texts: string[] | null) {
    if (model.draft[textId(entry)]?.[language] !== undefined) {
      setOpen(false)
      setRestore({ language, texts })
    } else {
      model.restoreLanguage(entry, language, texts)
    }
  }

  return (
    <>
      <VersionsMenu open={open} onOpen={setOpen}>
        <p className="px-2 pt-2 text-caption text-muted-foreground">{language.toUpperCase()}</p>
        {versions.error ? (
          <div className="p-2">
            <Failure error={versions.error} />
          </div>
        ) : (
          <ol className="flex flex-col divide-y">
            {saves.map((version, index) => (
              <VersionRow
                key={version.id}
                live={index === 0 && hasOverride && version.texts.length > 0}
                disabled={model.save.isPending}
                onRestore={() => choose(version.texts.length > 0 ? version.texts : null)}
              >
                <span className="shrink-0 text-caption tabular-nums">{dateTime(version.saved)}</span>
                <span className="min-w-0 truncate text-caption text-muted-foreground">
                  <Actor kind={version.actor.kind} id={version.actor.person ?? ""} />
                </span>
                {version.texts.length === 0 ? (
                  <Badge variant="outline" className="shrink-0">
                    {t("steward.document-editor.version", { version: "packaged" })}
                  </Badge>
                ) : null}
              </VersionRow>
            ))}
            <VersionRow
              live={saves.length === 0 && !hasOverride}
              disabled={model.save.isPending || !hasOverride}
              onRestore={() => choose(null)}
            >
              <span className="text-caption">{t("steward.document-editor.version", { version: "packaged" })}</span>
            </VersionRow>
          </ol>
        )}
      </VersionsMenu>
      <AskThenAct
        open={restore !== null}
        onOpenChange={(shown) => {
          if (!shown) setRestore(null)
        }}
        title={t("steward.document-editor.restore-discard")}
        action={t("steward.document-editor.restore")}
        disabled={model.save.isPending}
        act={() => {
          if (restore) model.restoreLanguage(entry, restore.language, restore.texts)
        }}
      />
    </>
  )
}
