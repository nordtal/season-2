import { CopyIcon, PencilSimpleIcon, PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useQueryClient } from "@tanstack/react-query"
import { Link, useNavigate, useParams, useSearch } from "@tanstack/react-router"
import { useMemo, useRef, useState } from "react"
import { toast } from "sonner"

import { api, type CommandAsked, type Npc, type NpcView } from "@/lib/api"
import { notify } from "@/lib/notify"
import { blankNpc, duplicateNpcDraft } from "@/lib/npc"
import { npcPath } from "@/lib/npc-paths"
import { readNpcDraft, setNpcDraft, startNpcDraft, useNpcDraft, useNpcDraftIds } from "@/lib/npc-drafts"
import { finalRun } from "@/lib/queries-commands"
import { useNpcs, useRemoveNpc } from "@/lib/queries-npcs"
import { message, t } from "@/lib/texts"
import { cutOff } from "@/lib/utils"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { DataTable, type Column, type Sort } from "@/components/steward/data-table"
import { FilterBar, FilterChoice, FilterMenu, SearchField } from "@/components/steward/filter-bar"
import { listSearch, useListState, type ListSearch } from "@/lib/list-state"
import { NpcEditor, npcTitle } from "@/components/steward/npc/editor"
import { NpcHead } from "@/components/steward/npc/preview"
import { PageHead } from "@/components/steward/page-head"
import { QueryState, SkeletonText } from "@/components/steward/query-state"
import { RowActions as SharedRowActions, type RowAction } from "@/components/steward/row-actions"
import { focusField } from "@/components/steward/settings-kit/workspace"
import { SettingsService } from "@/components/steward/reference-picker"
import { NETWORK } from "@/components/steward/settings"
import { NpcDialogueSettings } from "@/components/steward/settings-topics/npc-dialogue"
import { Hint, StatusBadge } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import {
  ResponsiveDialog,
  ResponsiveDialogContent,
  ResponsiveDialogHeader,
  ResponsiveDialogTitle,
  ResponsiveDialogTrigger,
} from "@/components/ui/responsive-dialog"

/** A row of the list: a published NPC, or the draft of one that was never published. */
type Row = { id: string; npc: Npc; view?: NpcView; changed: boolean }

type PageTab = "list" | "defaults"

/** What `/npcs` keeps in its URL. The list is the default and is never written. */
/** The list's one filter in the URL: the world an NPC stands in. */
const NPC_FILTERS = ["world"] as const

const BY_NAME: Sort = { key: "name", descending: false }

export function npcsSearch(raw: Record<string, unknown>): { tab?: PageTab; field?: string } & ListSearch<"world"> {
  const list = listSearch(raw, NPC_FILTERS)
  if (raw.tab !== "defaults") return list
  return typeof raw.field === "string" && raw.field !== ""
    ? { ...list, tab: "defaults", field: raw.field }
    : { ...list, tab: "defaults" }
}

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
function NpcNameCell({ row }: { row: Row }) {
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
            {...npcPath(npc.id)}
            onPointerEnter={checkCut}
            onFocus={checkCut}
            className="truncate rounded-sm font-medium outline-none focus-visible:ring-2 focus-visible:ring-ring"
          >
            {title}
          </Link>
        </Hint>
        {showGerman ? (
          <span lang="de" className="truncate text-xs text-muted-foreground">
            {de}
          </span>
        ) : de === "" ? (
          <span className="flex">
            <StatusBadge tone="warn">{t("steward.npcs.no-german-name")}</StatusBadge>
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
}: {
  row: Row
  onEdit: (id: string) => void
  onPlay: (npc: Npc) => void
  onDuplicate: (row: Row) => void
  onDelete: (row: Row) => void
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
        ]
      : []),
    {
      key: "duplicate",
      label: t("steward.npcs.duplicate"),
      icon: <CopyIcon aria-hidden />,
      onSelect: () => onDuplicate(row),
    },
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

/** The NPCs route with its dialogue defaults drawer and NPC list. */
export function NpcsPage() {
  const navigate = useNavigate()
  const search = useSearch({ strict: false })
  const defaultsOpen = "tab" in search && search.tab === "defaults"
  const focus = defaultsOpen && "field" in search && typeof search.field === "string" ? search.field : undefined

  const handleDefaultsChange = (open: boolean) => {
    void navigate({ to: "/npcs", search: open ? { tab: "defaults" } : {}, replace: true })
  }

  const create = () => {
    const id = crypto.randomUUID()
    startNpcDraft(id, { npc: blankNpc(id), base: 0 })
    void navigate(npcPath(id))
  }

  return (
    <ResponsiveDialog open={defaultsOpen} onOpenChange={handleDefaultsChange}>
      <div className="flex flex-col gap-6">
        <PageHead
          title={t("steward.npcs.title")}
          actions={
            <>
              <ResponsiveDialogTrigger asChild>
                <Button type="button" variant="outline" size="sm">
                  <TERM_ICON.settings aria-hidden />
                  {t("steward.npcs.dialogue-defaults")}
                </Button>
              </ResponsiveDialogTrigger>
              <Button type="button" size="sm" onClick={create}>
                <PlusIcon aria-hidden />
                {t("steward.npcs.create")}
              </Button>
            </>
          }
        />
        <NpcList />
      </div>
      <ResponsiveDialogContent
        className="sm:max-w-2xl"
        aria-describedby={undefined}
        onOpenAutoFocus={(event) => {
          if (focus === undefined) return
          focusField(focus)
          if (document.activeElement?.id === focus) event.preventDefault()
        }}
      >
        <ResponsiveDialogHeader>
          <ResponsiveDialogTitle>{t("steward.npcs.dialogue-defaults")}</ResponsiveDialogTitle>
        </ResponsiveDialogHeader>
        <div className="max-h-list overflow-y-auto">
          <DialogueSettings focus={focus} />
        </div>
      </ResponsiveDialogContent>
    </ResponsiveDialog>
  )
}

/** One NPC's editor route (`/npcs/$id`). */
export function NpcDetailPage() {
  const { id } = useParams({ from: "/npcs/$id" })
  return <NpcEditor key={id} id={id} />
}

/** Every NPC of the game, and drafts of unpublished ones, with search, world filter, sorting and keyboard navigation. */
function NpcList() {
  const npcs = useNpcs()
  const drafts = useNpcDraftIds()
  const navigate = useNavigate()
  const client = useQueryClient()
  const remove = useRemoveNpc()
  const searchRef = useRef<HTMLInputElement>(null)
  const listRef = useRef<HTMLElement>(null)
  const list = useListState({ filters: NPC_FILTERS, sort: BY_NAME })
  const { q: query, sort } = list
  const world = list.filter("world")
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
        if (world !== "" && row.npc.place.world.trim() !== world) return false
        if (needle !== "" && !haystackOf(row.npc).includes(needle)) return false
        return true
      })
      .toSorted((a, b) => compareRows(a, b, sort))
  }, [allRows, query, world, sort])

  const playNpc = async (npc: Npc) => {
    try {
      const asked = await api<CommandAsked>("/api/npc-preview", { method: "POST", body: { npc, language: "en" } })
      const run = await finalRun(client, asked.id)
      if (run.status === "DONE" || run.status === "CANCELLED") return
      if (run.status === "REFUSED" || run.status === "EXPIRED") toast.error(t("steward.answer.take-in-offline"))
      else toast.error(t("steward.npcs.not-played"), { description: run.result ? message(run.result) : undefined })
    } catch (error) {
      notify.failed(error, t("steward.npcs.not-played"))
    }
  }

  const duplicateNpc = (row: Row) => {
    const id = crypto.randomUUID()
    const draft = duplicateNpcDraft(
      row.npc,
      id,
      allRows.map((entry) => entry.npc),
    )
    startNpcDraft(id, { npc: draft, base: 0 })
    toast.success(t("steward.npcs.duplicated-draft", { name: npcTitle(draft) }))
    void navigate(npcPath(id))
  }

  const confirmDelete = async () => {
    if (!deleting) return
    const target = deleting
    if (target.view) {
      await remove.mutateAsync({ id: target.id, version: target.view.version })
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
      render: (row) => <NpcNameCell row={row} />,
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
        />
      ),
    },
  ]

  return (
    <section ref={listRef} className="flex flex-col gap-4">
      <FilterBar>
        <SearchField
          inputRef={searchRef}
          value={query}
          onValueChange={list.setQ}
          shortcut="/"
          label={t("steward.npcs.search")}
          placeholder={t("steward.npcs.search-hint")}
          onKeyDown={(event) => {
            if (event.key === "Escape") {
              if (query !== "") list.setQ("")
              else searchRef.current?.blur()
            } else if (event.key === "ArrowDown" && visibleRows.length > 0) {
              event.preventDefault()
              listRef.current?.querySelector<HTMLElement>("tbody tr a[href]")?.focus()
            } else if (event.key === "Enter" && visibleRows.length > 0) {
              event.preventDefault()
              open(visibleRows[0].id)
            }
          }}
        />
        {worlds.length > 0 ? (
          <FilterMenu active={list.active} onClear={list.clearFilters}>
            <FilterChoice
              label={t("steward.npcs.world-filter")}
              value={world}
              onValueChange={(next) => list.setFilter("world", next)}
              options={worlds.map((name) => ({ value: name, label: name }))}
            />
          </FilterMenu>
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
            sort={sort}
            onSortChange={list.setSort}
            onRowClick={(row) => open(row.id)}
            keyboard={{ searchRef }}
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
function DialogueSettings({ focus }: { focus?: string }) {
  return (
    <SettingsService value={NETWORK}>
      <NpcDialogueSettings title={t("steward.npcs.dialogue-defaults")} focus={focus} embedded />
    </SettingsService>
  )
}
