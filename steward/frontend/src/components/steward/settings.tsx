import { ArrowLeftIcon, CaretRightIcon, FolderIcon, GearSixIcon, LockIcon } from "@/components/ui/icons"
import { useEffect, useLayoutEffect, useMemo, useRef, useState } from "react"
import type { ReactNode } from "react"
import { cn } from "@/lib/utils"

import { ApiError, type ConfigLocation, type PluginDescriptor, type PluginFile } from "@/lib/api"
import { setOpened, useDirtyFiles, useOpened } from "@/lib/drafts"
import { useConfigs, useDescriptors, usePluginFiles, useService } from "@/lib/queries"
import {
  SETTINGS_SECTIONS,
  sectionOfGroup,
  topicFile,
  topicOfFile,
  topicOfGroup,
  topicsOf,
  type SettingsSection,
  type SettingsTopic,
} from "@/lib/settings-registry"
import { onPendingJump, takePendingJump } from "@/lib/settings-search"
import {
  ancestorsOf,
  pluginFileId,
  pluginFileTree,
  pluginLabel,
  type PluginFileLeaf,
  type TreeBranch,
  type TreeLeaf,
} from "@/lib/settings-tree"
import { fileTitle } from "@/lib/words"
import { Empty, Failure, SkeletonText } from "@/components/steward/query-state"
import { Button } from "@/components/ui/button"
import { DraftDot, type FileItem, NodeList, type Target, useWide } from "@/components/steward/settings-view"
import { ConfigFile } from "@/components/steward/settings-config"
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

/** The network's NPC dialogue settings. They live in the NPCs tab of the SMP page, so no Settings tab lists them. */
export const DIALOGUE_FILE = `${NETWORK}/npc-dialogue`

/**
 * The open topic or file is the page's `?file=`. The page passes it in and receives changes through a callback.
 * The files of `also` share the list, as the network's do on the proxy's page. A topic is a dedicated UI of the
 * registry. A group no topic edits yet is still drawn as the form its schema gives.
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
  /**
   * `replace` is set for a choice that nobody made, so Back does not return to a list that chose itself.
   */
  onFile: (file: string | undefined, replace?: boolean) => void
}) {
  const configs = useConfigs()
  /**
   * Without the descriptors a group falls back to the form that its schema draws. That is all a failed read costs.
   */
  const descriptors = useDescriptors()
  const dirty = useDirtyFiles()
  const wide = useWide()
  const [target, setTarget] = useState<Target | null>(null)
  const report = useRef(onFile)
  useLayoutEffect(() => {
    report.current = onFile
  })

  const files = useMemo(
    () => filesOf([service, ...(also ? [also] : [])], configs.data ?? [], descriptors.data ?? []),
    [service, also, configs.data, descriptors.data],
  )
  /** A topic is listed once the service has published one of its groups. */
  const topics = useMemo(
    () =>
      [service, ...(also ? [also] : [])]
        .flatMap(topicsOf)
        .filter((entry) => (configs.data ?? []).some((location) => Object.hasOwn(entry.fields, location.path))),
    [service, also, configs.data],
  )
  const ownService = useService(service)
  const pluginFiles = usePluginFiles(service, ownService.data?.hasPlugins === true)
  const plugins = useMemo(() => pluginFileTree(pluginFiles.data?.files ?? []), [pluginFiles.data])
  const pluginLeaves = useMemo(() => (pluginFiles.data?.files ?? []).map(pluginLeaf), [pluginFiles.data])
  const loading = configs.isPending
  /**
   * On a wide screen the first readable file shows when none is chosen. The component derives it and does not write it to the URL.
   * It waits for Nordtal's groups, so a plugin file that arrives first never opens its rows.
   */
  const shown =
    file ??
    (wide && !loading
      ? (topics.map((topic) => topicFile(topic.id))[0] ??
        files.find((item) => item.readable)?.id ??
        pluginLeaves.find((leaf) => leaf.file.readable)?.id)
      : undefined)
  const topic = topicOfFile(shown) ?? (shown ? topics.find((entry) => Object.hasOwn(entry.fields, shown)) : undefined)
  const TopicView = topic ? TOPIC_VIEWS[topic.id] : undefined
  const selected = files.find((item) => item.id === shown)
  const selectedPlugin = pluginLeaves.find((leaf) => leaf.id === shown)
  const openedPlugins = useOpened(pluginsKey(service))
  const chain = useMemo(() => (shown ? (ancestorsOf(plugins, shown) ?? []) : []), [plugins, shown])
  /** A jump to a plugin file opens the rows above it, even ones closed by hand. */
  useEffect(() => {
    for (const branch of chain) setOpened(pluginsKey(service), branch, true)
  }, [chain, service])
  const dirtyIds = useMemo(() => new Set(dirty), [dirty])

  /**
   * A jump from the command palette. Each jump gets a new number, so the same hit twice lands twice.
   */
  useEffect(() => {
    const land = () => {
      const config = takePendingJump(service) ?? (also ? takePendingJump(also) : undefined)
      if (config) {
        setTarget({ file: config.file, id: config.path, seq: ++jumps })
        report.current(config.file)
      }
    }
    land()
    return onPendingJump(land)
  }, [service, also])

  const failure = configs.error ?? (isMissing(pluginFiles.error) ? null : pluginFiles.error)
  const isOpen = (id: string) => openedPlugins[id] ?? chain.includes(id)

  return (
    <div className="flex flex-col gap-4 lg:grid lg:grid-cols-[15rem_minmax(0,1fr)] lg:items-start lg:gap-8">
      <nav
        aria-label={t("steward.settings.files")}
        className={cn(
          // As tall as a topic's frame, so a list taller than the window scrolls on its own and the page stays still.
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
        ) : files.length === 0 && plugins.length === 0 && topics.length === 0 && !failure ? (
          <Empty title={t("steward.settings.no-files")} />
        ) : (
          <>
            {SETTINGS_SECTIONS.map(({ id: sectionId, title: sectionTitle }) => {
              const rows = sectionRows(sectionId, topics, files, dirtyIds)
              if (rows.length === 0) return null
              const heading = sectionTitle()
              return (
                <section key={sectionId} className="flex flex-col gap-0.5 not-first:mt-3">
                  <h2 className="px-2 py-1.5 text-xs font-medium text-muted-foreground">{heading}</h2>
                  {rows.map((row) => (
                    <FileRow
                      key={row.id}
                      item={row.item}
                      selected={row.id === (topic ? topicFile(topic.id) : shown)}
                      dirty={row.dirty}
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
                  item={{ label: leaf.value.label, ...leaf.value.file }}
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

      <div className={cn("min-w-0", file === undefined && "max-lg:hidden")}>
        <SettingsService value={selected?.location.service ?? service}>
          {topic && TopicView ? (
            <>
              <BackRow label={topic.title()} onFile={onFile} />
              <TopicView key={topic.id} title={topic.title()} focus={field} />
            </>
          ) : selected ? (
            <>
              <BackRow label={selected.label} onFile={onFile} />
              <ConfigFile key={selected.id} item={selected} target={target} />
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
  )
}

/** On a phone the list and the open file are separate screens; this leads back to the list. */
function BackRow({ label, onFile }: { label: ReactNode; onFile: (file: string | undefined) => void }) {
  return (
    <div className="-ml-2 mb-2 flex h-9 items-center gap-1 lg:hidden">
      <Button
        type="button"
        variant="ghost"
        size="icon-sm"
        aria-label={t("steward.settings.back-to-files")}
        onClick={() => {
          if (historyEntryIndex() > 0) window.history.back()
          else onFile(undefined)
        }}
      >
        <ArrowLeftIcon aria-hidden />
      </Button>
      <span className="flex min-w-0 items-baseline gap-2 truncate text-sm font-medium">{label}</span>
    </div>
  )
}

/** Where the plugin rows' open state is kept, apart from any file's own branches. */
function pluginsKey(service: string): string {
  return `plugins:${service}`
}

/** A 404 means the service has no plugins folder, which is no failure. */
function isMissing(error: Error | null): boolean {
  return error instanceof ApiError && error.status === 404
}

/** A plugin file by its id, named by its plugin and its path for the editor and its save's toast. */
function pluginLeaf(file: PluginFile): { id: string; label: string; file: PluginFile } {
  return { id: pluginFileId(file), label: `${pluginLabel(file)} ${file.path}`, file }
}

function PluginIcon({ file }: { file: PluginFile }) {
  if (file.iconUrl) return <Thumbnail url={file.iconUrl} alt="" className="size-4 rounded-sm" />
  if (file.name === undefined) return <FolderIcon className="size-4 shrink-0 text-muted-foreground" aria-hidden />
  return <TERM_ICON.plugins className="size-4 shrink-0 text-muted-foreground" aria-hidden />
}

/** A plugin's row shows the plugin, a folder's row a folder. */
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

/** A counter and not state, because the number only has to differ from the last one. */
let jumps = 0

function historyEntryIndex(): number {
  const state: unknown = window.history.state
  const key = "__TSR_index"
  if (typeof state !== "object" || state === null || !(key in state)) return 0
  const index = state[key]
  return typeof index === "number" ? index : 0
}

function byLabel(a: FileItem, b: FileItem): number {
  return a.label.localeCompare(b.label)
}

export function fileItemOf(location: ConfigLocation, descriptors: PluginDescriptor[]): FileItem {
  return {
    id: location.path,
    label: fileTitle(location.name),
    readable: location.readable,
    writable: location.writable,
    location,
    editor: descriptorOf(descriptors, location.service)?.editors[location.name],
  }
}

function filesOf(services: string[], configs: ConfigLocation[], descriptors: PluginDescriptor[]): FileItem[] {
  const settings: FileItem[] = configs
    .filter((file) => services.includes(file.service) && file.path !== DIALOGUE_FILE && !topicOfGroup(file.path))
    .map((location) => fileItemOf(location, descriptors))
  return settings.toSorted(byLabel)
}

function descriptorOf(descriptors: PluginDescriptor[], id: string): PluginDescriptor | undefined {
  return descriptors.find((descriptor) => descriptor.id === id)
}

function sectionRows(
  section: SettingsSection,
  topics: SettingsTopic[],
  files: FileItem[],
  dirtyIds: ReadonlySet<string>,
): { id: string; item: Pick<FileItem, "label" | "readable" | "writable">; dirty: boolean }[] {
  return [
    ...topics
      .filter((entry) => entry.section === section)
      .map((entry) => ({
        id: topicFile(entry.id),
        item: { label: entry.title(), readable: true, writable: true },
        dirty: groupsOf(entry).some((group) => dirtyIds.has(group)),
      })),
    ...files
      .filter((item) => sectionOfGroup(item.id) === section)
      .map((item) => ({ id: item.id, item, dirty: dirtyIds.has(item.id) })),
  ].toSorted((a, b) => a.item.label.localeCompare(b.item.label))
}

function FileRow({
  item,
  selected,
  dirty,
  icon,
  onSelect,
}: {
  item: Pick<FileItem, "label" | "readable" | "writable">
  selected: boolean
  dirty: boolean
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
