import { ArrowUpIcon, CaretRightIcon } from "@/components/ui/icons"
import { Fragment, use, useEffect, useMemo, useRef, useState } from "react"
import { createPortal } from "react-dom"
import type { ReactNode, RefObject } from "react"
import { cn } from "@/lib/utils"

import type { ConfigLocation } from "@/lib/api"
import { setOpened, useOpened } from "@/lib/drafts"
import { type Language } from "@/lib/message-text"
import { scrollBehavior } from "@/lib/motion"
import {
  ancestorsOf,
  filterTree,
  idsBelow,
  leafCount,
  type TreeBranch,
  type TreeLeaf,
  type TreeNode,
} from "@/lib/settings-tree"
import { CONTROL, PhoneBarSlot } from "@/app/frames"
import { Button } from "@/components/ui/button"
import { FilterBar, SearchField } from "@/components/steward/filter-bar"
import { t } from "@/lib/texts"
import { DraftDot } from "@/components/steward/draft-dot"

export type Target = { file: string; id: string; language?: Language; seq: number }

export type FileItem = {
  id: string
  label: string
  readable: boolean
  writable: boolean
  location: ConfigLocation
  editor?: string
}

export type Highlight = { id: string; seq: number; language?: Language }

export function TreeView<L>({
  file,
  nodes,
  draftIds,
  matches,
  notice,
  target,
  renderLeaf,
  save,
  above,
  searchLabel,
}: {
  file: string
  nodes: TreeNode<L>[]
  draftIds: Set<string>
  matches: (value: L, query: string) => boolean
  notice?: string | null
  target: Target | null
  renderLeaf: (leaf: TreeLeaf<L>, highlight: Highlight | null) => ReactNode
  save: ReactNode
  above?: ReactNode
  searchLabel: string
}) {
  const [query, setQuery] = useState("")
  const [highlight, setHighlight] = useState<Highlight | null>(null)
  const opened = useOpened(file)
  const search = useRef<HTMLDivElement>(null)
  const [appliedSeq, setAppliedSeq] = useState(-1)
  /**
   * The branches that the last jump opens. They are kept as state, because the render that finds them is redone before it commits.
   */
  const [jumpChain, setJumpChain] = useState<string[] | null>(null)
  const closedByDefault = useMemo(() => leafCount(nodes) > 12, [nodes])

  const shown = useMemo(
    () => (query.trim() ? filterTree(nodes, (leaf) => matches(leaf.value, query)) : nodes),
    [nodes, query, matches],
  )

  /**
   * Opens the chain to a new jump target during render, so it lands in one commit. `appliedSeq` marks the last target.
   */
  const chainForTarget =
    target && target.file === file && target.seq !== appliedSeq ? ancestorsOf(nodes, target.id) : null

  if (chainForTarget && target) {
    setAppliedSeq(target.seq)
    setJumpChain(chainForTarget)
    setQuery("")
    setHighlight({ id: target.id, seq: target.seq, language: target.language })
  }

  /**
   * Opening a branch writes to the shared draft store, an external system, so this part stays an effect.
   */
  useEffect(() => {
    if (!jumpChain) return
    for (const branch of jumpChain) setOpened(file, branch, true)
  }, [jumpChain, file])

  useEffect(() => {
    if (!highlight) return undefined
    const timeout = window.setTimeout(() => setHighlight(null), 2400)
    return () => window.clearTimeout(timeout)
  }, [highlight])

  const isOpen = (id: string) => (query.trim() ? true : (opened[id] ?? !closedByDefault))

  return (
    <div className="flex flex-col gap-3">
      <FilterBar ref={search}>
        <SearchField value={query} onValueChange={setQuery} label={searchLabel} />
      </FilterBar>
      {notice ? <p className="text-body text-muted-foreground">{notice}</p> : null}
      {above}
      {shown.length === 0 ? (
        <p className="text-body text-muted-foreground">{t("steward.settings.no-match")}</p>
      ) : (
        <NodeList
          nodes={shown}
          isOpen={isOpen}
          onToggle={(id) => setOpened(file, id, !isOpen(id))}
          draftIds={draftIds}
          highlight={highlight}
          renderLeaf={renderLeaf}
        />
      )}
      <PinnedRow>
        <BackToTop at={search} />
        {save}
      </PinnedRow>
    </div>
  )
}

/** Shows once `at` has scrolled out of view. On a phone it sits in the navigation bar, where it covers nothing of the page. */
export function BackToTop({ at }: { at: RefObject<HTMLElement | null> }) {
  const [scrolledAway, setScrolledAway] = useState(false)
  const phoneBar = use(PhoneBarSlot)
  useEffect(() => {
    const node = at.current
    if (!node || typeof IntersectionObserver === "undefined") return undefined
    const observer = new IntersectionObserver(([entry]) => setScrolledAway(!entry.isIntersecting))
    observer.observe(node)
    return () => observer.disconnect()
  }, [at])
  if (!scrolledAway) return null
  if (phoneBar) {
    return createPortal(
      <button
        type="button"
        aria-label={t("steward.settings.back-to-top")}
        className={CONTROL}
        onClick={() => scrollPageToTop(at.current)}
      >
        <ArrowUpIcon className="size-3" aria-hidden />
      </button>,
      phoneBar,
    )
  }
  return (
    <Button
      type="button"
      size="icon"
      aria-label={t("steward.settings.back-to-top")}
      className="pointer-events-auto rounded-full shadow-sm"
      onClick={() => scrollPageToTop(at.current)}
    >
      <ArrowUpIcon aria-hidden />
    </Button>
  )
}

/** Finds the nearest vertically scrolling ancestor of `from`, falling back to the shell scroll area or window. */
function scrollPageToTop(from: Element | null) {
  for (let current = from?.parentElement ?? null; current; current = current.parentElement) {
    const overflowY = getComputedStyle(current).overflowY
    if ((overflowY === "auto" || overflowY === "scroll") && current.scrollHeight > current.clientHeight + 1) {
      current.scrollTo({ top: 0, behavior: scrollBehavior() })
      return
    }
  }
  const page = from?.closest('[data-slot="scroll-area-viewport"]') ?? window
  page.scrollTo({ top: 0, behavior: scrollBehavior() })
}

/** Pins a row to the bottom of the content above the phone's dock and masks the content's bottom padding below it. */
export const PINNED =
  "sticky bottom-(--content-bottom) z-20 after:pointer-events-none after:absolute after:inset-x-0 after:top-full after:h-(--content-bottom) after:bg-background"

export function PinnedRow({ children }: { children: ReactNode }) {
  return <div className={cn(PINNED, "pointer-events-none mt-2 flex items-center justify-end gap-2")}>{children}</div>
}

export function NodeList<L>({
  nodes,
  isOpen,
  onToggle,
  draftIds,
  highlight,
  renderLeaf,
  branchIcon,
  list,
  depth = 0,
}: {
  nodes: TreeNode<L>[]
  isOpen: (id: string) => boolean
  onToggle: (id: string) => void
  draftIds: Set<string>
  highlight: Highlight | null
  renderLeaf: (leaf: TreeLeaf<L>, highlight: Highlight | null) => ReactNode
  /** Drawn before the name, for a list whose branches are things of their own; the caret then follows the name. */
  branchIcon?: (branch: TreeBranch<L>) => ReactNode
  list?: boolean
  /** How many branches this list sits under. */
  depth?: number
}) {
  const groups: Array<TreeLeaf<L>[] | TreeBranch<L>> = []
  for (const node of nodes) {
    const last = groups[groups.length - 1]
    if (node.kind === "leaf") {
      if (Array.isArray(last)) last.push(node)
      else groups.push([node])
    } else {
      groups.push(node)
    }
  }

  return (
    <div className="flex flex-col">
      {groups.map((group) => {
        if (Array.isArray(group)) {
          return (
            <div
              key={`leaves-${group[0].id}`}
              className={cn(
                list ? "flex flex-col" : "grid grid-cols-[repeat(auto-fill,minmax(13rem,1fr))] gap-x-6 gap-y-4 py-2",
                // Under a branch, a leaf's text starts at the branch's name. The first level starts at the search field. A list's caret follows the name, so only the branch's indent applies.
                depth > 0 && !list && "pl-8",
              )}
            >
              {group.map((leaf) => (
                <div key={leaf.id} className={cn("min-w-0", !list && leaf.wide && "col-span-full")}>
                  {renderLeaf(leaf, highlight && leaf.ids.includes(highlight.id) ? highlight : null)}
                </div>
              ))}
            </div>
          )
        }
        const open = isOpen(group.id)
        const count = idsBelow(group).filter((id) => draftIds.has(id)).length
        const caret = (
          <CaretRightIcon
            aria-hidden
            data-caret
            className={cn("size-3 shrink-0 text-muted-foreground transition-transform", open && "rotate-90")}
          />
        )
        return (
          <Fragment key={group.id}>
            <button
              type="button"
              aria-expanded={open}
              onClick={() => onToggle(group.id)}
              className="flex h-8 w-full items-center gap-2 rounded-md px-2 text-left text-body font-medium transition-colors hover:bg-control/60 active:bg-control-hover focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset focus-visible:outline-none"
            >
              {branchIcon ? null : caret}
              {branchIcon?.(group)}
              <span className="flex min-w-0 items-center gap-1 truncate">
                {group.labels.map((label, index) => (
                  <Fragment key={index}>
                    {index > 0 ? (
                      <CaretRightIcon aria-hidden className="size-3 shrink-0 text-muted-foreground" />
                    ) : null}
                    <span className="truncate">{label}</span>
                  </Fragment>
                ))}
              </span>
              {/* A row with an icon keeps the icon column of the file rows, so its caret aligns to the right edge. */}
              {branchIcon ? (
                <span className="ml-auto flex shrink-0 items-center gap-1.5">
                  {count > 0 ? (
                    <span className="flex items-center gap-1.5 text-caption text-muted-foreground tabular-nums">
                      <DraftDot />
                      {count}
                    </span>
                  ) : null}
                  {caret}
                </span>
              ) : count > 0 ? (
                <span className="ml-auto flex shrink-0 items-center gap-1.5 text-caption text-muted-foreground tabular-nums">
                  <DraftDot />
                  {count}
                </span>
              ) : null}
            </button>
            {open ? (
              <div className="pl-4">
                <NodeList
                  nodes={group.children}
                  isOpen={isOpen}
                  onToggle={onToggle}
                  draftIds={draftIds}
                  highlight={highlight}
                  renderLeaf={renderLeaf}
                  branchIcon={branchIcon}
                  list={list}
                  depth={depth + 1}
                />
              </div>
            ) : null}
          </Fragment>
        )
      })}
    </div>
  )
}

export function useLanding(highlight: Highlight | null) {
  const ref = useRef<HTMLDivElement>(null)
  const seq = highlight?.seq
  useEffect(() => {
    if (seq === undefined) return
    ref.current?.scrollIntoView({ behavior: scrollBehavior(), block: "center" })
  }, [seq])
  return ref
}

export const LIT = "bg-accent ring-2 ring-primary ring-offset-4 ring-offset-background"
