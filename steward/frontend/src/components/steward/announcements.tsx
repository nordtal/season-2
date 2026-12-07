import { DocumentSendButton } from "@/components/steward/document-save-bar"
import { EyeIcon, EyeSlashIcon, LayoutIcon, ListIcon, PlusIcon } from "@/components/ui/icons"
import { useQueryClient } from "@tanstack/react-query"
import { useCallback, useEffect, useMemo, useRef, useState } from "react"

import type {
  AnnouncementDraft,
  AnnouncementList,
  AnnouncementTestRequest,
  AnnouncementView,
  Document,
} from "@/lib/api"
import {
  announcementDraftKey,
  sentAnnouncementDraftKey,
  templateDraftKey,
  useAnnouncementDraftMap,
} from "@/lib/announcement-drafts"
import { draftFromTemplate, matches, missing, same, titleOf } from "@/lib/announcements"
import { documentOf } from "@/lib/documents"
import { dateTime, relative } from "@/lib/format"
import { ENGLISH, type Language } from "@/lib/message-text"
import { useAnnouncementReceipt, useAnnouncements, useCreateAnnouncement, useGameAction } from "@/lib/queries"
import { keys } from "@/lib/query-keys"
import { t } from "@/lib/texts"
import { AnnouncementItem, DeliveryPills } from "@/components/steward/announcement-item"
import {
  AnnouncementDraftDot,
  EditorStatusPane,
  Highlighted,
  ListButton,
} from "@/components/steward/announcement-parts"
import { AnnouncementReceipt } from "@/components/steward/announcement-receipt"
import { BaseTemplateItem, TemplateItem, useBaseTemplateDraft } from "@/components/steward/announcement-templates"
import { LanguageToggle } from "@/components/steward/document-fields"
import { EmptyState } from "@/components/steward/empty-state"
import { SearchField } from "@/components/steward/filter-bar"
import { DocumentPreview, FrozenDiscordPreview } from "@/components/steward/message-editor/document-preview"
import { Failure, QueryState } from "@/components/steward/query-state"
import { Segmented } from "@/components/steward/segmented"
import { CountBadge, StatusBadge } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Workspace, WorkspacePreview, useWorkspaceLayout, type WorkspaceScreen } from "@/components/steward/workspace"
import { Button } from "@/components/ui/button"

/** Which announcement or template is open in the Announcements workspace. */
export type AnnouncementSelection =
  | { kind: "announcement"; id: number }
  | { kind: "template"; id: number }
  | { kind: "base" }

const DEFAULT_LANGUAGES = [ENGLISH]

function selectionKey(selection: AnnouncementSelection | undefined): string | undefined {
  if (!selection) return undefined
  return selection.kind === "base" ? "base" : `${selection.kind}-${selection.id}`
}

/**
 * Three-pane Announcements workspace: Drafts, Templates (including the base `discord/announcement` template) and Sent
 * announcements beside the bilingual editor and a docked live Discord preview.
 */
export function Announcements({
  selected,
  onSelect,
  field,
  initialLanguage,
}: {
  field?: string
  initialLanguage?: Language
  selected?: AnnouncementSelection
  onSelect?: (next: AnnouncementSelection | undefined, replace?: boolean) => void
} = {}) {
  const announcements = useAnnouncements()
  return (
    <QueryState query={announcements} rows={4}>
      {(list) => (
        <AnnouncementsView
          list={list}
          fetching={announcements.isFetching}
          onRetry={() => void announcements.refetch()}
          selected={selected}
          onSelect={onSelect}
          field={field}
          initialLanguage={initialLanguage}
        />
      )}
    </QueryState>
  )
}

function AnnouncementsView({
  list,
  fetching,
  onRetry,
  selected,
  onSelect,
  field,
  initialLanguage,
}: {
  field?: string
  initialLanguage?: Language
  list: AnnouncementList
  fetching: boolean
  onRetry: () => void
  selected?: AnnouncementSelection
  onSelect?: (next: AnnouncementSelection | undefined, replace?: boolean) => void
}) {
  const { drafts, sent, templates, defaultChannels, guildId, template, globals } = list
  const languages = list.languages.length > 0 ? list.languages : DEFAULT_LANGUAGES
  const layout = useWorkspaceLayout()
  const { phone: isPhone, drawerList: isDrawerList, togglePreview: isTogglePreview } = layout
  const [previewOpen, setPreviewOpen] = useState(false)
  const [previewSource, setPreviewSource] = useState<{
    key: string | undefined
    mode: "draft" | "approved" | "observed"
  }>()
  const [listDrawerOpen, setListDrawerOpen] = useState(false)
  const [mobileTab, setMobileTab] = useState<{ key: string | undefined; screen: WorkspaceScreen }>()
  const editorPane = useRef<HTMLDivElement>(null)
  const focusEditor = useRef<string | undefined>(undefined)
  const [localSelection, setLocalSelection] = useState<AnnouncementSelection>()
  const open = onSelect ? selected : localSelection
  const openKey = selectionKey(open)
  const setOpen = useCallback(
    (next: AnnouncementSelection | undefined, replace?: boolean) => {
      if (onSelect) onSelect(next, replace)
      else setLocalSelection(next)
    },
    [onSelect],
  )
  const [language, setLanguage] = useState<Language>(initialLanguage ?? ENGLISH)
  const [query, setQuery] = useState("")
  const create = useCreateAnnouncement()
  const [createSource, setCreateSource] = useState<string>()
  const draftMap = useAnnouncementDraftMap()
  const baseTemplateDraft = useBaseTemplateDraft()

  const exactAnnouncement =
    open?.kind === "announcement" ? [...drafts, ...sent].find((each) => each.id === open.id) : undefined
  const receipt = useAnnouncementReceipt(
    open?.kind === "announcement" && !exactAnnouncement ? open.id : undefined,
    !fetching,
  )
  const exactRemoved =
    open?.kind === "announcement" && !exactAnnouncement && receipt.data?.id === open.id ? receipt.data : undefined
  const exactTemplate = open?.kind === "template" ? templates.find((each) => each.id === open.id) : undefined
  const exactBase = open?.kind === "base" && template ? template : undefined

  const resolved = useMemo<AnnouncementSelection | undefined>(() => {
    if (exactAnnouncement) return { kind: "announcement", id: exactAnnouncement.id }
    if (exactRemoved) return { kind: "announcement", id: exactRemoved.id }
    if (exactTemplate) return { kind: "template", id: exactTemplate.id }
    if (exactBase) return { kind: "base" }
    if (isPhone || (open && (fetching || (open.kind === "announcement" && receipt.isFetching)))) return undefined
    if (drafts[0] !== undefined) return { kind: "announcement", id: drafts[0].id }
    if (sent[0] !== undefined) return { kind: "announcement", id: sent[0].id }
    if (templates[0] !== undefined) return { kind: "template", id: templates[0].id }
    return template ? { kind: "base" } : undefined
  }, [
    exactAnnouncement,
    exactRemoved,
    exactTemplate,
    exactBase,
    isPhone,
    open,
    fetching,
    receipt.isFetching,
    drafts,
    sent,
    templates,
    template,
  ])

  useEffect(() => {
    if (!onSelect || isPhone || resolved === undefined || selectionKey(resolved) === selectionKey(selected)) return
    if (selected !== undefined && (fetching || (selected.kind === "announcement" && receipt.isFetching))) return
    onSelect(resolved, true)
  }, [onSelect, isPhone, resolved, selected, fetching, receipt.isFetching])

  const activeAnnouncement =
    resolved?.kind === "announcement" ? [...drafts, ...sent].find((each) => each.id === resolved.id) : undefined
  const activeRemoved =
    resolved?.kind === "announcement" && !activeAnnouncement && exactRemoved?.id === resolved.id
      ? exactRemoved
      : undefined
  const activeTemplate = resolved?.kind === "template" ? templates.find((each) => each.id === resolved.id) : undefined
  const activeBase = resolved?.kind === "base" && template ? template : undefined

  const client = useQueryClient()
  const earliestExpiry = useMemo(() => {
    let earliest: number | undefined
    for (const each of [...drafts, ...sent, ...(activeRemoved ? [activeRemoved] : [])]) {
      for (const target of each.targets) {
        if ((target.lock === "QUEUED" || target.lock === "UPDATING") && target.expires) {
          const at = Date.parse(target.expires)
          if (!Number.isNaN(at) && (earliest === undefined || at < earliest)) earliest = at
        }
      }
    }
    return earliest
  }, [drafts, sent, activeRemoved])

  const activeRemovedId = activeRemoved?.id
  useEffect(() => {
    if (earliestExpiry === undefined) return undefined
    const delay = Math.max(1_000, earliestExpiry - Date.now())
    const timer = window.setTimeout(() => {
      void client.invalidateQueries({ queryKey: keys.announcements })
      if (activeRemovedId !== undefined) void client.invalidateQueries({ queryKey: keys.announcement(activeRemovedId) })
    }, delay)
    return () => window.clearTimeout(timer)
  }, [client, earliestExpiry, activeRemovedId])

  const focusPart = useMemo(() => {
    const path = [...(field ?? "").matchAll(/(?:^|\/)parts\/(\d+)/g)].map((match) => Number(match[1]))
    return path.length > 0 ? { path, seq: 1 } : undefined
  }, [field])
  const resolvedKey = selectionKey(resolved)
  const mobileScreen = resolvedKey ? ((mobileTab?.key === openKey ? mobileTab?.screen : undefined) ?? "EDITOR") : "LIST"
  const selectItem = (next: AnnouncementSelection) => {
    const key = selectionKey(next)
    if (isPhone) focusEditor.current = key
    setOpen(next)
    setListDrawerOpen(false)
    setMobileTab({ key, screen: "EDITOR" })
  }
  useEffect(() => {
    if (!isPhone || mobileScreen !== "EDITOR" || !resolvedKey || focusEditor.current !== resolvedKey) return
    editorPane.current?.focus()
    focusEditor.current = undefined
  }, [isPhone, mobileScreen, resolvedKey])

  const trimmedQuery = query.trim().toLowerCase()
  const filteredDrafts = drafts.filter((each) => matches(each.document, query))
  const filteredTemplates = templates.filter(
    (entry) => trimmedQuery === "" || entry.name.toLowerCase().includes(trimmedQuery) || matches(entry.document, query),
  )
  const showBaseTemplate =
    Boolean(template) &&
    (trimmedQuery === "" ||
      template!.declaration.title.toLowerCase().includes(trimmedQuery) ||
      t("steward.announcements.base-template").toLowerCase().includes(trimmedQuery) ||
      matches(documentOf(template!), query))
  const filteredSent = sent.filter((each) => matches(each.document, query))
  const notEverywhere = sent.filter((each) => missing(each).length > 0).length
  const nothing = drafts.length === 0 && sent.length === 0 && templates.length === 0 && !template
  const workingDocument = (each: AnnouncementView): Document =>
    draftMap[each.sent ? sentAnnouncementDraftKey(each.id) : announcementDraftKey(each.id)]?.document ?? each.document
  const baseDocument = template ? documentOf(template) : undefined
  const baseTitle = (each: AnnouncementView) => {
    const document = workingDocument(each)
    if (!each.sent && baseDocument && same(document, baseDocument)) return t("steward.announcements.untitled")
    return titleOf(document, ENGLISH) || t("steward.announcements.untitled")
  }
  const draftTitleCounts = new Map<string, number>()
  for (const each of drafts) {
    const label = baseTitle(each)
    draftTitleCounts.set(label, (draftTitleCounts.get(label) ?? 0) + 1)
  }
  /**
   * The title reads in English whichever language the editor shows, so the list does not change while German is edited.
   * A draft still equal to the base template has no title of its own yet. Duplicate draft titles include their ID so
   * rows stay distinguishable in the list.
   */
  const title = (each: AnnouncementView) => {
    const label = baseTitle(each)
    if (!each.sent && (draftTitleCounts.get(label) ?? 0) > 1) return `${label} #${each.id}`
    return label
  }

  const startNew = (draft: AnnouncementDraft, source: string | undefined) => {
    setCreateSource(source)
    create.mutate(draft, {
      onSuccess: ({ id }) => selectItem({ kind: "announcement", id }),
    })
  }

  const activeShown = activeAnnouncement ?? activeRemoved
  const previewDocument: Document | undefined = activeShown
    ? workingDocument(activeShown)
    : activeTemplate
      ? (draftMap[templateDraftKey(activeTemplate.id)]?.document ?? activeTemplate.document)
      : activeBase
        ? (baseTemplateDraft ?? documentOf(activeBase))
        : undefined

  // Keep editable draft, latest approval and independently observed Discord content distinct in the preview pane.
  const activeFrozen =
    activeShown?.frozenPreviews && Object.keys(activeShown.frozenPreviews).length > 0
      ? activeShown.frozenPreviews
      : undefined
  const activeObserved =
    activeShown?.observedPreviews && Object.keys(activeShown.observedPreviews).length > 0
      ? activeShown.observedPreviews
      : undefined
  const observedDistinct =
    activeObserved !== undefined &&
    activeAnnouncement !== undefined &&
    activeAnnouncement.targets.some(
      (target) =>
        target.observedState === "PRESENT" &&
        target.observedRevision !== undefined &&
        target.observedRevision !== (target.approvedEditRevision ?? activeAnnouncement.approvedRevision),
    )
  const hasLocalDraft =
    activeAnnouncement !== undefined &&
    draftMap[
      activeAnnouncement.sent
        ? sentAnnouncementDraftKey(activeAnnouncement.id)
        : announcementDraftKey(activeAnnouncement.id)
    ] !== undefined
  const draftDiffers = hasLocalDraft || activeAnnouncement?.sourceChanged === true
  const selectedMode = previewSource && previewSource.key === resolvedKey ? previewSource.mode : undefined
  const previewMode: "draft" | "approved" | "observed" =
    selectedMode === "observed" && observedDistinct
      ? "observed"
      : activeFrozen
        ? draftDiffers
          ? selectedMode === "approved"
            ? "approved"
            : "draft"
          : observedDistinct && selectedMode === undefined
            ? "observed"
            : "approved"
        : observedDistinct
          ? selectedMode === "draft"
            ? "draft"
            : "observed"
          : "draft"
  const frozen = previewMode === "observed" ? activeObserved : previewMode === "approved" ? activeFrozen : undefined
  const frozenLanguage = frozen && (language in frozen ? language : Object.keys(frozen)[0])
  const sendPreview = useGameAction()
  const previewVisible = isPhone ? mobileScreen === "PREVIEW" : !isTogglePreview || previewOpen
  const isFrozenPreview = (previewMode === "approved" || previewMode === "observed") && Boolean(frozenLanguage)
  const testBody: AnnouncementTestRequest | undefined =
    activeAnnouncement && previewDocument
      ? isFrozenPreview && frozenLanguage
        ? previewMode === "observed"
          ? { language: frozenLanguage, observed: true }
          : { language: frozenLanguage }
        : {
            language,
            document: previewDocument,
            ...(hasLocalDraft ? {} : { revision: activeAnnouncement.changed }),
          }
      : undefined
  const testAction =
    template && previewDocument && activeAnnouncement && testBody ? (
      <DocumentSendButton
        view={template}
        draft={previewDocument}
        language={isFrozenPreview && frozenLanguage ? frozenLanguage : language}
        send={sendPreview}
        frozen={isFrozenPreview}
        request={{
          path: `/api/announcements/${activeAnnouncement.id}/test`,
          body: testBody,
        }}
      />
    ) : null

  const headerControls = (
    <>
      {!isPhone && isDrawerList ? (
        <Button type="button" variant="outline" size="xs" onClick={() => setListDrawerOpen(true)}>
          <ListIcon aria-hidden />
          {t("steward.texts.open-list")}
        </Button>
      ) : null}
    </>
  )

  const previewToggleButton =
    !isPhone && isTogglePreview ? (
      <Button
        type="button"
        variant="outline"
        size="xs"
        aria-pressed={previewOpen}
        onClick={() => setPreviewOpen((shown) => !shown)}
      >
        {previewOpen ? <EyeSlashIcon aria-hidden /> : <EyeIcon aria-hidden />}
        {t("steward.texts.preview")}
      </Button>
    ) : null

  const listNode = (
    <div className="flex h-full min-h-0 flex-col bg-background">
      <div className="flex shrink-0 flex-col gap-2 border-b border-border p-3">
        <div className="flex min-w-0 items-center gap-2">
          <Button
            type="button"
            variant="outline"
            className="flex-1"
            disabled={!template || create.isPending}
            onClick={() => {
              if (template) startNew(draftFromTemplate(documentOf(template), defaultChannels, languages), undefined)
            }}
          >
            <PlusIcon aria-hidden />
            {t("steward.announcements.compose")}
          </Button>
        </div>
        <SearchField value={query} onValueChange={setQuery} label={t("steward.announcements.search")} />
        {!template ? (
          <p className="text-caption text-muted-foreground" role="status">
            {t("steward.announcements.compose-unavailable")}
          </p>
        ) : null}
        {createSource === undefined && create.error ? <Failure error={create.error} write /> : null}
      </div>

      <div className="min-h-0 flex-1 overflow-y-auto p-2">
        {nothing ? (
          <div className="p-4">
            <EmptyState title={t("steward.announcements.empty")} />
          </div>
        ) : (
          <div className="flex flex-col gap-4">
            <section aria-label={t("steward.announcements.drafts")} className="flex flex-col gap-1">
              <div className="flex items-center gap-2 px-2 py-1">
                <h3 className="text-caption font-medium text-muted-foreground">{t("steward.announcements.drafts")}</h3>
                <CountBadge count={drafts.length} />
              </div>
              {drafts.length === 0 ? (
                <p className="px-2 py-1 text-caption text-muted-foreground">{t("steward.announcements.no-drafts")}</p>
              ) : filteredDrafts.length === 0 ? (
                <p className="px-2 py-1 text-caption text-muted-foreground">{t("steward.announcements.no-match")}</p>
              ) : (
                <ul className="flex flex-col gap-0.5">
                  {filteredDrafts.map((draft) => {
                    const isDirty = draftMap[announcementDraftKey(draft.id)] !== undefined
                    const draftBlocked = draft.targets.some((target) => target.lock === "BLOCKED")
                    const draftSending = draft.targets.some(
                      (target) =>
                        target.delivery === "SENDING" || (target.lock !== undefined && target.lock !== "UPDATING"),
                    )
                    return (
                      <li key={draft.id}>
                        <ListButton
                          current={resolved?.kind === "announcement" && resolved.id === draft.id}
                          onClick={() => selectItem({ kind: "announcement", id: draft.id })}
                        >
                          <TERM_ICON.announcement aria-hidden className="size-3 shrink-0 text-muted-foreground" />
                          <span className="flex min-w-0 flex-1 flex-col gap-0.5">
                            <span className="flex items-center gap-1.5">
                              <span className="truncate text-body">
                                <Highlighted words={title(draft)} query={query} />
                              </span>
                              {isDirty ? <AnnouncementDraftDot /> : null}
                            </span>
                            <span className="flex flex-wrap items-center gap-2 text-caption text-muted-foreground">
                              <span>{t("steward.announcements.changed", { time: relative(draft.changed) })}</span>
                              {draft.scheduledAt ? (
                                <span className="inline-flex items-center gap-1 tabular-nums">
                                  <TERM_ICON.schedule aria-hidden className="size-3" />
                                  {t("steward.announcements.scheduled-at", { time: dateTime(draft.scheduledAt) })}
                                </span>
                              ) : null}
                              {draftBlocked ? (
                                <StatusBadge tone="warn">{t("steward.announcements.sending-paused")}</StatusBadge>
                              ) : draftSending ? (
                                <StatusBadge tone="idle">{t("steward.announcements.sending")}</StatusBadge>
                              ) : null}
                            </span>
                          </span>
                        </ListButton>
                      </li>
                    )
                  })}
                </ul>
              )}
            </section>

            <section aria-label={t("steward.announcements.templates")} className="flex flex-col gap-1">
              <div className="flex items-center gap-2 px-2 py-1">
                <h3 className="text-caption font-medium text-muted-foreground">
                  {t("steward.announcements.templates")}
                </h3>
                <CountBadge count={templates.length + (template ? 1 : 0)} />
              </div>
              {!showBaseTemplate && filteredTemplates.length === 0 ? (
                <p className="px-2 py-1 text-caption text-muted-foreground">
                  {trimmedQuery ? t("steward.announcements.no-match") : t("steward.announcements.no-templates")}
                </p>
              ) : (
                <ul className="flex flex-col gap-0.5">
                  {showBaseTemplate && template ? (
                    <li>
                      <ListButton current={resolved?.kind === "base"} onClick={() => selectItem({ kind: "base" })}>
                        <LayoutIcon aria-hidden className="size-3 shrink-0 text-muted-foreground" />
                        <span className="flex min-w-0 flex-1 flex-col gap-0.5">
                          <span className="flex items-center gap-1.5">
                            <span className="truncate text-body">
                              <Highlighted words={t("steward.announcements.base-template")} query={query} />
                            </span>
                            {baseTemplateDraft !== undefined ? <AnnouncementDraftDot /> : null}
                          </span>
                          <span className="text-caption text-muted-foreground">
                            {t("steward.announcements.base-template-note")}
                          </span>
                        </span>
                      </ListButton>
                    </li>
                  ) : null}
                  {filteredTemplates.map((entry) => {
                    const isDirty = draftMap[templateDraftKey(entry.id)] !== undefined
                    return (
                      <li key={entry.id}>
                        <ListButton
                          current={resolved?.kind === "template" && resolved.id === entry.id}
                          onClick={() => selectItem({ kind: "template", id: entry.id })}
                        >
                          <LayoutIcon aria-hidden className="size-3 shrink-0 text-muted-foreground" />
                          <span className="flex min-w-0 flex-1 flex-col gap-0.5">
                            <span className="flex items-center gap-1.5">
                              <span className="truncate text-body">
                                <Highlighted words={entry.name} query={query} />
                              </span>
                              {isDirty ? <AnnouncementDraftDot /> : null}
                            </span>
                            <span className="text-caption text-muted-foreground">
                              {t("steward.announcements.changed", { time: relative(entry.changed) })}
                            </span>
                          </span>
                        </ListButton>
                      </li>
                    )
                  })}
                </ul>
              )}
            </section>

            {sent.length === 0 ? null : (
              <section aria-label={t("steward.announcements.sent")} className="flex flex-col gap-1">
                <div className="flex flex-wrap items-center gap-2 px-2 py-1">
                  <h3 className="text-caption font-medium text-muted-foreground">{t("steward.announcements.sent")}</h3>
                  <CountBadge count={sent.length} />
                  {notEverywhere > 0 ? (
                    <StatusBadge tone="down">
                      {t("steward.announcements.not-everywhere", { count: notEverywhere })}
                    </StatusBadge>
                  ) : null}
                </div>
                {filteredSent.length === 0 ? (
                  <p className="px-2 py-1 text-caption text-muted-foreground">{t("steward.announcements.no-match")}</p>
                ) : (
                  <ul className="flex flex-col gap-0.5">
                    {filteredSent.map((each) => {
                      const isDirty = draftMap[sentAnnouncementDraftKey(each.id)] !== undefined
                      return (
                        <li key={each.id}>
                          <ListButton
                            current={resolved?.kind === "announcement" && resolved.id === each.id}
                            onClick={() => selectItem({ kind: "announcement", id: each.id })}
                          >
                            <span className="flex min-w-0 flex-1 flex-col gap-0.5">
                              <span className="flex items-center gap-1.5">
                                <span className="truncate text-body">
                                  <Highlighted words={title(each)} query={query} />
                                </span>
                                {isDirty ? <AnnouncementDraftDot /> : null}
                              </span>
                              <span className="text-caption text-muted-foreground tabular-nums">
                                {dateTime(each.sent)}
                              </span>
                            </span>
                            <DeliveryPills announcement={each} short />
                          </ListButton>
                        </li>
                      )
                    })}
                  </ul>
                )}
              </section>
            )}
          </div>
        )}
      </div>
    </div>
  )

  const editorPaneContent =
    activeAnnouncement && template ? (
      <AnnouncementItem
        key={`announcement-${activeAnnouncement.id}`}
        announcement={activeAnnouncement}
        template={template}
        globals={globals}
        guildId={guildId}
        languages={languages}
        language={language}
        onLanguage={setLanguage}
        heading={title(activeAnnouncement)}
        onBack={() => {
          setOpen(undefined)
          setMobileTab({ key: undefined, screen: "LIST" })
        }}
        onOpened={(id) => selectItem({ kind: "announcement", id })}
        focusPart={focusPart}
        leadingActions={headerControls}
        headerActions={
          <>
            {!previewVisible ? testAction : null}
            {previewToggleButton}
          </>
        }
      />
    ) : activeRemoved ? (
      <AnnouncementReceipt
        key={`receipt-${activeRemoved.id}`}
        announcement={activeRemoved}
        heading={title(activeRemoved)}
        guildId={guildId}
        leadingActions={headerControls}
        headerActions={previewToggleButton}
      />
    ) : activeTemplate && template ? (
      <TemplateItem
        key={`template-${activeTemplate.id}`}
        entry={activeTemplate}
        template={template}
        globals={globals}
        languages={languages}
        language={language}
        onLanguage={setLanguage}
        defaultChannels={defaultChannels}
        creating={create.isPending}
        createError={createSource === resolvedKey ? create.error : undefined}
        onUseTemplate={(draft) => startNew({ ...draft, sourceTemplate: activeTemplate.id }, resolvedKey)}
        onDeleted={() => {
          setOpen(undefined)
          setMobileTab({ key: undefined, screen: "LIST" })
        }}
        focusPart={focusPart}
        leadingActions={headerControls}
        headerActions={previewToggleButton}
      />
    ) : activeBase ? (
      <BaseTemplateItem
        key="base-template"
        template={activeBase}
        globals={globals}
        languages={languages}
        language={language}
        onLanguage={setLanguage}
        defaultChannels={defaultChannels}
        creating={create.isPending}
        createError={createSource === resolvedKey ? create.error : undefined}
        onUseTemplate={(draft) => startNew(draft, resolvedKey)}
        focusPart={focusPart}
        leadingActions={headerControls}
        headerActions={previewToggleButton}
      />
    ) : (activeAnnouncement || activeTemplate || open?.kind === "base") && !template ? (
      <EditorStatusPane headerControls={headerControls}>
        <EmptyState
          title={t("steward.announcements.editor-unavailable")}
          note={t("steward.announcements.editor-unavailable-detail")}
          action={
            <Button type="button" variant="outline" onClick={onRetry}>
              {t("steward.failure.try-again")}
            </Button>
          }
        />
      </EditorStatusPane>
    ) : open?.kind === "announcement" && !exactAnnouncement && receipt.isError ? (
      <EditorStatusPane headerControls={headerControls}>
        <Failure error={receipt.error} onRetry={() => void receipt.refetch()} />
      </EditorStatusPane>
    ) : (
      <EditorStatusPane>
        <EmptyState title={t("steward.announcements.none-open")} />
      </EditorStatusPane>
    )

  const previewOptions: { value: "draft" | "approved" | "observed"; label: string }[] = []
  if (activeAnnouncement && (activeFrozen || observedDistinct)) {
    if (draftDiffers) previewOptions.push({ value: "draft", label: t("steward.announcements.draft") })
    if (activeFrozen) {
      previewOptions.push({
        value: "approved",
        label:
          activeAnnouncement.sent && !observedDistinct
            ? t("steward.announcements.preview-posted")
            : t("steward.announcements.preview-approved"),
      })
    }
    if (observedDistinct) {
      previewOptions.push({ value: "observed", label: t("steward.announcements.preview-observed") })
    }
  }

  const previewSwitch =
    previewOptions.length > 1 ? (
      <Segmented
        ariaLabel={t("steward.announcements.preview-source")}
        value={previewMode}
        onChange={(next) => setPreviewSource({ key: resolvedKey, mode: next })}
        options={previewOptions}
      />
    ) : null

  const previewPaneContent =
    template && previewDocument ? (
      <WorkspacePreview
        slot="announcements-preview-pane"
        heading={
          previewMode === "observed"
            ? t("steward.announcements.preview-observed")
            : frozen
              ? t("steward.announcements.delivery-frozen")
              : t("steward.texts.live-preview")
        }
        action={previewVisible ? testAction : null}
        languages={
          <>
            {previewSwitch}
            <LanguageToggle
              languages={frozen ? Object.keys(frozen) : languages}
              language={frozenLanguage || language}
              onLanguage={setLanguage}
            />
          </>
        }
      >
        {frozen && frozenLanguage && frozen[frozenLanguage] ? (
          <FrozenDiscordPreview payload={frozen[frozenLanguage]} language={frozenLanguage} />
        ) : !frozen ? (
          <DocumentPreview
            key={resolvedKey}
            declaration={template.declaration}
            game={false}
            document={previewDocument}
            language={language}
          />
        ) : null}
      </WorkspacePreview>
    ) : null

  return (
    <Workspace
      storageKey="announcements"
      title={t("steward.announcements.tab")}
      layout={layout}
      screen={mobileScreen}
      onScreenChange={(screen) => setMobileTab({ key: openKey, screen })}
      previewOpen={previewOpen}
      listDrawerOpen={listDrawerOpen}
      onListDrawerOpenChange={setListDrawerOpen}
      list={listNode}
      editor={editorPaneContent}
      preview={previewPaneContent}
      hasEditor={Boolean(resolved)}
      hasPreview={Boolean(previewPaneContent)}
      editorRef={editorPane}
    />
  )
}
