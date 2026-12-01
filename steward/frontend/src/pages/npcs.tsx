import { CopyIcon, PencilSimpleIcon, PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useQueryClient } from "@tanstack/react-query"
import { Link, useNavigate, useParams, useSearch } from "@tanstack/react-router"
import { useEffect, useMemo, useRef, useState } from "react"
import { toast } from "sonner"

import { api, errorMessage, type CommandAsked, type Npc, type NpcView } from "@/lib/api"
import { blankNpc } from "@/lib/npc"
import { npcPath } from "@/lib/npc-paths"
import { readNpcDraft, setNpcDraft, useNpcDraft, useNpcDraftIds } from "@/lib/npc-drafts"
import { finalRun } from "@/lib/queries-commands"
import { useDuplicateNpc, useNpcs, useRemoveNpc } from "@/lib/queries-npcs"
import { useConfigs, useDescriptors } from "@/lib/queries"
import { onPendingJump, takePendingJump } from "@/lib/settings-search"
import { useShortcut } from "@/lib/shortcuts"
import { message, t } from "@/lib/texts"
import { cutOff } from "@/lib/utils"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { DataTable, type Column, type Sort } from "@/components/steward/data-table"
import { FilterBar, SearchField } from "@/components/steward/filter-bar"
import { NpcEditor, npcTitle } from "@/components/steward/npc/editor"
import { NpcHead } from "@/components/steward/npc/preview"
import { PageHead } from "@/components/steward/page-head"
import { Panel } from "@/components/steward/panel"
import { QueryState, SkeletonText } from "@/components/steward/query-state"
import { RowActions as SharedRowActions, type RowAction } from "@/components/steward/row-actions"
import { SettingsService } from "@/components/steward/reference-picker"
import { DIALOGUE_FILE, NETWORK, fileItemOf } from "@/components/steward/settings"
import { ConfigFile } from "@/components/steward/settings-config"
import type { Target } from "@/components/steward/settings-view"
import { Hint, StatusBadge } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { hasOpenMenuOrListbox } from "@/components/steward/translations-preview-pane"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs"

/** A row of the list: a published NPC, or the draft of one that was never published. */
type Row = { id: string; npc: Npc; view?: NpcView; changed: boolean }

type PageTab = "list" | "defaults"

/** What `/npcs` keeps in its URL. The list is the default and is never written. */
export function npcsSearch(raw: Record<string, unknown>): { tab?: PageTab } {
  return raw.tab === "defaults" ? { tab: "defaults" } : {}
}

const ALL_WORLDS = "__all__"

function Coordinate({ axis, value }: { axis: string; value: number }) {
  return (
    <span className="inline-flex items-baseline gap-1">
      <span className="text-xs text-muted-foreground">{axis}</span>
      <span className="font-mono tnum">{Math.floor(value)}</span>
    </span>
  )
}

function haystackOf(npc: Npc): string {
  const stepTexts = npc.dialogue.steps.flatMap((step) => [
    ...step.pages.flatMap((page) => [page.en, page.de]),
    ...step.answers.flatMap((answer) => [answer.text.en, answer.text.de]),
  ])
  return [npc.name.en, npc.name.de, npc.place.world, ...stepTexts].join(" ").toLowerCase()
}

function compareRows(a: Row, b: Row, sort: Sort): number {
  const direction = sort.descending ? -1 : 1
  if (sort.key === "steps") {
    return (a.npc.dialogue.steps.length - b.npc.dialogue.steps.length) * direction
  }
  if (sort.key === "version") {
    return ((a.view?.version ?? 0) - (b.view?.version ?? 0)) * direction
  }
  return npcTitle(a.npc).localeCompare(npcTitle(b.npc)) * direction
}

/** Keeps one row live with any browser draft edited in another tab. */
function NpcNameCell({
  row,
  linkRef,
  onFocus,
}: {
  row: Row
  linkRef?: (element: HTMLAnchorElement | null) => void
  onFocus?: () => void
}) {
  const draft = useNpcDraft(row.id)
  const npc = draft?.npc ?? row.npc
  const title = npcTitle(npc)
  const en = npc.name.en.trim()
  const de = npc.name.de.trim()
  const showGerman = de !== "" && de !== en
  const [cut, setCut] = useState(false)
  const containerRef = useRef<HTMLSpanElement>(null)
  const checkCut = () => {
    if (containerRef.current) setCut(cutOff(containerRef.current))
  }
  return (
    <div className="flex min-w-0 items-center gap-2.5 py-1">
      <NpcHead npc={npc} />
      <span ref={containerRef} className="flex min-w-0 flex-col gap-1" onPointerEnter={checkCut}>
        <Hint
          tip={
            cut ? (
              <span className="flex flex-col">
                <span>{title}</span>
                {showGerman ? (
                  <span lang="de" className="text-muted-foreground">
                    {de}
                  </span>
                ) : null}
              </span>
            ) : undefined
          }
        >
          <Link
            ref={linkRef}
            {...npcPath(npc.id)}
            onPointerEnter={checkCut}
            onFocus={() => {
              checkCut()
              onFocus?.()
            }}
            className="truncate rounded-sm font-medium outline-none focus-visible:ring-2 focus-visible:ring-ring"
          >
            {title}
          </Link>
        </Hint>
        {showGerman ? (
          <span lang="de" className="truncate text-xs text-muted-foreground">
            {de}
          </span>
        ) : null}
      </span>
    </div>
  )
}

function NpcRowActions({
  row,
  onEdit,
  onPlay,
  onDuplicate,
  onDelete,
  duplicating,
}: {
  row: Row
  onEdit: (id: string) => void
  onPlay: (npc: Npc) => void
  onDuplicate: (id: string) => void
  onDelete: (row: Row) => void
  duplicating: boolean
}) {
  const title = npcTitle(row.npc)
  const actions: RowAction[] = [
    {
      key: "edit",
      label: t("steward.npcs.edit"),
      icon: <PencilSimpleIcon aria-hidden />,
      onSelect: () => onEdit(row.id),
    },
    ...(row.view
      ? [
          {
            key: "play",
            label: t("steward.npcs.play"),
            icon: <TERM_ICON.start aria-hidden />,
            onSelect: () => onPlay(row.npc),
          },
          {
            key: "duplicate",
            label: t("steward.npcs.duplicate"),
            icon: <CopyIcon aria-hidden />,
            disabled: duplicating,
            onSelect: () => onDuplicate(row.id),
          },
        ]
      : []),
    {
      key: "delete",
      label: t("steward.npcs.delete"),
      icon: <TrashIcon aria-hidden />,
      onSelect: () => onDelete(row),
      destructive: true,
    },
  ]
  return <SharedRowActions label={t("steward.npcs.actions-of", { name: title })} actions={actions} size="sm" />
}

/** Counts the palette's jumps, so the same hit twice lands twice. */
let jumps = 0

/** The NPCs route (`/npcs`): PageHead with Create NPC, tabbed NPC list and shared dialogue defaults. */
export function NpcsPage() {
  const navigate = useNavigate()
  const search = useSearch({ strict: false })
  const tab: PageTab = "tab" in search && search.tab === "defaults" ? "defaults" : "list"
  const [jumpTarget, setJumpTarget] = useState<Target | null>(null)

  const selectTab = (next: PageTab) => {
    void navigate({
      to: "/npcs",
      search: next === "list" ? {} : { tab: next },
      replace: true,
    })
  }

  useEffect(() => {
    const land = () => {
      const jump = takePendingJump(DIALOGUE_FILE)
      if (jump) {
        void navigate({ to: "/npcs", search: { tab: "defaults" }, replace: true })
        setJumpTarget({ file: jump.file, id: jump.path, seq: ++jumps })
      }
    }
    land()
    return onPendingJump(land)
  }, [navigate])

  const create = () => {
    const id = crypto.randomUUID()
    setNpcDraft(id, { npc: blankNpc(id), base: 0 })
    void navigate(npcPath(id))
  }

  return (
    <Tabs
      value={tab}
      onValueChange={(next) => {
        if (next === "list" || next === "defaults") selectTab(next)
      }}
      className="flex flex-col gap-6"
    >
      <PageHead
        title={t("steward.npcs.title")}
        actions={
          <Button type="button" size="sm" onClick={create}>
            <PlusIcon aria-hidden />
            {t("steward.npcs.create")}
          </Button>
        }
        tabs={
          <TabsList variant="line">
            <TabsTrigger value="list" className="px-3">
              <TERM_ICON.npc aria-hidden />
              {t("steward.npcs.page-tab", { tab: "list" })}
            </TabsTrigger>
            <TabsTrigger value="defaults" className="px-3">
              <TERM_ICON.settings aria-hidden />
              {t("steward.npcs.page-tab", { tab: "defaults" })}
            </TabsTrigger>
          </TabsList>
        }
      />
      <TabsContent value="list" className="mt-0">
        <NpcList />
      </TabsContent>
      <TabsContent value="defaults" className="mt-0">
        <DialogueSettings target={jumpTarget} />
      </TabsContent>
    </Tabs>
  )
}

/** One NPC's editor route (`/npcs/$id`). */
export function NpcDetailPage() {
  const { id } = useParams({ from: "/npcs/$id" })
  return <NpcEditor key={id} id={id} />
}

const INTERACTIVE_ENTER =
  'button, a, input, select, textarea, [role="button"], [role="menuitem"], [role="option"], [role="tab"]'

function isNpcListEnterTarget(target: EventTarget | null): boolean {
  if (hasOpenMenuOrListbox(target)) return false
  if (target === null || target === document.body || target === document.documentElement) return true
  if (!(target instanceof HTMLElement)) return false
  return target.closest(INTERACTIVE_ENTER) === null
}

/** Every NPC of the game, and drafts of unpublished ones, with search, world filter, sorting and keyboard navigation. */
function NpcList() {
  const npcs = useNpcs()
  const drafts = useNpcDraftIds()
  const navigate = useNavigate()
  const client = useQueryClient()
  const duplicate = useDuplicateNpc()
  const remove = useRemoveNpc()
  const searchRef = useRef<HTMLInputElement>(null)
  const rowLinks = useRef(new Map<string, HTMLAnchorElement>())
  const [query, setQuery] = useState("")
  const [world, setWorld] = useState(ALL_WORLDS)
  const [sort, setSort] = useState<Sort>({ key: "name", descending: false })
  const [selectedId, setSelectedId] = useState<string | null>(null)
  const [deleting, setDeleting] = useState<Row | null>(null)

  const open = (id: string) => void navigate(npcPath(id))

  const allRows = useMemo<Row[]>(() => {
    const views = npcs.data ?? []
    const published = new Set(views.map((view) => view.npc.id))
    const listed: Row[] = views.map((view) => {
      const draft = readNpcDraft(view.npc.id)
      return { id: view.npc.id, npc: draft?.npc ?? view.npc, view, changed: draft !== undefined }
    })
    for (const id of drafts) {
      if (published.has(id)) continue
      const draft = readNpcDraft(id)
      if (draft) listed.push({ id, npc: draft.npc, changed: true })
    }
    return listed
  }, [npcs.data, drafts])

  const worlds = useMemo(() => {
    const unique = new Set<string>()
    for (const row of allRows) {
      const name = row.npc.place.world.trim()
      if (name !== "") unique.add(name)
    }
    return [...unique].toSorted((a, b) => a.localeCompare(b))
  }, [allRows])

  const visibleRows = useMemo(() => {
    const needle = query.trim().toLowerCase()
    return allRows
      .filter((row) => {
        if (world !== ALL_WORLDS && row.npc.place.world.trim() !== world) return false
        if (needle !== "" && !haystackOf(row.npc).includes(needle)) return false
        return true
      })
      .toSorted((a, b) => compareRows(a, b, sort))
  }, [allRows, query, world, sort])

  const activeId = useMemo(() => {
    if (visibleRows.length === 0) return null
    if (selectedId && visibleRows.some((row) => row.id === selectedId)) return selectedId
    return null
  }, [selectedId, visibleRows])

  const selectRow = (id: string) => {
    setSelectedId(id)
    rowLinks.current.get(id)?.focus()
  }

  const moveSelection = (delta: number) => {
    if (visibleRows.length === 0) return
    const current = activeId ? visibleRows.findIndex((row) => row.id === activeId) : -1
    const next =
      current < 0
        ? delta > 0
          ? 0
          : visibleRows.length - 1
        : Math.max(0, Math.min(visibleRows.length - 1, current + delta))
    selectRow(visibleRows[next].id)
  }

  useShortcut({
    id: "npcs.search",
    keys: "/",
    label: t("steward.npcs.shortcut-search"),
    scope: "List",
    when: (event) => !hasOpenMenuOrListbox(event.target),
    run: () => searchRef.current?.focus(),
  })
  useShortcut({
    id: "npcs.next",
    keys: "ArrowDown",
    label: t("steward.npcs.shortcut-list-nav"),
    scope: "List",
    when: (event) => !hasOpenMenuOrListbox(event.target),
    run: () => moveSelection(1),
  })
  useShortcut({
    id: "npcs.prev",
    keys: "ArrowUp",
    label: t("steward.npcs.shortcut-list-nav"),
    scope: "List",
    when: (event) => !hasOpenMenuOrListbox(event.target),
    run: () => moveSelection(-1),
  })
  useShortcut({
    id: "npcs.next-j",
    keys: "j",
    label: t("steward.npcs.shortcut-list-nav"),
    scope: "List",
    when: (event) => !hasOpenMenuOrListbox(event.target),
    run: () => moveSelection(1),
  })
  useShortcut({
    id: "npcs.prev-k",
    keys: "k",
    label: t("steward.npcs.shortcut-list-nav"),
    scope: "List",
    when: (event) => !hasOpenMenuOrListbox(event.target),
    run: () => moveSelection(-1),
  })
  useShortcut({
    id: "npcs.open",
    keys: "Enter",
    label: t("steward.npcs.shortcut-list-open"),
    scope: "List",
    when: (event) => activeId !== null && isNpcListEnterTarget(event.target),
    run: () => {
      if (activeId) open(activeId)
    },
  })

  const playNpc = async (npc: Npc) => {
    try {
      const asked = await api<CommandAsked>("/api/npc-preview", { method: "POST", body: { npc, language: "en" } })
      const run = await finalRun(client, asked.id)
      if (run.status === "DONE" || run.status === "CANCELLED") return
      if (run.status === "REFUSED" || run.status === "EXPIRED") toast.error(t("steward.answer.take-in-offline"))
      else toast.error(t("steward.npcs.not-played"), { description: run.result ? message(run.result) : undefined })
    } catch (error) {
      toast.error(t("steward.npcs.not-played"), { description: errorMessage(error) })
    }
  }

  const duplicateNpc = (id: string) => {
    duplicate.mutate(id, {
      onSuccess: (view) => toast.success(t("steward.npcs.duplicated", { name: npcTitle(view.npc) })),
      onError: (error) => toast.error(errorMessage(error)),
    })
  }

  const confirmDelete = async () => {
    if (!deleting) return
    const target = deleting
    if (target.view) {
      await remove.mutateAsync(target.id)
    }
    setNpcDraft(target.id, undefined)
    setDeleting(null)
    toast.success(t("steward.npcs.deleted", { name: npcTitle(target.npc) }))
  }

  const columns: Column<Row>[] = [
    {
      head: t("steward.npcs.name"),
      grow: true,
      sortKey: "name",
      phone: { line: 1, side: "wide" },
      waiting: <SkeletonText width="long" className="max-w-40" />,
      render: (row) => (
        <NpcNameCell
          row={row}
          linkRef={(element) => {
            if (element) rowLinks.current.set(row.id, element)
            else rowLinks.current.delete(row.id)
          }}
          onFocus={() => setSelectedId(row.id)}
        />
      ),
    },
    {
      head: t("steward.npcs.place"),
      phone: (row) => (row.npc.place.world.trim() === "" ? null : { line: 3, side: "wide" }),
      render: (row) =>
        row.npc.place.world.trim() === "" ? null : (
          <span className="flex items-baseline gap-x-3 whitespace-nowrap">
            <span>{row.npc.place.world}</span>
            <Coordinate axis="X" value={row.npc.place.x} />
            <Coordinate axis="Y" value={row.npc.place.y} />
            <Coordinate axis="Z" value={row.npc.place.z} />
          </span>
        ),
    },
    {
      head: t("steward.npcs.steps"),
      end: true,
      sortKey: "steps",
      phone: (row) => ({ line: row.npc.place.world.trim() === "" ? 3 : 4, side: "start", labelled: true }),
      className: "tnum",
      render: (row) => t("steward.npcs.step-count", { count: row.npc.dialogue.steps.length }),
    },
    {
      head: t("steward.npcs.versions"),
      end: true,
      sortKey: "version",
      phone: { line: 2, side: "wide" },
      render: (row) => (
        <span className="flex flex-wrap items-center gap-1.5 @rows:flex-nowrap @rows:justify-end @rows:whitespace-nowrap">
          {row.changed && row.view ? <StatusBadge tone="warn">{t("steward.npcs.changed")}</StatusBadge> : null}
          <Badge variant="secondary">
            {row.view ? t("steward.npcs.live", { version: row.view.version }) : t("steward.npcs.not-published")}
          </Badge>
        </span>
      ),
    },
    {
      head: "",
      end: true,
      phone: "action",
      render: (row) => (
        <NpcRowActions
          row={row}
          onEdit={open}
          onPlay={(npc) => void playNpc(npc)}
          onDuplicate={duplicateNpc}
          onDelete={setDeleting}
          duplicating={duplicate.isPending}
        />
      ),
    },
  ]

  return (
    <section className="flex flex-col gap-4">
      <FilterBar>
        <SearchField
          inputRef={searchRef}
          value={query}
          onValueChange={setQuery}
          shortcut="/"
          label={t("steward.npcs.search")}
          placeholder={t("steward.npcs.search-hint")}
          onKeyDown={(event) => {
            if (event.key === "Escape") {
              if (query !== "") setQuery("")
              else searchRef.current?.blur()
            } else if (event.key === "ArrowDown" && visibleRows.length > 0) {
              event.preventDefault()
              selectRow(visibleRows[0].id)
            } else if (event.key === "Enter" && visibleRows.length > 0) {
              event.preventDefault()
              open(visibleRows[0].id)
            }
          }}
        />
        {worlds.length > 0 ? (
          <Select value={world} onValueChange={setWorld}>
            <SelectTrigger aria-label={t("steward.npcs.world-filter")} className="w-40">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value={ALL_WORLDS}>{t("steward.npcs.all-worlds")}</SelectItem>
              {worlds.map((name) => (
                <SelectItem key={name} value={name}>
                  {name}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        ) : null}
      </FilterBar>

      <QueryState
        query={npcs}
        isEmpty={() => allRows.length === 0 || visibleRows.length === 0}
        empty={{ title: allRows.length === 0 ? t("steward.npcs.none") : t("steward.npcs.no-match") }}
      >
        {(views) => (
          <DataTable
            columns={columns}
            rows={views === undefined ? undefined : visibleRows}
            rowKey={(row) => row.id}
            waiting={4}
            selectedKey={activeId}
            sort={sort}
            onSortChange={setSort}
            onRowClick={(row) => open(row.id)}
          />
        )}
      </QueryState>

      <AskThenAct
        open={deleting !== null}
        onOpenChange={(openNow) => {
          if (!openNow) setDeleting(null)
        }}
        title={deleting ? t("steward.npcs.delete-ask", { name: npcTitle(deleting.npc) }) : ""}
        description={t("steward.npcs.delete-note")}
        action={t("steward.npcs.delete")}
        destructive
        act={confirmDelete}
      />
    </section>
  )
}

/** How a dialogue types, zooms and ends, for every NPC on every server. A palette hit on one of them lands here. */
function DialogueSettings({ target }: { target: Target | null }) {
  const configs = useConfigs()
  const descriptors = useDescriptors()
  const location = configs.data?.find((each) => each.path === DIALOGUE_FILE)
  if (configs.isSuccess && location === undefined) return null
  return (
    <Panel title={t("steward.npcs.dialogue-settings")}>
      <QueryState query={configs} rows={4}>
        {() =>
          location ? (
            <SettingsService value={NETWORK}>
              <ConfigFile item={fileItemOf(location, descriptors.data ?? [])} target={target} />
            </SettingsService>
          ) : null
        }
      </QueryState>
    </Panel>
  )
}
