import { ArrowLeftIcon, CaretRightIcon, FolderIcon, GearSixIcon, ListIcon, LockIcon } from "@/components/ui/icons"
import { Suspense, useEffect, useMemo, useRef, useState } from "react"
import type { ReactNode } from "react"
import { cn } from "@/lib/utils"

import { ApiError, type ConfigLocation, type PluginFile } from "@/lib/api"
import { setOpened, useDirtyFiles, useOpened } from "@/lib/drafts"
import { useConfigs, usePluginFiles, usePlugins, useService } from "@/lib/queries"
import {
  ownerLabel,
  SETTINGS_SECTIONS,
  TOPICS,
  topicFile,
  topicOfFile,
  topicOwner,
  topicsOf,
  type SettingOwner,
  type SettingsSection,
  type SettingsTopic,
  type TopicId,
} from "@/lib/settings-registry"
import { effectiveChangedCount } from "@/lib/settings-search"
import {
  ancestorsOf,
  pluginFileId,
  pluginFileTree,
  pluginLabel,
  type PluginFileLeaf,
  type TreeBranch,
  type TreeLeaf,
} from "@/lib/settings-tree"
import { Empty, Failure, SkeletonText } from "@/components/steward/query-state"
import { ServiceTopicsContext, TopicJumpContext } from "@/components/steward/settings-kit/workspace"
import { Hint } from "@/components/steward/status"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
  ResponsiveDialogTrigger,
} from "@/components/ui/responsive-dialog"
import { NodeList, type Target } from "@/components/steward/settings-view"
import { DraftDot } from "@/components/steward/draft-dot"
import { ListRow } from "@/components/steward/list-row"
import { atMost, useTier } from "@/lib/viewport"
import { TOPIC_VIEWS, TopicSkeleton } from "@/components/steward/settings-topics/topic-views"
import { PluginFileEditor } from "@/components/steward/settings-plugin-file"
import { SettingsService, SettingsVersion } from "@/components/steward/reference-picker"
import { Thumbnail } from "@/components/steward/plugins"
import { TERM_ICON } from "@/components/steward/term-icons"
import { t } from "@/lib/texts"

/** The service under which the network's own settings are published. Every process reads them. */
export const NETWORK = "network"

/** The service whose Settings tab lists the network's settings too. */
export const NETWORK_PAGE = "proxy"

/** The network's NPC dialogue settings. They live in the NPCs tab, so no Settings tab lists them. */
export const DIALOGUE_FILE = `${NETWORK}/npc-dialogue`

/**
 * The open topic or plugin file is the page's `?file=`. Every Nordtal setting group opens its hand-crafted topic UI.
 */
export function ServiceSettings({
  service,
  also,
  file,
  field,
  backInPageHead = false,
  onFile,
}: {
  service: string
  also?: string
  file: string | undefined
  /** The control of an open topic that a link leads to. */
  field?: string
  /** Whether the host page renders the narrow back button in its `PageHead`. */
  backInPageHead?: boolean
  onFile: (file: string | undefined, replace?: boolean) => void
}) {
  const configs = useConfigs()
  const dirty = useDirtyFiles()
  const tier = useTier()
  const isPhone = tier === "phone"
  const wide = !atMost(tier, "laptop")
  const compactPicker = !wide && !isPhone
  const [drawerOpen, setDrawerOpen] = useState(false)
  const [target, setTarget] = useState<Target | null>(null)

  /** A topic is listed once the service has published one of its groups, in the registry's order. */
  const topics = useMemo(
    () =>
      [service, ...(also ? [also] : [])]
        .flatMap(topicsOf)
        .filter((entry) => (configs.data ?? []).some((location) => Object.hasOwn(entry.fields, location.path)))
        .toSorted((one, other) => TOPICS.indexOf(one) - TOPICS.indexOf(other)),
    [service, also, configs.data],
  )
  const ownService = useService(service)
  const pluginFiles = usePluginFiles(service, ownService.data?.hasPlugins === true)
  const servicePlugins = usePlugins(service, ownService.data?.hasPlugins === true)
  const expectedVersion = servicePlugins.data?.gameVersion
  const plugins = useMemo(() => pluginFileTree(pluginFiles.data?.files ?? []), [pluginFiles.data])
  const pluginLeaves = useMemo(() => (pluginFiles.data?.files ?? []).map(pluginLeaf), [pluginFiles.data])
  const loading = configs.isPending

  const singleTopicOnly = !loading && topics.length === 1 && pluginLeaves.length === 0
  const defaultItem =
    topics.map((topic) => topicFile(topic.id))[0] ?? pluginLeaves.find((leaf) => leaf.file.readable)?.id
  const shown = file ?? (singleTopicOnly || (!isPhone && !loading) ? defaultItem : undefined)
  const topic = topicOfFile(shown) ?? (shown ? topics.find((entry) => Object.hasOwn(entry.fields, shown)) : undefined)
  const TopicView = topic ? TOPIC_VIEWS[topic.id] : undefined
  const selectedPlugin = pluginLeaves.find((leaf) => leaf.id === shown)
  const openedPlugins = useOpened(pluginsKey(service))
  const chain = useMemo(() => (shown ? (ancestorsOf(plugins, shown) ?? []) : []), [plugins, shown])

  useEffect(() => {
    for (const branch of chain) setOpened(pluginsKey(service), branch, true)
  }, [chain, service])
  const dirtyIds = useMemo(() => new Set(dirty), [dirty])

  const failure = configs.error ?? (isMissing(pluginFiles.error) ? null : pluginFiles.error)
  const isOpen = (id: string) => openedPlugins[id] ?? chain.includes(id)

  const selectFile = (next: string | undefined) => {
    setDrawerOpen(false)
    onFile(next)
  }

  const jumpToTopic = (topicId: TopicId, focusId?: string) => {
    const nextFile = topicFile(topicId)
    if (focusId !== undefined) setTarget({ file: nextFile, id: focusId, seq: ++jumps })
    selectFile(nextFile)
  }

  if (singleTopicOnly && topic && TopicView && !failure) {
    return (
      <ServiceTopicsContext value={topics}>
        <TopicJumpContext value={jumpToTopic}>
          <SettingsVersion value={expectedVersion}>
            <SettingsService value={service}>
              <div className="flex min-w-0 flex-1 flex-col xl:min-h-0">
                <Suspense fallback={<TopicSkeleton />}>
                  <TopicView key={topic.id} title={t(topic.title)} focus={field ?? target?.id} />
                </Suspense>
              </div>
            </SettingsService>
          </SettingsVersion>
        </TopicJumpContext>
      </ServiceTopicsContext>
    )
  }

  const navContent = (
    <>
      {failure ? <Failure error={failure} /> : null}
      {loading ? (
        [0, 1, 2].map((index) => (
          <div key={index} className="flex h-8 items-center gap-2 px-2">
            <SkeletonText className="text-body" width="medium" />
          </div>
        ))
      ) : topics.length === 0 && plugins.length === 0 && !failure ? (
        <Empty title={t("steward.settings.no-files")} />
      ) : (
        <>
          {sectionsInOrder(topics).map(({ id: sectionId, title: sectionTitle }) => {
            const rows = sectionRows(sectionId, topics, dirtyIds, configs.data ?? [])
            if (rows.length === 0) return null
            const heading = t(sectionTitle)
            return (
              <section key={sectionId} className="flex flex-col gap-0.5 not-first:mt-3">
                <h2 className="px-2 py-1.5 text-caption font-medium text-muted-foreground">{heading}</h2>
                {rows.map((row) => (
                  <FileRow
                    key={row.id}
                    item={row.item}
                    selected={row.id === (topic ? topicFile(topic.id) : shown)}
                    dirty={row.dirty}
                    changed={row.changed}
                    envPinned={row.envPinned}
                    owner={row.owner}
                    showChevron={isPhone}
                    onSelect={() => selectFile(row.id)}
                  />
                ))}
              </section>
            )
          })}
        </>
      )}
      {plugins.length > 0 ? (
        <section className="flex flex-col gap-0.5 not-first:mt-3">
          <h2 className="px-2 py-1.5 text-caption font-medium text-muted-foreground">
            {t("steward.settings.plugin-files")}
          </h2>
          <NodeList<PluginFileLeaf>
            nodes={plugins}
            isOpen={isOpen}
            onToggle={(id) => setOpened(pluginsKey(service), id, !isOpen(id))}
            draftIds={dirtyIds}
            highlight={null}
            list
            branchIcon={branchIcon}
            renderLeaf={(leaf) => (
              <FileRow
                item={{
                  label: leaf.value.label,
                  readable: leaf.value.file.readable,
                  writable: leaf.value.file.writable,
                }}
                selected={leaf.id === shown}
                dirty={dirtyIds.has(leaf.id)}
                showChevron={isPhone}
                icon={
                  leaf.value.alone ? (
                    <PluginIcon file={leaf.value.file} />
                  ) : (
                    <GearSixIcon className="size-3 shrink-0 text-muted-foreground" aria-hidden />
                  )
                }
                onSelect={() => selectFile(leaf.id)}
              />
            )}
          />
        </section>
      ) : null}
    </>
  )

  const showInlineBack = isPhone && !backInPageHead && file !== undefined

  return (
    <ServiceTopicsContext value={topics}>
      <TopicJumpContext value={jumpToTopic}>
        <div className="flex min-w-0 flex-1 flex-col gap-3 xl:min-h-0 xl:flex-row xl:gap-0">
          {compactPicker ? (
            <ResponsiveDialog open={drawerOpen} onOpenChange={setDrawerOpen}>
              <div className="flex shrink-0 items-center justify-between gap-2 border-b border-border pb-2">
                <ResponsiveDialogTrigger asChild>
                  <Button type="button" variant="outline">
                    <ListIcon aria-hidden />
                    {t("steward.settings.files")}
                  </Button>
                </ResponsiveDialogTrigger>
              </div>
              <ResponsiveDialogContent showCloseButton className="flex h-list flex-col gap-0 p-0 sm:max-w-sm">
                <ResponsiveDialogHeader className="border-b border-border px-4 py-2.5 pr-10 text-left">
                  <ResponsiveDialogTitle className="text-heading font-semibold">
                    {t("steward.settings.files")}
                  </ResponsiveDialogTitle>
                </ResponsiveDialogHeader>
                <nav
                  aria-label={t("steward.settings.files")}
                  className="flex min-h-0 flex-1 flex-col gap-0.5 overflow-y-auto p-3"
                >
                  {navContent}
                </nav>
              </ResponsiveDialogContent>
            </ResponsiveDialog>
          ) : (
            <nav
              aria-label={t("steward.settings.files")}
              className={cn(
                "flex flex-col gap-0.5 xl:w-52 xl:min-h-0 xl:shrink-0 xl:overflow-y-auto xl:border-r xl:border-border xl:py-1 xl:pr-3 2xl:w-sidebar",
                isPhone && file !== undefined && "hidden",
              )}
            >
              {navContent}
            </nav>
          )}

          <div
            className={cn(
              "min-w-0 flex-1 xl:flex xl:min-h-0 xl:flex-col",
              showInlineBack && "[&_[data-slot=settings-workspace-title]]:max-md:hidden",
              isPhone && file === undefined && "hidden",
            )}
          >
            <SettingsVersion value={expectedVersion}>
              <SettingsService value={service}>
                {topic && TopicView ? (
                  <>
                    {showInlineBack ? <BackRow label={t(topic.title)} onFile={onFile} /> : null}
                    <Suspense fallback={<TopicSkeleton />}>
                      <TopicView key={topic.id} title={t(topic.title)} focus={field ?? target?.id} />
                    </Suspense>
                  </>
                ) : selectedPlugin ? (
                  <>
                    {showInlineBack ? (
                      <BackRow
                        label={
                          <>
                            {pluginLabel(selectedPlugin.file)}
                            <span className="truncate font-normal text-muted-foreground">
                              {selectedPlugin.file.path}
                            </span>
                          </>
                        }
                        onFile={onFile}
                      />
                    ) : null}
                    <PluginFileEditor
                      key={selectedPlugin.id}
                      id={selectedPlugin.id}
                      file={selectedPlugin.file}
                      label={selectedPlugin.label}
                    />
                  </>
                ) : file !== undefined && !loading && !ownService.isPending && !pluginFiles.isLoading ? (
                  <>
                    {showInlineBack ? <BackRow label={t("steward.settings.files")} onFile={onFile} /> : null}
                    <Empty title={t("steward.settings.no-such-file")} />
                  </>
                ) : null}
              </SettingsService>
            </SettingsVersion>
          </div>
        </div>
      </TopicJumpContext>
    </ServiceTopicsContext>
  )
}

function scrollSettingsPageToTop(trigger: HTMLElement) {
  const viewport =
    trigger
      .closest<HTMLElement>('[data-slot="content-scroll"]')
      ?.querySelector<HTMLElement>(':scope > [data-slot="scroll-area-viewport"]') ??
    trigger.closest<HTMLElement>('[data-slot="scroll-area-viewport"]')
  if (viewport) viewport.scrollTop = 0
  else window.scrollTo(0, 0)
}

/** Phone back button placed in `PageHead` while a settings file is open, returning to the file list. */
export function SettingsBackButton({ onBack }: { onBack: () => void }) {
  return (
    <Hint tip={t("steward.settings.back-to-files")}>
      <Button
        type="button"
        variant="ghost"
        size="icon"
        aria-label={t("steward.settings.back-to-files")}
        onClick={(event) => {
          onBack()
          scrollSettingsPageToTop(event.currentTarget)
        }}
      >
        <ArrowLeftIcon aria-hidden />
      </Button>
    </Hint>
  )
}

function BackRow({ label, onFile }: { label: ReactNode; onFile: (file: string | undefined) => void }) {
  return (
    <div className="-ml-2 mb-2 flex h-8 items-center gap-1 md:hidden">
      <SettingsBackButton onBack={() => onFile(undefined)} />
      <span className="flex min-w-0 items-baseline gap-2 truncate text-body font-medium">{label}</span>
    </div>
  )
}

function pluginsKey(service: string): string {
  return `plugins:${service}`
}

function isMissing(error: Error | null): boolean {
  return error instanceof ApiError && error.status === 404
}

function pluginLeaf(file: PluginFile): { id: string; label: string; file: PluginFile } {
  return { id: pluginFileId(file), label: `${pluginLabel(file)} ${file.path}`, file }
}

function PluginIcon({ file }: { file: PluginFile }) {
  if (file.iconUrl) return <Thumbnail url={file.iconUrl} alt="" className="size-4 rounded-sm" />
  if (file.name === undefined) return <FolderIcon className="size-3 shrink-0 text-muted-foreground" aria-hidden />
  return <TERM_ICON.plugins className="size-3 shrink-0 text-muted-foreground" aria-hidden />
}

function branchIcon(branch: TreeBranch<PluginFileLeaf>): ReactNode {
  const first = firstLeaf(branch)
  if (first && branch.id === `plugin:${first.value.file.plugin}`) return <PluginIcon file={first.value.file} />
  return <FolderIcon className="size-3 shrink-0 text-muted-foreground" aria-hidden />
}

function firstLeaf(branch: TreeBranch<PluginFileLeaf>): TreeLeaf<PluginFileLeaf> | undefined {
  for (const child of branch.children) {
    const leaf = child.kind === "leaf" ? child : firstLeaf(child)
    if (leaf) return leaf
  }
  return undefined
}

function groupsOf(topic: SettingsTopic): string[] {
  return Object.keys(topic.fields)
}

let jumps = 0

function sectionRows(
  section: SettingsSection,
  topics: SettingsTopic[],
  dirtyIds: ReadonlySet<string>,
  locations: readonly ConfigLocation[],
): {
  id: string
  item: { label: string; readable: boolean; writable: boolean }
  dirty: boolean
  changed: number
  envPinned: number
  owner: SettingOwner
}[] {
  return topics
    .filter((entry) => entry.section === section)
    .map((entry) => {
      const matched = locations.filter((location) => Object.hasOwn(entry.fields, location.path))
      return {
        id: topicFile(entry.id),
        item: { label: t(entry.title), readable: true, writable: true },
        dirty: groupsOf(entry).some((group) => dirtyIds.has(group)),
        changed: matched.reduce((sum, location) => sum + effectiveChangedCount(location), 0),
        envPinned: matched.reduce((sum, location) => sum + location.environment.length, 0),
        owner: topicOwner(entry),
      }
    })
}

/** The sidebar's sections, each placed where its first topic falls in the registry's order. */
function sectionsInOrder(topics: readonly SettingsTopic[]): typeof SETTINGS_SECTIONS {
  const first = (section: SettingsSection) => topics.findIndex((topic) => topic.section === section)
  return SETTINGS_SECTIONS.filter((section) => first(section.id) >= 0).toSorted(
    (one, other) => first(one.id) - first(other.id),
  )
}

function FileRow({
  item,
  selected,
  dirty,
  changed = 0,
  envPinned = 0,
  owner = "steward",
  showChevron = false,
  icon,
  onSelect,
}: {
  item: { label: string; readable: boolean; writable: boolean }
  selected: boolean
  dirty: boolean
  /** How many values of the row's groups an admin changed. */
  changed?: number
  /** How many values of the row's groups are pinned by environment variables. */
  envPinned?: number
  /** Canonical owner of the topic when not Steward. */
  owner?: SettingOwner
  showChevron?: boolean
  icon?: ReactNode
  onSelect: () => void
}) {
  const ref = useRef<HTMLButtonElement>(null)
  const ownerText = ownerLabel(owner)
  useEffect(() => {
    const el = ref.current
    if (!selected || !el) return
    const nav = el.closest("nav")
    if (!nav || nav.scrollHeight <= nav.clientHeight) return
    const navRect = nav.getBoundingClientRect()
    const elRect = el.getBoundingClientRect()
    if (elRect.top < navRect.top) nav.scrollTop -= navRect.top - elRect.top
    else if (elRect.bottom > navRect.bottom) nav.scrollTop += elRect.bottom - navRect.bottom
  }, [selected])
  const trailing =
    envPinned > 0 || dirty || !item.readable || !item.writable || showChevron ? (
      <>
        {envPinned > 0 ? (
          <Hint tip={t("steward.settings.env-pinned-count", { count: envPinned })}>
            <Badge variant="outline" className="shrink-0 font-normal text-muted-foreground">
              {t("steward.settings.env-short")}
            </Badge>
          </Hint>
        ) : null}
        {dirty ? <DraftDot /> : null}
        {!item.readable ? (
          <LockIcon className="size-3 shrink-0 text-destructive-text" aria-label={t("steward.settings.not-readable")} />
        ) : !item.writable ? (
          <LockIcon className="size-3 shrink-0 text-muted-foreground" aria-label={t("steward.settings.read-only")} />
        ) : null}
        {showChevron ? <CaretRightIcon className="size-3 shrink-0 text-muted-foreground" aria-hidden /> : null}
      </>
    ) : undefined
  return (
    <ListRow
      ref={ref}
      selected={selected}
      multiline
      onClick={onSelect}
      disabled={!item.readable}
      aria-current={selected ? "page" : undefined}
      leading={icon}
      trailing={trailing}
      className="py-1 disabled:cursor-not-allowed disabled:text-destructive-text disabled:hover:bg-transparent"
    >
      <span className="flex min-w-0 flex-col">
        <span className="truncate">{item.label}</span>
        {/* The space keeps the label and the spoken metadata apart, and a flex column draws none. */}
        {changed > 0 || ownerText ? " " : null}
        {changed > 0 || ownerText ? (
          <span className="flex flex-wrap items-center gap-x-2 text-caption text-muted-foreground tnum">
            {changed > 0 ? (
              <span className="truncate">{t("steward.settings.changed-count", { count: changed })}</span>
            ) : null}
            {ownerText ? <span className="truncate">{ownerText}</span> : null}
          </span>
        ) : null}
      </span>
    </ListRow>
  )
}
