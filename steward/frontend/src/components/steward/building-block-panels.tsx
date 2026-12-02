import { CaretRightIcon } from "@/components/ui/icons"
import { Link } from "@tanstack/react-router"
import { useCallback, useState, type ReactNode } from "react"
import { toast } from "sonner"

import type { AdminBlock, Impact, MessageChanges, Usage } from "@/lib/api"
import { titleOf } from "@/lib/announcements"
import { dateTime } from "@/lib/format"
import type { Language } from "@/lib/message-text"
import { npcPath } from "@/lib/npc-paths"
import {
  useAnnouncements,
  useMessageChanges,
  useMessageVersions,
  useRestoreTranslationBlockVersion,
  useSaveMessageTexts,
  useTranslationBlockVersions,
} from "@/lib/queries"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import { Actor } from "@/components/steward/entity"
import { Failure } from "@/components/steward/query-state"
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

function impactHref(item: Impact): string | undefined {
  const search = new URLSearchParams({ field: item.path, lang: item.language })
  if (item.consumer === "NPC") return `/npcs/${encodeURIComponent(item.id)}?${search}`
  if (item.consumer === "ANNOUNCEMENT" || item.consumer === "TEMPLATE") {
    search.set(item.consumer === "ANNOUNCEMENT" ? "announcement" : "template", item.id)
    return `/announcements?${search}`
  }
  if (item.consumer === "DOCUMENT" && item.id === "discord/announcement") {
    search.set("template", "base")
    return `/announcements?${search}`
  }
  return undefined
}

/** Shows the rendered effect of a block edit on each field that uses it. */
export function BlockImpactDiff({ payload }: { payload: MessageChanges | { adminBlock: AdminBlock } | null }) {
  const impact = useMessageChanges(payload)
  if (!payload) return null
  const data = impact.data
  const items = data?.impacts ?? []
  const problems = data?.issues ?? []
  return (
    <section aria-label={t("steward.texts.block-impact")} className="flex min-w-0 flex-col gap-2 rounded-md border p-3">
      <div className="flex items-center justify-between gap-2">
        <h3 className="text-label font-medium text-foreground">{t("steward.texts.block-impact")}</h3>
        {data ? (
          <Badge variant="outline" className="h-4 px-1.5 text-badge tabular-nums text-muted-foreground">
            {items.length}
          </Badge>
        ) : null}
      </div>
      {impact.error ? <Failure error={impact.error} /> : null}
      {data && items.length === 0 && problems.length === 0 ? (
        <p className="text-caption text-muted-foreground">{t("steward.texts.block-impact-none")}</p>
      ) : null}
      {problems.length > 0 ? <ImpactIssues issues={problems} /> : null}
      {items.length > 0 ? (
        <ul className="flex flex-col divide-y border-t">
          {items.map((item) => {
            const href = impactHref(item)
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

function announcementHref(param: "announcement" | "template", value: number | "base"): string {
  return `/announcements?${param}=${value}`
}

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

/** Usage inspector showing clickable deep-links with human titles for every user of a building block. */
export function BlockUsageInspector({
  uses,
  resolveLabel,
  onOpenId,
  resolveAnnouncementLabel,
  resolveTemplateLabel,
  onOpenAnnouncement,
  onOpenTemplate,
}: {
  uses: Usage
  resolveLabel: (id: string) => string
  onOpenId: (id: string) => void
  resolveAnnouncementLabel?: (id: number) => string
  resolveTemplateLabel?: (id: number) => string
  onOpenAnnouncement?: (id: number) => void
  onOpenTemplate?: (id: number | "base") => void
}) {
  const itemIds = [...uses.texts, ...uses.documents, ...uses.blocks]
  const announcementTemplates = uses.announcementTemplates ?? []
  const npcUses = uses.npcs ?? []
  if (
    itemIds.length === 0 &&
    uses.announcements.length === 0 &&
    announcementTemplates.length === 0 &&
    npcUses.length === 0
  ) {
    return null
  }
  return (
    <div className="flex min-w-0 flex-wrap items-center gap-1.5">
      <span className="text-caption text-muted-foreground">{t("steward.texts.used-in")}</span>
      <ul aria-label={t("steward.texts.used-in")} className="flex flex-wrap items-center gap-1">
        {itemIds.map((id) => (
          <li key={id}>
            {id === "discord/announcement" ? (
              <a
                href={announcementHref("template", "base")}
                onClick={(event) => {
                  if (!onOpenTemplate) return
                  event.preventDefault()
                  onOpenTemplate("base")
                }}
                className={USAGE_CHIP_CLASS}
              >
                {t("steward.announcements.base-template")}
              </a>
            ) : (
              <button type="button" onClick={() => onOpenId(id)} className={USAGE_CHIP_CLASS}>
                {resolveLabel(id)}
              </button>
            )}
          </li>
        ))}
        {npcUses.map((npc) => (
          <li key={`npc-${npc.id}`}>
            <Link {...npcPath(npc.id)} className={USAGE_CHIP_CLASS}>
              {npc.name}
            </Link>
          </li>
        ))}
        {uses.announcements.map((id) => (
          <li key={`announcement-${id}`}>
            <a
              href={announcementHref("announcement", id)}
              onClick={(event) => {
                if (!onOpenAnnouncement) return
                event.preventDefault()
                onOpenAnnouncement(id)
              }}
              className={USAGE_CHIP_CLASS}
            >
              {resolveAnnouncementLabel ? resolveAnnouncementLabel(id) : t("steward.texts.block-announcement", { id })}
            </a>
          </li>
        ))}
        {announcementTemplates.map((id) => (
          <li key={`template-${id}`}>
            <a
              href={announcementHref("template", id)}
              onClick={(event) => {
                if (!onOpenTemplate) return
                event.preventDefault()
                onOpenTemplate(id)
              }}
              className={USAGE_CHIP_CLASS}
            >
              {resolveTemplateLabel ? resolveTemplateLabel(id) : t("steward.texts.block-announcement-template", { id })}
            </a>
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
                      toast.success(t("steward.texts.block-saved", { block: blockKey }))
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

/** Version history and one-click restore for a packaged building block (`terms.*`, `values.*`) in one language. */
export function PackagedBlockVersions({
  bundle,
  blockKey,
  language,
  hasOverride,
}: {
  bundle: string
  blockKey: string
  language: Language
  hasOverride: boolean
}) {
  const [open, setOpen] = useState(false)
  const versions = useMessageVersions(bundle, blockKey, language, open)
  const save = useSaveMessageTexts()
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
        <Badge variant="outline" className="h-4 px-1 text-badge text-muted-foreground">
          {language.toUpperCase()}
        </Badge>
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
              live={index === 0 && hasOverride && version.texts.length > 0}
              disabled={save.isPending}
              onRestore={() =>
                save.mutate({
                  changes: {
                    [bundle]: { [blockKey]: { [language]: version.texts.length > 0 ? version.texts : null } },
                  },
                })
              }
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
            disabled={save.isPending || !hasOverride}
            onRestore={() =>
              save.mutate({
                changes: { [bundle]: { [blockKey]: { [language]: null } } },
              })
            }
          >
            <span className="text-caption">{t("steward.document-editor.version", { version: "packaged" })}</span>
          </VersionRow>
        </ol>
      )}
      {save.error ? (
        <div className="border-t p-2">
          <Failure error={save.error} write />
        </div>
      ) : null}
    </div>
  )
}
