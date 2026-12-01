import { LayoutIcon, PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useCallback, useEffect, useState } from "react"
import { toast } from "sonner"

import type { AnnouncementList, AnnouncementTemplateView, AnnouncementView } from "@/lib/api"
import { FALLBACK_LANGUAGES } from "@/lib/announcement-targets"
import { matches, missing, titleOf } from "@/lib/announcements"
import { dateTime, relative } from "@/lib/format"
import { ENGLISH, type Language } from "@/lib/message-text"
import { useAnnouncements, useCreateAnnouncement, useDeleteAnnouncementTemplate } from "@/lib/queries"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import { AnnouncementItem, DeliveryPills } from "@/components/steward/announcement-item"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { SearchField } from "@/components/steward/filter-bar"
import { Empty, Failure, QueryState } from "@/components/steward/query-state"
import { StatusBadge } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { useMaxWidth } from "@/components/steward/translations-list"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuSub,
  DropdownMenuSubContent,
  DropdownMenuSubTrigger,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu"

/**
 * The bot's announcements: drafts, scheduled drafts, saved templates and searchable sent announcements beside the
 * bilingual editor. Never downloads `/api/documents`.
 */
export function Announcements({
  selectedId,
  onSelectId,
}: {
  selectedId?: number
  onSelectId?: (id: number | undefined, replace?: boolean) => void
} = {}) {
  const announcements = useAnnouncements()
  return (
    <QueryState query={announcements} rows={4}>
      {(list) => (
        <AnnouncementsView
          list={list}
          fetching={announcements.isFetching}
          selectedId={selectedId}
          onSelectId={onSelectId}
        />
      )}
    </QueryState>
  )
}

function AnnouncementsView({
  list,
  fetching,
  selectedId,
  onSelectId,
}: {
  list: AnnouncementList
  fetching: boolean
  selectedId?: number
  onSelectId?: (id: number | undefined, replace?: boolean) => void
}) {
  const { drafts, sent, templates, defaultChannels, template, globals } = list
  const languages = list.languages.length > 0 ? list.languages : FALLBACK_LANGUAGES
  const isNarrow = useMaxWidth(1023)
  const [localOpen, setLocalOpen] = useState<number>()
  const open = onSelectId ? selectedId : localOpen
  const setOpen = useCallback(
    (next: number | undefined, replace?: boolean) => {
      if (onSelectId) onSelectId(next, replace)
      else setLocalOpen(next)
    },
    [onSelectId],
  )
  const [language, setLanguage] = useState<Language>(ENGLISH)
  const [query, setQuery] = useState("")
  const [deletingTemplate, setDeletingTemplate] = useState<AnnouncementTemplateView>()
  const create = useCreateAnnouncement()
  const deleteTemplate = useDeleteAnnouncementTemplate()
  const exact = [...drafts, ...sent].find((each) => each.id === open)
  const item = exact ?? (isNarrow ? undefined : (drafts[0] ?? sent[0]))
  const activeId = item?.id

  useEffect(() => {
    if (!onSelectId || isNarrow || activeId === undefined || activeId === selectedId) return
    if (selectedId !== undefined && fetching) return
    onSelectId(activeId, true)
  }, [onSelectId, isNarrow, activeId, selectedId, fetching])
  const found = sent.filter((each) => matches(each.document, query))
  const notEverywhere = sent.filter((each) => missing(each).length > 0).length
  const nothing = drafts.length === 0 && sent.length === 0
  const title = (each: AnnouncementView) => titleOf(each.document, language) || t("steward.announcements.untitled")

  const startNew = (
    from = template ? (template.written ?? template.packaged) : undefined,
    channels = defaultChannels,
  ) => {
    if (!from) return
    create.mutate({ document: from, channels }, { onSuccess: (made) => setOpen(made.id) })
  }

  return (
    <div className="grid min-w-0 grid-cols-1 items-start gap-6 lg:grid-cols-[minmax(0,24rem)_minmax(0,1fr)]">
      <div className={cn("flex min-w-0 flex-col gap-4", item && "max-lg:hidden")}>
        <div className="flex min-w-0 flex-wrap items-center gap-2">
          <Button
            type="button"
            variant={item ? "outline" : "default"}
            disabled={!template || create.isPending}
            onClick={() => startNew()}
          >
            <PlusIcon aria-hidden />
            {t("steward.announcements.compose")}
          </Button>
          {template ? (
            <TemplatesMenu
              templates={templates}
              disabled={create.isPending}
              onUse={(entry) => startNew(entry.document, defaultChannels)}
              onDelete={(entry) => setDeletingTemplate(entry)}
            />
          ) : null}
        </div>
        {!template ? (
          <p className="text-sm text-muted-foreground" role="status">
            {t("steward.announcements.compose-unavailable")}
          </p>
        ) : null}
        {create.error ? <Failure error={create.error} write /> : null}
        {deleteTemplate.error ? <Failure error={deleteTemplate.error} write /> : null}
        {nothing ? null : (
          <section aria-label={t("steward.announcements.drafts")} className="flex flex-col gap-2">
            <h3 className="flex items-center gap-2 px-1 text-sm font-medium">
              {t("steward.announcements.drafts")}
              <Badge variant="secondary" className="tabular-nums">
                {drafts.length}
              </Badge>
            </h3>
            {drafts.length === 0 ? (
              <p className="px-1 text-sm text-muted-foreground">{t("steward.announcements.no-drafts")}</p>
            ) : (
              <ul className="flex flex-col rounded-md border border-border">
                {drafts.map((draft) => (
                  <li key={draft.id} className="border-b border-border last:border-b-0">
                    <ListButton current={activeId === draft.id} onClick={() => setOpen(draft.id)}>
                      <TERM_ICON.announcement aria-hidden className="size-4 shrink-0 text-muted-foreground" />
                      <span className="flex min-w-0 flex-1 flex-col gap-0.5">
                        <span className="truncate text-sm">{title(draft)}</span>
                        <span className="flex flex-wrap items-center gap-2 text-xs text-muted-foreground">
                          <span>{t("steward.announcements.changed", { time: relative(draft.changed) })}</span>
                          {draft.scheduledAt ? (
                            <span className="inline-flex items-center gap-1 tabular-nums">
                              <TERM_ICON.schedule aria-hidden className="size-3" />
                              {t("steward.announcements.scheduled-at", { time: dateTime(draft.scheduledAt) })}
                            </span>
                          ) : null}
                        </span>
                      </span>
                    </ListButton>
                  </li>
                ))}
              </ul>
            )}
          </section>
        )}
        {sent.length === 0 ? null : (
          <section aria-label={t("steward.announcements.sent")} className="flex flex-col gap-2">
            <div className="flex flex-wrap items-center gap-2 px-1">
              <h3 className="text-sm font-medium">{t("steward.announcements.sent")}</h3>
              <Badge variant="secondary" className="tabular-nums">
                {sent.length}
              </Badge>
              {notEverywhere > 0 ? (
                <StatusBadge tone="down">
                  {t("steward.announcements.not-everywhere", { count: notEverywhere })}
                </StatusBadge>
              ) : null}
            </div>
            <div className="flex min-w-0">
              <SearchField value={query} onValueChange={setQuery} label={t("steward.announcements.search")} />
            </div>
            {found.length === 0 ? (
              <p className="px-1 text-sm text-muted-foreground">{t("steward.announcements.no-match")}</p>
            ) : (
              <ul className="flex flex-col rounded-md border border-border">
                {found.map((each) => (
                  <li key={each.id} className="border-b border-border last:border-b-0">
                    <ListButton current={activeId === each.id} onClick={() => setOpen(each.id)}>
                      <span className="flex min-w-0 flex-1 flex-col gap-1">
                        <span className="truncate text-sm">
                          <Highlighted words={title(each)} query={query} />
                        </span>
                        <span className="text-xs text-muted-foreground tabular-nums">{dateTime(each.sent)}</span>
                      </span>
                      <DeliveryPills announcement={each} short />
                    </ListButton>
                  </li>
                ))}
              </ul>
            )}
          </section>
        )}
        {nothing ? <Empty title={t("steward.announcements.empty")} /> : null}
      </div>

      {item && template ? (
        <AnnouncementItem
          key={item.id}
          announcement={item}
          template={template}
          globals={globals}
          languages={languages}
          language={language}
          onLanguage={setLanguage}
          heading={title(item)}
          onBack={() => setOpen(undefined)}
          onOpened={(id) => setOpen(id)}
        />
      ) : (
        <div className="max-lg:hidden">
          <Empty title={t("steward.announcements.none-open")} />
        </div>
      )}
      <AskThenAct
        open={Boolean(deletingTemplate)}
        onOpenChange={(next) => {
          if (!next) setDeletingTemplate(undefined)
        }}
        title={t("steward.announcements.delete-template")}
        description={
          deletingTemplate ? t("steward.announcements.delete-template-ask", { name: deletingTemplate.name }) : undefined
        }
        action={t("steward.announcements.delete-template")}
        destructive
        act={async () => {
          if (!deletingTemplate) return
          await deleteTemplate.mutateAsync(deletingTemplate.id)
          toast.success(t("steward.announcements.template-deleted"))
        }}
      />
    </div>
  )
}

function TemplatesMenu({
  templates,
  disabled,
  onUse,
  onDelete,
}: {
  templates: AnnouncementTemplateView[]
  disabled: boolean
  onUse: (entry: AnnouncementTemplateView) => void
  onDelete: (entry: AnnouncementTemplateView) => void
}) {
  return (
    <DropdownMenu>
      <DropdownMenuTrigger asChild>
        <Button type="button" variant="outline" disabled={disabled}>
          <LayoutIcon aria-hidden />
          {t("steward.announcements.templates")}
          {templates.length > 0 ? (
            <Badge variant="secondary" className="tabular-nums">
              {templates.length}
            </Badge>
          ) : null}
        </Button>
      </DropdownMenuTrigger>
      <DropdownMenuContent align="start" className="w-64">
        <DropdownMenuLabel>{t("steward.announcements.use-template")}</DropdownMenuLabel>
        <DropdownMenuSeparator />
        {templates.length === 0 ? (
          <div className="px-2 py-2 text-xs text-muted-foreground">{t("steward.announcements.no-templates")}</div>
        ) : (
          <>
            {templates.map((entry) => (
              <DropdownMenuItem key={entry.id} onSelect={() => onUse(entry)}>
                <span className="truncate">{entry.name}</span>
              </DropdownMenuItem>
            ))}
            <DropdownMenuSeparator />
            <DropdownMenuSub>
              <DropdownMenuSubTrigger className="text-destructive">
                <TrashIcon aria-hidden />
                {t("steward.announcements.delete-template")}
              </DropdownMenuSubTrigger>
              <DropdownMenuSubContent className="w-56">
                {templates.map((entry) => (
                  <DropdownMenuItem key={`delete-${entry.id}`} variant="destructive" onSelect={() => onDelete(entry)}>
                    <TrashIcon aria-hidden />
                    <span className="truncate">{entry.name}</span>
                  </DropdownMenuItem>
                ))}
              </DropdownMenuSubContent>
            </DropdownMenuSub>
          </>
        )}
      </DropdownMenuContent>
    </DropdownMenu>
  )
}

function ListButton({
  current,
  onClick,
  children,
}: {
  current: boolean
  onClick: () => void
  children: React.ReactNode
}) {
  return (
    <button
      type="button"
      aria-current={current || undefined}
      onClick={onClick}
      className={cn(
        "flex w-full min-w-0 items-center gap-2 p-3 text-left outline-none hover:bg-control focus-visible:ring-2 focus-visible:ring-ring",
        current && "bg-control",
      )}
    >
      {children}
    </button>
  )
}

function Highlighted({ words, query }: { words: string; query: string }) {
  const wanted = query.trim()
  const at = wanted === "" ? -1 : words.toLowerCase().indexOf(wanted.toLowerCase())
  if (at < 0) return <>{words}</>
  const end = at + wanted.length
  return (
    <>
      {words.slice(0, at)}
      <mark className="rounded-sm bg-mark-wash text-foreground">{words.slice(at, end)}</mark>
      {words.slice(end)}
    </>
  )
}
