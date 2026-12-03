import { ArrowLeftIcon, CaretRightIcon, FolderIcon, GearSixIcon, LockIcon } from "@/components/ui/icons"
import { useEffect, useMemo, useRef, useState } from "react"
import type { ReactNode } from "react"
import { cn } from "@/lib/utils"

import { ApiError, type ConfigLocation, type PluginFile } from "@/lib/api"
import { setOpened, useDirtyFiles, useOpened } from "@/lib/drafts"
import { useConfigs, usePluginFiles, useService } from "@/lib/queries"
import {
  SETTINGS_SECTIONS,
  TOPICS,
  topicFile,
  topicOfFile,
  topicsOf,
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
import { Segmented } from "@/components/steward/segmented"
import { ServiceTopicsContext, TopicJumpContext } from "@/components/steward/settings-kit/workspace"
import { Hint } from "@/components/steward/status"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { NodeList, type Target } from "@/components/steward/settings-view"
import { DraftDot } from "@/components/steward/draft-dot"
import { atMost, useTier } from "@/lib/viewport"
import { TOPIC_VIEWS } from "@/components/steward/settings-topics/topic-views"
import { PluginFileEditor } from "@/components/steward/settings-plugin-file"
import { SettingsService } from "@/components/steward/reference-picker"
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
  onFile,
}: {
  service: string
  also?: string
  file: string | undefined
  /** The control of an open topic that a link leads to. */
  field?: string
  onFile: (file: string | undefined, replace?: boolean) => void
}) {
  const configs = useConfigs()
  const dirty = useDirtyFiles()
  const wide = !atMost(useTier(), "tablet")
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
  const plugins = useMemo(() => pluginFileTree(pluginFiles.data?.files ?? []), [pluginFiles.data])
  const pluginLeaves = useMemo(() => (pluginFiles.data?.files ?? []).map(pluginLeaf), [pluginFiles.data])
  const loading = configs.isPending

  const singleTopicOnly = !loading && topics.length === 1 && pluginLeaves.length === 0
  const twoItemCompact = !loading && topics.length + pluginLeaves.length === 2 && !singleTopicOnly
  const defaultItem =
    topics.map((topic) => topicFile(topic.id))[0] ?? pluginLeaves.find((leaf) => leaf.file.readable)?.id
  const shown = file ?? (singleTopicOnly || twoItemCompact || (wide && !loading) ? defaultItem : undefined)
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

  const compactItems = useMemo(() => {
    if (!twoItemCompact) return []
    const items: { value: string; label: ReactNode }[] = topics.map((entry) => {
      const label = t(entry.title)
      const isDirty = groupsOf(entry).some((group) => dirtyIds.has(group))
      return {
        value: topicFile(entry.id),
        label: isDirty ? (
          <>
            <span>{label}</span>
            <DraftDot />
          </>
        ) : (
          label
        ),
      }
    })
    for (const leaf of pluginLeaves) {
      const label = pluginLabel(leaf.file)
      const isDirty = dirtyIds.has(leaf.id)
      items.push({
        value: leaf.id,
        label: isDirty ? (
          <>
            <span>{label}</span>
            <DraftDot />
          </>
        ) : (
          label
        ),
      })
    }
    return items
  }, [twoItemCompact, topics, pluginLeaves, dirtyIds])

  const activeValue = topic ? topicFile(topic.id) : (shown ?? compactItems[0]?.value ?? "")
  const jumpToTopic = (topicId: TopicId, focusId?: string) => {
    const nextFile = topicFile(topicId)
    if (focusId !== undefined) setTarget({ file: nextFile, id: focusId, seq: ++jumps })
    onFile(nextFile)
  }

  if (singleTopicOnly && topic && TopicView && !failure) {
    return (
      <ServiceTopicsContext value={topics}>
        <TopicJumpContext value={jumpToTopic}>
          <SettingsService value={service}>
            <TopicView key={topic.id} title={t(topic.title)} focus={field ?? target?.id} />
          </SettingsService>
        </TopicJumpContext>
      </ServiceTopicsContext>
    )
  }

  if (twoItemCompact && !failure) {
    return (
      <ServiceTopicsContext value={topics}>
        <TopicJumpContext value={jumpToTopic}>
          <div className="flex flex-col gap-3">
            <Segmented
              ariaLabel={t("steward.settings.files")}
              value={activeValue}
              options={compactItems}
              onChange={(next) => onFile(next)}
            />
            <SettingsService value={service}>
              {topic && TopicView ? (
                <TopicView key={topic.id} title={t(topic.title)} focus={field ?? target?.id} />
              ) : selectedPlugin ? (
                <PluginFileEditor
                  key={selectedPlugin.id}
                  id={selectedPlugin.id}
                  file={selectedPlugin.file}
                  label={selectedPlugin.label}
                />
              ) : (
                <Empty title={t("steward.settings.no-such-file")} />
              )}
            </SettingsService>
          </div>
        </TopicJumpContext>
      </ServiceTopicsContext>
    )
  }

  return (
    <ServiceTopicsContext value={topics}>
      <TopicJumpContext value={jumpToTopic}>
        <div className="flex flex-col gap-4 lg:grid lg:grid-cols-[15rem_minmax(0,1fr)] lg:items-start lg:gap-8">
          <nav
            aria-label={t("steward.settings.files")}
            className={cn(
              "flex flex-col gap-0.5 lg:sticky lg:top-[calc(var(--content-top,0px)+(--spacing(4)))] lg:-mx-0.5 lg:max-h-settings-workspace lg:overflow-y-auto lg:p-0.5",
              file !== undefined && "max-lg:hidden",
            )}
          >
            {failure ? <Failure error={failure} /> : null}
            {loading ? (
              [0, 1, 2].map((index) => (
                <div key={index} className="flex h-9 items-center gap-2 px-2">
                  <SkeletonText className="text-sm" width="medium" />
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
                      <h2 className="px-2 py-1.5 text-xs font-medium text-muted-foreground">{heading}</h2>
                      {rows.map((row) => (
                        <FileRow
                          key={row.id}
                          item={row.item}
                          selected={row.id === (topic ? topicFile(topic.id) : shown)}
                          dirty={row.dirty}
                          changed={row.changed}
                          envPinned={row.envPinned}
                          onSelect={() => onFile(row.id)}
                        />
                      ))}
                    </section>
                  )
                })}
              </>
            )}
            {plugins.length > 0 ? (
              <section className="flex flex-col gap-0.5 not-first:mt-3">
                <h2 className="px-2 py-1.5 text-xs font-medium text-muted-foreground">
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
                      icon={
                        leaf.value.alone ? (
                          <PluginIcon file={leaf.value.file} />
                        ) : (
                          <GearSixIcon className="size-4 shrink-0 text-muted-foreground" aria-hidden />
                        )
                      }
                      onSelect={() => onFile(leaf.id)}
                    />
                  )}
                />
              </section>
            ) : null}
          </nav>

          <div
            className={cn(
              "min-w-0 [&_[data-slot=settings-workspace]>header]:max-lg:hidden",
              file === undefined && "max-lg:hidden",
            )}
          >
            <SettingsService value={service}>
              {topic && TopicView ? (
                <>
                  <BackRow label={t(topic.title)} onFile={onFile} />
                  <TopicView key={topic.id} title={t(topic.title)} focus={field ?? target?.id} />
                </>
              ) : selectedPlugin ? (
                <>
                  <BackRow
                    label={
                      <>
                        {pluginLabel(selectedPlugin.file)}
                        <span className="truncate font-normal text-muted-foreground">{selectedPlugin.file.path}</span>
                      </>
                    }
                    onFile={onFile}
                  />
                  <PluginFileEditor
                    key={selectedPlugin.id}
                    id={selectedPlugin.id}
                    file={selectedPlugin.file}
                    label={selectedPlugin.label}
                  />
                </>
              ) : file !== undefined && !loading && !ownService.isPending && !pluginFiles.isLoading ? (
                <Empty title={t("steward.settings.no-such-file")} />
              ) : null}
            </SettingsService>
          </div>
        </div>
      </TopicJumpContext>
    </ServiceTopicsContext>
  )
}

function BackRow({ label, onFile }: { label: ReactNode; onFile: (file: string | undefined) => void }) {
  return (
    <div className="-ml-2 mb-2 flex h-9 items-center gap-1 lg:hidden">
      <Button
        type="button"
        variant="ghost"
        size="icon-sm"
        aria-label={t("steward.settings.back-to-files")}
        onClick={(event) => {
          const page = event.currentTarget.closest<HTMLElement>('[data-slot="scroll-area-viewport"]')
          onFile(undefined)
          if (page) page.scrollTop = 0
          else window.scrollTo(0, 0)
        }}
      >
        <ArrowLeftIcon aria-hidden />
      </Button>
      <span className="flex min-w-0 items-baseline gap-2 truncate text-sm font-medium">{label}</span>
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
  if (file.name === undefined) return <FolderIcon className="size-4 shrink-0 text-muted-foreground" aria-hidden />
  return <TERM_ICON.plugins className="size-4 shrink-0 text-muted-foreground" aria-hidden />
}

function branchIcon(branch: TreeBranch<PluginFileLeaf>): ReactNode {
  const first = firstLeaf(branch)
  if (first && branch.id === `plugin:${first.value.file.plugin}`) return <PluginIcon file={first.value.file} />
  return <FolderIcon className="size-4 shrink-0 text-muted-foreground" aria-hidden />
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
  icon?: ReactNode
  onSelect: () => void
}) {
  const ref = useRef<HTMLButtonElement>(null)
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
  return (
    <button
      ref={ref}
      type="button"
      onClick={onSelect}
      disabled={!item.readable}
      aria-current={selected ? "page" : undefined}
      className={cn(
        "flex h-9 w-full items-center gap-2 rounded-md px-2 text-left text-sm pointer-coarse:min-h-control transition-colors disabled:cursor-not-allowed disabled:text-destructive disabled:hover:bg-transparent",
        selected
          ? "bg-control text-foreground ring-1 ring-border"
          : "text-foreground/85 hover:bg-popover hover:text-foreground",
      )}
    >
      {icon}
      <span className="min-w-0 flex-1 truncate">{item.label}</span>
      {/* The space keeps the label and the spoken count apart, and a flex row draws none. */}
      {changed > 0 ? " " : null}
      {changed > 0 ? (
        <span className="text-xs text-muted-foreground tnum">
          <span aria-hidden>{changed}</span>
          <span className="sr-only">{t("steward.settings.changed-count", { count: changed })}</span>
        </span>
      ) : null}
      {envPinned > 0 ? (
        <Hint tip={t("steward.settings.env-pinned-count", { count: envPinned })}>
          <Badge variant="outline" className="shrink-0 font-normal text-muted-foreground">
            {t("steward.settings.env-short")}
          </Badge>
        </Hint>
      ) : null}
      {dirty ? <DraftDot /> : null}
      {!item.readable ? (
        <LockIcon className="size-3.5 shrink-0" aria-label={t("steward.settings.not-readable")} />
      ) : !item.writable ? (
        <LockIcon className="size-3.5 shrink-0 text-muted-foreground" aria-label={t("steward.settings.read-only")} />
      ) : null}
      <CaretRightIcon className="size-4 shrink-0 text-muted-foreground lg:hidden" aria-hidden />
    </button>
  )
}
