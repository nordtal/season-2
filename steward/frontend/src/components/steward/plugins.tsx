import { ArrowSquareOutIcon, CaretDownIcon, CodeIcon, PlusIcon, SpinnerIcon, TrashIcon } from "@/components/ui/icons"
import { TERM_ICON } from "@/components/steward/term-icons"
import { useEffect, useState, type ReactNode } from "react"
import { toast } from "sonner"

import { ApiError, errorMessage } from "@/lib/api"
import { notify } from "@/lib/notify"
import type { AvailableChange, PluginHit, ServicePlugin } from "@/lib/api"
import { count } from "@/lib/format"
import {
  useAvailable,
  useInstallPlugin,
  usePluginSearch,
  usePlugins,
  useRefreshAvailable,
  useRemovePlugin,
} from "@/lib/queries"
import { StewardMark } from "@/app/steward-mark"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { Actor } from "@/components/steward/entity"
import { FilterBar, FilterContext, SearchField } from "@/components/steward/filter-bar"
import { Button } from "@/components/ui/button"
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuTrigger } from "@/components/ui/dropdown-menu"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogDescription,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
} from "@/components/ui/responsive-dialog"
import { Empty, QueryState, Skeleton, SkeletonText } from "@/components/steward/query-state"
import { Hint, runKind, StatusBadge } from "@/components/steward/status"
import { pluginFileId } from "@/lib/settings-tree"
import { choice, t } from "@/lib/texts"

export function ServicePlugins({
  service,
  onOpenFile,
  updateAction,
}: {
  service: string
  onOpenFile?: (fileId: string) => void
  updateAction?: ReactNode
}) {
  const plugins = usePlugins(service)
  const available = useAvailable()
  const refresh = useRefreshAvailable()
  const [adding, setAdding] = useState(false)

  /**
   * A service without a plugins folder answers 404, and Steward decides which services have one.
   */
  if (plugins.error instanceof ApiError && plugins.error.status === 404) return null

  // Unknown is not "up to date". When reading failed, no row says anything about updates.
  const unchecked = available.isError || refresh.isError
  const changes = unchecked ? undefined : available.data?.changes

  /** One bounded column keeps each row's config, source and removal beside the plugin they concern. */
  return (
    <div className="flex max-w-3xl flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <Button type="button" variant="outline" size="sm" onClick={() => setAdding(true)}>
          <PlusIcon aria-hidden />
          {t("steward.service-page.add-plugin")}
        </Button>
        <div className="flex flex-wrap items-center gap-2">
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={refresh.isPending}
            onClick={() => refresh.mutate()}
          >
            {refresh.isPending ? (
              <SpinnerIcon className="animate-spin" aria-hidden />
            ) : (
              <TERM_ICON.checkForUpdates aria-hidden />
            )}
            {t("steward.service-page.check-updates")}
          </Button>
          {updateAction}
        </div>
      </div>

      {unchecked ? (
        <p className="text-sm text-muted-foreground">
          {t("steward.service-page.uncheckable", { error: errorMessage(available.error ?? refresh.error) })}
        </p>
      ) : null}

      <QueryState query={plugins}>
        {(answer) =>
          answer && !answer.mounted ? (
            <Empty title={t("steward.service-page.no-volume")} />
          ) : answer && answer.plugins.length === 0 ? (
            <Empty title={t("steward.service-page.nothing-installed")} />
          ) : answer ? (
            <div className="flex flex-col gap-4">
              {groupPlugins(answer.plugins).map(([group, rows]) => (
                <section key={group} className="flex flex-col">
                  <h3 className="text-xs text-muted-foreground">
                    {t("steward.service-page.group", { group: choice(group) })}
                  </h3>
                  <ul className="flex flex-col">
                    {rows.map((plugin) => (
                      <PluginRow
                        key={plugin.fileName ?? plugin.artifact ?? plugin.name}
                        service={service}
                        plugin={plugin}
                        status={pluginStatus(service, plugin, changes, answer.gameVersion)}
                        absence={absence(service, plugin, changes, answer.gameVersion)}
                        onOpenFile={onOpenFile}
                      />
                    ))}
                  </ul>
                </section>
              ))}
            </div>
          ) : (
            <ul className="flex flex-col">
              {WAITING_PLUGINS.map((_, index) => (
                <PluginRow key={index} service={service} />
              ))}
            </ul>
          )
        }
      </QueryState>

      <ResponsiveDialog open={adding} onOpenChange={setAdding}>
        <ResponsiveDialogContent className="gap-0 overflow-hidden p-0 sm:max-w-lg" data-testid="add-plugin">
          <ResponsiveDialogHeader className="px-(--sheet-gutter,1rem) pt-4 pb-3">
            <ResponsiveDialogTitle>{t("steward.service-page.add-plugin")}</ResponsiveDialogTitle>
            <ResponsiveDialogDescription className="sr-only">
              {t("steward.service-page.search-modrinth")}
            </ResponsiveDialogDescription>
          </ResponsiveDialogHeader>
          <Search service={service} loader={plugins.data?.loader} version={plugins.data?.gameVersion} />
        </ResponsiveDialogContent>
      </ResponsiveDialog>
    </div>
  )
}

type Group = NonNullable<ServicePlugin["group"]>

const GROUP_ORDER: Group[] = ["nordtal", "preinstalled", "added"]

const WAITING_PLUGINS = [undefined, undefined, undefined]

function rank(plugin: ServicePlugin): number {
  return plugin.rank ?? Number.MAX_SAFE_INTEGER
}

export function groupPlugins(plugins: ServicePlugin[]): [Group, ServicePlugin[]][] {
  return GROUP_ORDER.map((group): [Group, ServicePlugin[]] => [
    group,
    plugins
      .filter((plugin) => (plugin.group ?? "added") === group)
      .toSorted((a, b) => rank(a) - rank(b) || a.name.localeCompare(b.name, undefined, { sensitivity: "base" })),
  ]).filter(([, rows]) => rows.length > 0)
}

export function absence(
  service: string,
  plugin: ServicePlugin,
  changes: AvailableChange[] | undefined,
  gameVersion?: string,
): string | undefined {
  if (plugin.running) return undefined
  const change = (changes ?? []).find((it) => it.service === service && it.artifact === plugin.artifact)
  if (change?.status !== "UNSUPPORTED") return t("steward.service-page.not-installed")
  return noBuild(gameVersion)
}

export function versionOf(fileName?: string): string | undefined {
  if (!fileName) return undefined
  const stem = fileName.replace(/\.jar$/i, "")
  const tail = stem.slice(stem.lastIndexOf("-") + 1)
  return stem.includes("-") && /^\d+(\.\d+)*$/.test(tail) ? tail : undefined
}

export type VersionPiece = { text: string; title?: string }

/**
 * It shows only the release's version when the jar is the one it ships, the jar's and the release's versions when they differ, and the file name when it has no version.
 */
export function versionLine(plugin: ServicePlugin): VersionPiece[] {
  const version = plugin.version ?? versionOf(plugin.fileName)
  const release = plugin.release?.replace(/^v+/, "")
  const installedBy = release ? t("steward.service-page.installed-by", { release }) : undefined
  if (release && version === release) return [{ text: release, title: installedBy }]
  const file = version ?? plugin.fileName
  if (!release) return file ? [{ text: file }] : []
  return [
    ...(file ? [{ text: t("steward.service-page.jar-version", { version: file }) }] : []),
    { text: t("steward.service-page.release-version", { release }), title: installedBy },
  ]
}

export type PluginStatus = { tone: "idle" | "warn"; text: string }

function noBuild(gameVersion: string | undefined): string {
  return gameVersion
    ? t("steward.service-page.no-build-for", { version: gameVersion })
    : t("steward.service-page.no-build")
}

export function pluginStatus(
  service: string,
  plugin: ServicePlugin,
  changes: AvailableChange[] | undefined,
  gameVersion?: string,
): PluginStatus | undefined {
  if (!changes || !plugin.running || !plugin.fileName) return undefined
  const change = changes.find((it) => it.service === service && it.installed === plugin.fileName)
  if (!change) return undefined
  switch (change.status) {
    case "OUTDATED": {
      if (change.held) return { tone: "idle", text: t("steward.service-page.held-back") }
      const from = plugin.version ?? versionOf(plugin.fileName)
      const to = versionOf(change.fileName) ?? change.version
      return { tone: "warn", text: from && to ? `${from} → ${to}` : t("steward.service-page.update-available") }
    }
    case "UNSUPPORTED":
      return { tone: "idle", text: noBuild(gameVersion) }
    default:
      return undefined
  }
}

function PluginRow({
  service,
  plugin,
  status,
  absence: absenceText,
  onOpenFile,
}: {
  service: string
  plugin?: ServicePlugin
  status?: PluginStatus
  absence?: string
  onOpenFile?: (fileId: string) => void
}) {
  const versions = plugin ? versionLine(plugin) : []
  const configFiles = plugin?.dataFolder && plugin.configFiles ? plugin.configFiles : []
  return (
    <li className="flex min-h-14 items-center gap-3">
      <Tile plugin={plugin} />
      <div className="flex min-w-0 flex-1 flex-col">
        {plugin ? (
          <>
            <span className="truncate text-sm font-medium">{plugin.name}</span>
            {versions.length > 0 || plugin.addedBy ? (
              <span className="flex min-w-0 items-center gap-2 text-xs text-muted-foreground tnum">
                {versions.map((piece) => (
                  <Hint key={piece.text} tip={piece.title}>
                    <span className="truncate">{piece.text}</span>
                  </Hint>
                ))}
                {plugin.addedBy ? (
                  <Actor kind={plugin.addedBy.kind} id={plugin.addedBy.person ?? ""} className="min-w-0" />
                ) : null}
              </span>
            ) : null}
          </>
        ) : (
          <>
            <SkeletonText className="text-sm" width="short" />
            <SkeletonText className="text-xs" width="short" />
          </>
        )}
      </div>
      {plugin && absenceText ? (
        <StatusBadge tone="idle">{absenceText}</StatusBadge>
      ) : status ? (
        <span
          className={
            status.tone === "warn" ? "shrink-0 text-xs text-warning tnum" : "shrink-0 text-xs text-muted-foreground"
          }
        >
          {status.text}
        </span>
      ) : null}
      {plugin?.dataFolder && configFiles.length > 0 && onOpenFile ? (
        <ConfigFilesButton
          service={service}
          pluginName={plugin.name}
          folder={plugin.dataFolder}
          files={configFiles}
          onOpenFile={onOpenFile}
        />
      ) : null}
      {plugin?.projectId ? <ModrinthLink url={plugin.pageUrl} name={plugin.name} /> : null}
      {plugin?.group === "added" && plugin.removable && plugin.artifact ? (
        <RemoveButton service={service} plugin={plugin} artifact={plugin.artifact} />
      ) : null}
    </li>
  )
}

function ConfigFilesButton({
  service,
  pluginName,
  folder,
  files,
  onOpenFile,
}: {
  service: string
  pluginName: string
  folder: string
  files: string[]
  onOpenFile: (fileId: string) => void
}) {
  const [open, setOpen] = useState(false)
  const label = t("steward.service-page.config-files-for", { plugin: pluginName })
  if (files.length === 1) {
    const file = files[0]
    const singleLabel = t("steward.service-page.config-file-for", { plugin: pluginName, file })
    return (
      <Hint tip={singleLabel}>
        <Button
          type="button"
          variant="outline"
          size="sm"
          aria-label={singleLabel}
          onClick={() => onOpenFile(pluginFileId({ service, plugin: folder, path: file }))}
        >
          <CodeIcon aria-hidden />
          <span className="max-sm:hidden">{t("steward.service-page.config-file")}</span>
        </Button>
      </Hint>
    )
  }
  return (
    <DropdownMenu open={open} onOpenChange={setOpen}>
      <DropdownMenuTrigger asChild>
        <Hint tip={open ? undefined : label}>
          <Button type="button" variant="outline" size="sm" aria-label={label}>
            <CodeIcon aria-hidden />
            <span className="max-sm:hidden">{t("steward.service-page.config-files")}</span>
            <span className="text-xs text-muted-foreground tabular-nums">{files.length}</span>
            <CaretDownIcon className="size-3.5 text-muted-foreground" aria-hidden />
          </Button>
        </Hint>
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end" className="w-60">
        {files.map((file) => (
          <DropdownMenuItem
            key={file}
            onSelect={() => onOpenFile(pluginFileId({ service, plugin: folder, path: file }))}
          >
            <span className="truncate text-xs">{file}</span>
          </DropdownMenuItem>
        ))}
      </DropdownMenuContent>
    </DropdownMenu>
  )
}

function Tile({ plugin }: { plugin?: ServicePlugin }) {
  if (!plugin) return <Skeleton className="size-9 shrink-0 rounded-md" />
  if (plugin.group === "nordtal") return <StewardMark className="size-9 shrink-0" />
  return <Thumbnail url={plugin.iconUrl} alt={plugin.name} className="size-9 rounded-md" />
}

function RemoveButton({ service, plugin, artifact }: { service: string; plugin: ServicePlugin; artifact: string }) {
  const [open, setOpen] = useState(false)
  const remove = useRemovePlugin(service)

  return (
    <>
      <Hint tip={t("steward.service-page.remove-plugin", { name: plugin.name })}>
        <Button
          type="button"
          variant="ghost"
          size="icon"
          onClick={() => setOpen(true)}
          aria-label={t("steward.service-page.remove-plugin", { name: plugin.name })}
        >
          <TrashIcon aria-hidden />
        </Button>
      </Hint>
      <AskThenAct
        open={open}
        onOpenChange={setOpen}
        title={t("steward.service-page.remove-title", { name: plugin.name })}
        description={removalSentence(plugin)}
        action={t("steward.form.remove")}
        destructive
        act={() =>
          remove
            .mutateAsync(artifact)
            .then((run) =>
              toast.success(t("steward.operations.entered", { kind: runKind("REMOVE_PLUGIN"), run: run.id })),
            )
        }
      />
    </>
  )
}

/**
 * The data folder is named only when Steward read it from the jar. An absent plugin loses only its row.
 */
export function removalSentence(plugin: ServicePlugin): string {
  if (!plugin.running) {
    return t("steward.service-page.not-yet-installed")
  }
  const jar = plugin.fileName ?? t("steward.service-page.the-jar")
  if (!plugin.dataFolder) {
    return t("steward.service-page.remove-jar", { jar })
  }
  return t("steward.service-page.remove-jar-and-folder", { jar, folder: plugin.dataFolder })
}

const WAITING_HITS: (PluginHit | undefined)[] = [undefined, undefined, undefined]

function Search({ service, loader, version }: { service: string; loader?: string; version?: string }) {
  const [typed, setTyped] = useState("")
  const [query, setQuery] = useState("")
  const install = useInstallPlugin(service)

  useEffect(() => {
    const timer = setTimeout(() => setQuery(typed.trim()), 300)
    return () => clearTimeout(timer)
  }, [typed])

  const results = usePluginSearch(service, query, loader !== undefined)

  return (
    <>
      <FilterBar className="px-(--sheet-gutter,1rem) pb-3">
        <SearchField
          value={typed}
          onValueChange={setTyped}
          placeholder={t("steward.service-page.search-placeholder")}
          label={t("steward.service-page.search-modrinth")}
        />
        {loader && version ? (
          <FilterContext>
            {loader} {version}
          </FilterContext>
        ) : null}
      </FilterBar>

      <div
        className="max-h-list min-h-0 flex-1 overflow-y-auto border-t border-border px-(--sheet-gutter,1rem) py-3 in-data-[slot=drawer-content]:max-h-none"
        data-testid="add-plugin-results"
      >
        <QueryState
          query={results}
          isEmpty={(answer) => answer.hits.length === 0}
          empty={{
            title: t("steward.service-page.nothing-found"),
            note: t("steward.service-page.nothing-on", { loader: loader ?? "", version: version ?? "" }),
          }}
        >
          {(answer) => (
            <ul className="flex flex-col gap-2">
              {(answer?.hits ?? WAITING_HITS).map((hit, index) => (
                <li
                  key={hit?.projectId ?? index}
                  className="flex items-center gap-3 border-b border-border pb-2 last:border-b-0 last:pb-0"
                >
                  <Thumbnail url={hit?.iconUrl} alt={hit?.title ?? ""} waiting={!hit} />
                  <div className="flex min-w-0 flex-1 flex-col">
                    {hit ? (
                      <>
                        <span className="truncate text-sm">{hit.title}</span>
                        <span className="truncate text-xs text-muted-foreground">{hit.description}</span>
                        <span className="text-xs text-muted-foreground tnum">{count(hit.downloads)}</span>
                      </>
                    ) : (
                      <>
                        <SkeletonText className="text-sm" width="short" />
                        <SkeletonText className="text-xs" width="long" />
                        <SkeletonText className="text-xs" width="short" />
                      </>
                    )}
                  </div>
                  {hit ? (
                    <>
                      <ModrinthLink url={hit.pageUrl} name={hit.title} />
                      <InstallButton hit={hit} install={install} />
                    </>
                  ) : null}
                </li>
              ))}
            </ul>
          )}
        </QueryState>
      </div>
    </>
  )
}

function InstallButton({ hit, install }: { hit: PluginHit; install: ReturnType<typeof useInstallPlugin> }) {
  /**
   * A plugin that is already added and one that the network provides are different reasons, so they get different badges.
   */
  if (hit.fixed) {
    return <StatusBadge tone="ok">{t("steward.service-page.given")}</StatusBadge>
  }
  if (hit.added) {
    return <StatusBadge tone="idle">{t("steward.service-page.added")}</StatusBadge>
  }
  return (
    <Hint tip={t("steward.service-page.install", { title: hit.title })}>
      <Button
        type="button"
        variant="outline"
        size="icon"
        disabled={install.isPending}
        aria-label={t("steward.service-page.install", { title: hit.title })}
        onClick={() =>
          install.mutate(
            { projectId: hit.projectId, slug: hit.slug, title: hit.title, iconUrl: hit.iconUrl },
            {
              onSuccess: (answer) =>
                toast.success(t("steward.service-page.plugin-added", { title: hit.title }), {
                  description: t("steward.service-page.arrives", { file: answer.fileName }),
                }),
              onError: (error) => notify.failed(error, t("steward.service-page.not-added")),
            },
          )
        }
      >
        <PlusIcon aria-hidden />
      </Button>
    </Hint>
  )
}

/** A Content-Security-Policy in front of Steward must allow that host. Steward stores no other. */
export function Thumbnail({
  url,
  alt,
  waiting,
  className = "size-8 rounded-sm",
}: {
  url?: string
  alt: string
  waiting?: boolean
  className?: string
}) {
  const [broken, setBroken] = useState(false)
  if (waiting) {
    return <Skeleton className={`${className} shrink-0`} />
  }
  if (!url || broken) {
    return (
      <div
        className={`${className} flex shrink-0 items-center justify-center border border-border bg-control text-muted-foreground`}
        aria-hidden
      >
        <TERM_ICON.plugins className="size-4" />
      </div>
    )
  }
  return (
    <img
      src={url}
      alt={alt}
      loading="lazy"
      className={`${className} shrink-0 object-cover`}
      onError={() => setBroken(true)}
    />
  )
}

function ModrinthLink({ url, name }: { url?: string; name: string }) {
  if (!url) return null
  const label = t("steward.service-page.on-modrinth", { title: name })
  return (
    <Hint tip={label}>
      <Button asChild variant="ghost" size="icon" className="text-muted-foreground">
        <a href={url} target="_blank" rel="noreferrer noopener" aria-label={label}>
          <ArrowSquareOutIcon aria-hidden />
        </a>
      </Button>
    </Hint>
  )
}
