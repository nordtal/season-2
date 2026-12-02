import { CaretRightIcon } from "@/components/ui/icons"
import { Link } from "@tanstack/react-router"
import { useCallback, useState, type ReactNode } from "react"
import { toast } from "sonner"

import type { AdminBlock, DocumentDrawing, MessageChanges, Usage } from "@/lib/api"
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
import { message, t } from "@/lib/texts"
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
    uses.blocks.length +
    uses.announcements.length +
    (uses.announcementTemplates?.length ?? 0) +
    (uses.npcs?.length ?? 0)
  )
}

const TAG_PATTERN = /<[^>]+>/g

function stripMarkup(line: string): string {
  return line.replace(TAG_PATTERN, "").trim()
}

function collectDiscordText(node: unknown, out: string[]): void {
  if (!node || typeof node !== "object") return
  if (Array.isArray(node)) {
    for (const item of node) collectDiscordText(item, out)
    return
  }
  const entries = Object.entries(node)
  for (const [key, value] of entries) {
    if (
      (key === "title" || key === "name" || key === "content" || key === "label" || key === "placeholder") &&
      typeof value === "string" &&
      value.trim() !== ""
    ) {
      out.push(value.trim())
    }
  }
  for (const [key, value] of entries) {
    if (key === "components" || key === "component" || key === "accessory" || key === "options") {
      collectDiscordText(value, out)
    }
  }
}

/** Extracts plain readable lines from a rendered `DocumentDrawing` for before/after impact comparison. */
export function drawingSummary(drawing: DocumentDrawing): string {
  if (drawing.game && drawing.game.length > 0) {
    return drawing.game.map(stripMarkup).filter(Boolean).join("\n")
  }
  if (drawing.menu) {
    const lines = [
      stripMarkup(drawing.menu.title),
      ...drawing.menu.parts.flatMap((part) => part.lines.map(stripMarkup)),
    ].filter(Boolean)
    return lines.join("\n")
  }
  if (drawing.discord) {
    const lines: string[] = []
    collectDiscordText(drawing.discord, lines)
    return lines.join("\n")
  }
  return ""
}

/** Live impact diff for a dirty packaged or admin building block via `POST /api/message-changes`. */
export function BlockImpactDiff({ payload }: { payload: MessageChanges | { adminBlock: AdminBlock } | null }) {
  const impact = useMessageChanges(payload)
  if (!payload) return null
  const data = impact.data
  const texts = (data?.texts ?? []).filter((item) => item.before !== item.after || item.breaks.length > 0)
  const documents = (data?.documents ?? [])
    .map((item) => {
      const beforeErrors = new Set(item.before.problems.filter((p) => p.error).map((p) => p.text))
      const addedErrors = item.after.problems.filter((p) => p.error && !beforeErrors.has(p.text))
      const beforeText = drawingSummary(item.before)
      const afterText = drawingSummary(item.after)
      return { item, addedErrors, beforeText, afterText }
    })
    .filter(({ beforeText, afterText, addedErrors }) => beforeText !== afterText || addedErrors.length > 0)
  const empty = data !== undefined && texts.length === 0 && documents.length === 0

  return (
    <section aria-label={t("steward.texts.block-impact")} className="flex min-w-0 flex-col gap-2 rounded-md border p-3">
      <div className="flex items-center justify-between gap-2">
        <h3 className="text-label font-medium text-foreground">{t("steward.texts.block-impact")}</h3>
        {data ? (
          <Badge variant="outline" className="h-4 px-1.5 text-badge tabular-nums text-muted-foreground">
            {texts.length + documents.length}
          </Badge>
        ) : null}
      </div>
      {impact.error ? <Failure error={impact.error} /> : null}
      {empty ? <p className="text-caption text-muted-foreground">{t("steward.texts.block-impact-none")}</p> : null}
      {texts.length > 0 ? (
        <ul className="flex flex-col divide-y border-t">
          {texts.map((item, index) => (
            <li key={`${item.bundle}/${item.key}/${item.language}/${index}`} className="flex flex-col gap-1 py-2">
              <div className="flex flex-wrap items-center gap-1.5">
                <span className="font-mono text-caption text-foreground">
                  {item.bundle}/{item.key}
                </span>
                <Badge variant="outline" className="h-4 px-1 text-badge text-muted-foreground">
                  {item.language.toUpperCase()}
                </Badge>
              </div>
              <div className="grid grid-cols-1 gap-1.5 text-caption sm:grid-cols-2">
                <div className="flex min-w-0 flex-col gap-0.5">
                  <span className="text-badge text-muted-foreground">{t("steward.texts.block-impact-before")}</span>
                  <span className="break-words text-muted-foreground">{item.before}</span>
                </div>
                <div className="flex min-w-0 flex-col gap-0.5">
                  <span className="text-badge text-muted-foreground">{t("steward.texts.block-impact-after")}</span>
                  <span className="break-words text-foreground">{item.after}</span>
                </div>
              </div>
              {item.breaks.length > 0 ? (
                <ul className="flex flex-col gap-0.5 text-caption text-destructive">
                  {item.breaks.map((problem, problemIndex) => (
                    <li key={problemIndex}>{message(problem)}</li>
                  ))}
                </ul>
              ) : null}
            </li>
          ))}
        </ul>
      ) : null}
      {documents.length > 0 ? (
        <ul className="flex flex-col divide-y border-t">
          {documents.map(({ item, addedErrors, beforeText, afterText }, index) => (
            <li
              key={`${item.declaration.namespace}/${item.declaration.name}/${item.language}/${index}`}
              className="flex flex-col gap-1 py-2"
            >
              <div className="flex flex-wrap items-center gap-1.5">
                <span className="text-caption font-medium text-foreground">{item.declaration.title}</span>
                <Badge variant="outline" className="h-4 px-1 text-badge text-muted-foreground">
                  {item.language.toUpperCase()}
                </Badge>
              </div>
              {beforeText !== "" || afterText !== "" ? (
                <div className="grid grid-cols-1 gap-1.5 text-caption sm:grid-cols-2">
                  <div className="flex min-w-0 flex-col gap-0.5">
                    <span className="text-badge text-muted-foreground">{t("steward.texts.block-impact-before")}</span>
                    <span className="break-words whitespace-pre-wrap text-muted-foreground">{beforeText}</span>
                  </div>
                  <div className="flex min-w-0 flex-col gap-0.5">
                    <span className="text-badge text-muted-foreground">{t("steward.texts.block-impact-after")}</span>
                    <span className="break-words whitespace-pre-wrap text-foreground">{afterText}</span>
                  </div>
                </div>
              ) : null}
              {addedErrors.length > 0 ? (
                <ul className="flex flex-col gap-0.5 text-caption text-destructive">
                  {addedErrors.map((problem, problemIndex) => (
                    <li key={problemIndex}>{problem.text}</li>
                  ))}
                </ul>
              ) : null}
            </li>
          ))}
        </ul>
      ) : null}
    </section>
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
export function AdminBlockVersions({ blockKey, onRestored }: { blockKey: string; onRestored?: () => void }) {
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
              disabled={restore.isPending}
              onRestore={() =>
                restore.mutate(
                  { key: blockKey, id: version.id },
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
