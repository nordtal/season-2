import { ArrowDownIcon, CaretRightIcon, DownloadSimpleIcon, PaperPlaneTiltIcon } from "@/components/ui/icons"
import { Hint } from "@/components/steward/status"
import { SearchField } from "@/components/steward/filter-bar"
import { TERM_ICON } from "@/components/steward/term-icons"
import { useCallback, useLayoutEffect, useMemo, useRef, useState, type RefObject } from "react"

import { continuesPrevious, parseLogLine } from "@/lib/log-line"
import { prefersReducedMotion, scrollBehavior } from "@/lib/motion"
import { notify } from "@/lib/notify"
import type { Level, ParsedLine } from "@/lib/log-line"
import { complete, suggest } from "@/lib/command-tree"
import type { Word } from "@/lib/command-tree"
import { useCommandTree, useConsole } from "@/lib/queries"
import { useShortcut } from "@/lib/shortcuts"
import { DEFAULT_LIMIT, STEPS, useLogStream } from "@/lib/use-log-stream"
import type { LogEntry } from "@/lib/use-log-stream"
import { Button } from "@/components/ui/button"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { cn } from "@/lib/utils"
import { t } from "@/lib/texts"

/**
 * The stream reconnects by itself. The log scrolls inside its own box with the newest line above the command input.
 * Scrolling away stops following until the arrow brings it back, and a command sent meanwhile keeps the place.
 */
export function ServiceConsole({
  name,
  hasConsole,
  capacity,
  offline,
  active = true,
}: {
  name: string
  hasConsole: boolean
  offline?: "going" | "gone"
  capacity: number | undefined
  /** Reconnects when a stopped container starts again. */
  active?: boolean
}) {
  const [limit, setLimit] = useState<number>(DEFAULT_LIMIT)
  const stream = useLogStream(name, limit, active)
  const [query, setQuery] = useState("")
  const findInput = useRef<HTMLInputElement>(null)

  const steps = offeredSteps(capacity)

  useShortcut({
    id: "console-find",
    keys: "Mod+F",
    label: t("steward.service-page.find-in"),
    scope: "Editor",
    allowInInput: true,
    run: () => {
      findInput.current?.focus()
      findInput.current?.select()
    },
  })

  const allRows = useMemo(() => buildRows(stream.entries), [stream.entries])
  const allSeqs = useMemo(() => new Set(allRows.map((row) => row.entry.seq)), [allRows])
  const filtering = query.trim() !== ""
  const shownRows = useMemo(() => filterRows(allRows, query), [allRows, query])
  const shown = useMemo(() => shownRows.map((row) => row.entry), [shownRows])

  return (
    <section
      aria-label={t("steward.service-page.console")}
      className="relative flex min-h-60 flex-1 flex-col overflow-hidden rounded-lg border border-border bg-card font-mono text-caption leading-5 text-card-foreground sm:min-h-80"
    >
      <div
        data-slot="console-controls"
        className="flex shrink-0 items-center gap-1 border-b border-border p-1 font-sans"
      >
        <div className="flex min-w-0 flex-1 items-center gap-2 sm:max-w-field-lg">
          <SearchField
            compact
            value={query}
            onValueChange={setQuery}
            inputRef={findInput}
            label={t("steward.service-page.find-in")}
            placeholder={t("steward.service-page.find")}
            onKeyDown={(event) => {
              if (event.key === "Escape" && query) {
                event.preventDefault()
                setQuery("")
              }
            }}
          />
          {filtering ? (
            <span
              data-slot="console-matches"
              aria-live="polite"
              className="shrink-0 font-sans text-caption text-muted-foreground tabular-nums"
            >
              {t("steward.service-page.matches", { count: shown.filter((entry) => entry.kind === "line").length })}
            </span>
          ) : null}
        </div>
        {stream.stopped ? (
          <span className="truncate font-sans text-caption text-muted-foreground max-sm:hidden">
            {t("steward.service-page.stopped-log")}
          </span>
        ) : stream.gap ? (
          <span role="status" data-slot="console-gap" className="truncate font-sans text-caption text-muted-foreground">
            {t("steward.service-page.log-gap")}
          </span>
        ) : null}
        <div className="flex-1 max-sm:hidden" />
        <Select value={String(limit)} onValueChange={(value) => setLimit(Number(value))}>
          <SelectTrigger
            aria-label={t("steward.service-page.lines")}
            className="border-0 bg-transparent font-sans text-foreground shadow-none hover:bg-control dark:bg-transparent dark:hover:bg-control [&_svg]:text-foreground"
          >
            <SelectValue />
          </SelectTrigger>
          <SelectContent position="popper" align="end">
            {steps.map((step) => (
              <SelectItem key={step} value={String(step)}>
                {t("steward.service-page.line-count", { lines: step })}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
        <Hint tip={t("steward.service-page.download")}>
          <Button
            type="button"
            variant="ghost"
            size="icon"
            onClick={() => download(name, shown)}
            disabled={!shown.some((entry) => entry.kind === "line")}
            aria-label={t("steward.service-page.download")}
          >
            <DownloadSimpleIcon aria-hidden />
          </Button>
        </Hint>
      </div>

      {stream.failure && offline ? (
        <div
          role="status"
          className="flex flex-1 flex-col items-center justify-center gap-1 px-6 text-center font-sans"
        >
          <TERM_ICON.down className="mb-1 size-6 text-muted-foreground" aria-hidden />
          <p className="text-body text-foreground">
            {offline === "going" ? t("steward.service-page.going-offline") : t("steward.service-page.offline")}
          </p>
        </div>
      ) : stream.failure ? (
        <div role="alert" className="flex flex-1 flex-col items-center justify-center gap-1 px-6 text-center font-sans">
          <TERM_ICON.warning className="mb-1 size-6 text-muted-foreground" aria-hidden />
          <p className="text-body text-foreground">{t("steward.service-page.log-unreachable")}</p>
          <p className="text-caption text-muted-foreground">{stream.failure}</p>
        </div>
      ) : offline === "gone" && !stream.entries.some((entry) => entry.kind === "line") ? (
        /** A stopped container that never wrote a line has no log to wait for. */
        <div
          role="status"
          className="flex flex-1 flex-col items-center justify-center gap-1 px-6 text-center font-sans"
        >
          <TERM_ICON.down className="mb-1 size-6 text-muted-foreground" aria-hidden />
          <p className="text-body text-foreground">{t("steward.service-page.offline")}</p>
        </div>
      ) : (
        <LogLines rows={shownRows} allSeqs={allSeqs} liveFrom={stream.liveFrom} filtering={filtering} query={query} />
      )}

      {hasConsole ? (
        <div data-slot="console-input" className="shrink-0 border-t border-border">
          <ConsoleLine name={name} offline={offline} sessionEnded={stream.sessionEnded !== null} />
        </div>
      ) : null}
    </section>
  )
}

/** The lowest step is always offered, and the window says when it runs dry. */
export function offeredSteps(capacity: number | undefined): number[] {
  return STEPS.filter((step) => step === DEFAULT_LIMIT || (capacity ?? 0) >= step)
}

function pad(value: number): string {
  return String(value).padStart(2, "0")
}

/** The filter applies and the markers are left out. */
function download(name: string, entries: LogEntry[]) {
  const text = entries
    .filter((entry) => entry.kind === "line")
    .map((entry) => entry.text)
    .join("\n")
  const now = new Date()
  const stamp = `${now.getFullYear()}${pad(now.getMonth() + 1)}${pad(now.getDate())}-${pad(now.getHours())}${pad(now.getMinutes())}`
  const url = URL.createObjectURL(new Blob([`${text}\n`], { type: "text/plain" }))
  const link = document.createElement("a")
  link.href = url
  link.download = `${name}-${stamp}.log`
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 0)
}

const LEVEL_TEXT: Record<Level, string> = {
  TRACE: "text-muted-foreground",
  DEBUG: "text-muted-foreground",
  INFO: "text-foreground",
  WARN: "text-warning",
  ERROR: "text-destructive-text",
}

/**
 * Each entry is parsed once and not on every render, because entries keep their identity while they stay.
 */
const parsed = new WeakMap<LogEntry, ParsedLine>()
function parse(entry: LogEntry): ParsedLine {
  let line = parsed.get(entry)
  if (!line) {
    line = parseLogLine(entry.text)
    parsed.set(entry, line)
  }
  return line
}

type Row = { entry: LogEntry; line: ParsedLine | null; level: Level | null }

/** Parses every entry once in unfiltered order so stack-trace continuations keep their parent severity. */
function buildRows(entries: LogEntry[]): Row[] {
  const out: Row[] = []
  let carried: Level | null = null
  for (const entry of entries) {
    if (entry.kind !== "line") {
      out.push({ entry, line: null, level: null })
      carried = null
      continue
    }
    const line = parse(entry)
    if (line.kind === "parsed") {
      carried = line.level
      out.push({ entry, line, level: line.level })
    } else {
      out.push({ entry, line, level: continuesPrevious(line.text) ? carried : null })
    }
  }
  return out
}

/** Filters against rendered visible fields only and hides empty archive run headings. */
function filterRows(rows: Row[], query: string): Row[] {
  const needle = query.trim().toLowerCase()
  if (!needle) return rows
  const out: Row[] = []
  let pendingRun: Row | null = null
  for (const row of rows) {
    if (row.entry.kind === "run") {
      pendingRun = row
      continue
    }
    if (row.entry.kind !== "line") continue
    const visible =
      row.line?.kind === "parsed"
        ? `${row.line.time} ${row.line.source} ${row.line.text}`
        : (row.line?.text ?? row.entry.text)
    if (!visible.toLowerCase().includes(needle)) continue
    if (pendingRun) {
      out.push(pendingRun)
      pendingRun = null
    }
    out.push(row)
  }
  return out
}

const FOLLOWING = 8
const AWAY = 48

type ReadingAnchor = { seq: number; offsetTop: number }

function firstVisibleAnchor(pane: HTMLDivElement, rows: Row[]): ReadingAnchor | null {
  const items = pane.querySelectorAll<HTMLElement>("[data-seq]")
  for (const item of items) {
    const top = item.offsetTop
    const bottom = top + item.offsetHeight
    if (bottom > pane.scrollTop) {
      const seq = Number(item.dataset.seq)
      if (Number.isFinite(seq)) return { seq, offsetTop: top - pane.scrollTop }
    }
  }
  const first = rows[0]
  return first ? { seq: first.entry.seq, offsetTop: 0 } : null
}

/** Lines in one frame from which the log counts as a burst. */
const BURST_FRAME = 4
/** Lines in one second from which the log counts as a burst. */
const BURST_SECOND = 10
/** How long the log must stay quiet after a burst before new lines move again. */
const BURST_QUIET = 1000
const LINE_IN: Keyframe[] = [{ opacity: 0 }, { opacity: 1 }]
const LINE_IN_TIMING: KeyframeAnimationOptions = { duration: 180, easing: "ease-out" }

/**
 * Fades in a line that is new while the reader follows the log. It stays still for history, a replay, a filter, a
 * hidden tab, a burst and a reader who asks for reduced motion.
 */
function useLineMotion(
  box: RefObject<HTMLDivElement | null>,
  entries: LogEntry[],
  liveFrom: number,
  still: () => boolean,
) {
  const newest = useRef(entries.at(-1)?.seq ?? -1)
  const arrivals = useRef<number[]>([])
  const quietUntil = useRef(0)
  useLayoutEffect(() => {
    if (!Number.isFinite(liveFrom)) {
      newest.current = -1
      return
    }
    const last = entries.at(-1)?.seq ?? -1
    const previous = newest.current
    if (last > previous) newest.current = last
    if (last <= previous) return
    const fresh = entries.filter((entry) => entry.seq > previous && entry.seq >= liveFrom)
    if (fresh.length === 0) return
    const now = performance.now()
    arrivals.current = arrivals.current.filter((at) => now - at < 1000).concat(fresh.map(() => now))
    const burst = fresh.length >= BURST_FRAME || arrivals.current.length > BURST_SECOND
    if (burst || now < quietUntil.current) {
      quietUntil.current = now + BURST_QUIET
      return
    }
    if (still() || document.visibilityState !== "visible") return
    if (prefersReducedMotion()) return
    const pane = box.current
    if (!pane) return
    for (const entry of fresh) {
      const row = pane.querySelector<HTMLElement>(`[data-seq="${entry.seq}"]`)
      if (row && typeof row.animate === "function") row.animate(LINE_IN, LINE_IN_TIMING)
    }
  }, [box, entries, liveFrom, still])
}

function LogLines({
  rows,
  allSeqs,
  liveFrom,
  filtering,
  query,
}: {
  rows: Row[]
  allSeqs: ReadonlySet<number>
  liveFrom: number
  filtering: boolean
  query: string
}) {
  const box = useRef<HTMLDivElement>(null)
  const pinned = useRef(true)
  const anchor = useRef<ReadingAnchor | null>(null)
  const pausedBeforeFilter = useRef<ReadingAnchor | null>(null)
  const wasFiltering = useRef(false)
  const prevQuery = useRef(query)
  const [away, setAway] = useState(false)
  const [anchorEvicted, setAnchorEvicted] = useState(false)
  const entries = useMemo(() => rows.map((row) => row.entry), [rows])
  const still = useCallback(() => filtering || !pinned.current, [filtering])
  useLineMotion(box, entries, liveFrom, still)

  useLayoutEffect(() => {
    const queryChanged = query !== prevQuery.current
    prevQuery.current = query
    const enteringFilter = filtering && !wasFiltering.current
    const leavingFilter = !filtering && wasFiltering.current
    wasFiltering.current = filtering

    if (enteringFilter && !pinned.current && anchor.current) {
      pausedBeforeFilter.current = anchor.current
    }

    const pane = box.current
    if (!pane || rows.length === 0) return

    const scrollToSeq = (seq: number, offsetTop = 0) => {
      const el = pane.querySelector<HTMLElement>(`[data-seq="${seq}"]`)
      pane.scrollTop = el ? Math.max(0, el.offsetTop - offsetTop) : 0
    }

    if (enteringFilter || (filtering && queryChanged)) {
      if (!pinned.current) {
        const refAnchor = pausedBeforeFilter.current ?? anchor.current
        const target = refAnchor ? (rows.find((row) => row.entry.seq >= refAnchor.seq) ?? rows.at(-1)) : rows[0]
        if (target) {
          anchor.current = { seq: target.entry.seq, offsetTop: 0 }
          scrollToSeq(target.entry.seq)
        }
      } else {
        pane.scrollTop = pane.scrollHeight
      }
      return
    }

    if (leavingFilter) {
      const saved = pausedBeforeFilter.current
      pausedBeforeFilter.current = null
      if (!pinned.current && saved) {
        if (rows.some((row) => row.entry.seq === saved.seq)) {
          anchor.current = saved
          scrollToSeq(saved.seq, saved.offsetTop)
        } else {
          const fallback = rows.find((row) => row.entry.seq > saved.seq) ?? rows[0]
          anchor.current = { seq: fallback.entry.seq, offsetTop: 0 }
          scrollToSeq(fallback.entry.seq)
          setAnchorEvicted(true)
          setAway(true)
        }
        return
      }
    }

    if (pinned.current) {
      pane.scrollTop = pane.scrollHeight
      return
    }

    const currentAnchor = anchor.current
    if (!currentAnchor) return
    if (rows.some((row) => row.entry.seq === currentAnchor.seq)) {
      scrollToSeq(currentAnchor.seq, currentAnchor.offsetTop)
    } else {
      const fallback = rows.find((row) => row.entry.seq > currentAnchor.seq) ?? rows[0]
      anchor.current = { seq: fallback.entry.seq, offsetTop: 0 }
      scrollToSeq(fallback.entry.seq)
      if (!allSeqs.has(currentAnchor.seq)) {
        setAnchorEvicted(true)
      }
      setAway(true)
    }
  }, [rows, allSeqs, filtering, query])

  if (rows.length === 0) {
    return (
      <div
        data-slot={filtering ? "console-no-matches" : "console-waiting"}
        className="flex flex-1 items-center justify-center font-sans text-caption text-muted-foreground"
      >
        {filtering ? t("steward.service-page.no-log-matches") : t("steward.service-page.waiting-for-log")}
      </div>
    )
  }

  return (
    <div className="relative flex min-h-0 flex-1 flex-col">
      {anchorEvicted ? (
        <div
          role="status"
          data-slot="console-anchor-evicted"
          className="shrink-0 border-b border-border bg-card px-3 py-1 font-sans text-caption text-muted-foreground"
        >
          {t("steward.service-page.anchor-evicted")}
        </div>
      ) : null}
      <div
        ref={box}
        onScroll={(event) => {
          const el = event.currentTarget
          const distance = el.scrollHeight - el.scrollTop - el.clientHeight
          const isFollowing = distance <= FOLLOWING
          pinned.current = isFollowing
          setAway(distance > AWAY)
          if (isFollowing) {
            anchor.current = null
            setAnchorEvicted(false)
          } else {
            anchor.current = firstVisibleAnchor(el, rows)
          }
        }}
        role="region"
        aria-label={t("steward.service-page.log")}
        tabIndex={0}
        className="min-h-0 flex-1 overflow-auto rounded-sm px-2 py-2 outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset sm:px-3"
      >
        <div className="grid grid-cols-1 gap-x-3 sm:grid-cols-[auto_auto_1fr]">
          {rows.map(({ entry, line, level }) =>
            line === null ? (
              <div key={entry.seq} data-seq={entry.seq} className="col-span-full py-1 font-sans text-muted-foreground">
                {entry.kind === "end" ? entry.text || t("steward.service-page.nothing-older") : entry.text}
              </div>
            ) : line.kind === "parsed" ? (
              <div
                key={entry.seq}
                data-seq={entry.seq}
                className="col-span-full flex flex-wrap gap-x-3 pt-1 sm:grid sm:grid-cols-subgrid sm:pt-0"
              >
                <span className="text-muted-foreground tabular-nums select-none">{line.time}</span>
                {/* A phone wraps the line and shows the whole source; a desktop's column truncates it to the tip. */}
                <Hint tip={line.source}>
                  <span className="text-muted-foreground sm:max-w-48 sm:truncate">{line.source}</span>
                </Hint>
                <span
                  className={cn(
                    "min-w-0 basis-full break-words whitespace-pre-wrap sm:basis-auto",
                    LEVEL_TEXT[line.level],
                  )}
                >
                  {line.text}
                </span>
              </div>
            ) : (
              <div
                key={entry.seq}
                data-seq={entry.seq}
                className={cn(
                  "break-words whitespace-pre-wrap",
                  continuesPrevious(line.text) ? "max-sm:pl-3 sm:col-start-3" : "col-span-full",
                  level ? LEVEL_TEXT[level] : LEVEL_TEXT.INFO,
                )}
              >
                {line.text}
              </div>
            ),
          )}
        </div>
      </div>
      {away ? (
        <Hint tip={t("steward.service-page.newest")}>
          <Button
            type="button"
            variant="secondary"
            size="icon"
            onClick={() => {
              const pane = box.current
              if (!pane) return
              pinned.current = true
              anchor.current = null
              setAnchorEvicted(false)
              setAway(false)
              pane.scrollTo({ top: pane.scrollHeight, behavior: scrollBehavior() })
            }}
            aria-label={t("steward.service-page.newest")}
            className="absolute right-3 bottom-2 rounded-full shadow-sm"
          >
            <ArrowDownIcon aria-hidden />
          </Button>
        </Hint>
      ) : null}
    </div>
  )
}

/**
 * The up arrow walks a history that is not persisted, so the next person at this browser cannot read it.
 */
function ConsoleLine({
  name,
  offline,
  sessionEnded = false,
}: {
  name: string
  offline?: "going" | "gone"
  sessionEnded?: boolean
}) {
  const send = useConsole(name)
  const tree = useCommandTree(name)
  const field = useRef<HTMLInputElement>(null)
  const submitting = useRef(false)
  const [command, setCommand] = useState("")
  const [history, setHistory] = useState<string[]>([])
  const [cursor, setCursor] = useState(-1)
  const [suggesting, setSuggesting] = useState(false)
  const [highlight, setHighlight] = useState(0)
  const disabled = offline !== undefined || sessionEnded

  const offered = useMemo(
    () => (!disabled && suggesting && command ? suggest(tree.data?.nodes ?? [], command) : null),
    [disabled, suggesting, command, tree.data],
  )
  const words = offered?.words ?? []
  const open = !disabled && offered !== null && (words.length > 0 || offered.arguments.length > 0)
  const chosen = Math.min(highlight, words.length - 1)
  const placeholder = sessionEnded
    ? t("steward.service-page.session-ended")
    : offline === "going"
      ? t("steward.service-page.going-offline")
      : offline === "gone"
        ? t("steward.service-page.offline")
        : "list"

  const take = (word: Word) => {
    if (!offered) return
    setCommand(complete(command, offered.from, word))
    setHighlight(0)
    field.current?.focus()
  }

  return (
    <form
      id="console"
      className="relative flex min-w-0 shrink-0 items-center gap-2 py-1 pr-1 pl-3"
      onSubmit={(event) => {
        event.preventDefault()
        if (disabled || submitting.current || send.isPending) return
        const line = command.trim()
        if (!line) return
        submitting.current = true
        setSuggesting(false)
        const commandId =
          typeof crypto !== "undefined" && typeof crypto.randomUUID === "function"
            ? crypto.randomUUID()
            : `${Date.now()}-${Math.random().toString(36).slice(2)}`
        send.mutate(
          { command: line, commandId },
          {
            onSuccess: () => {
              setHistory((previous) => [line, ...previous].slice(0, 20))
              setCursor(-1)
              setCommand("")
              field.current?.focus()
            },
            onError: (error) => {
              notify.failed(error, t("steward.service-page.not-sent"))
              field.current?.focus()
            },
            onSettled: () => {
              submitting.current = false
            },
          },
        )
      }}
    >
      <CaretRightIcon className="size-3 shrink-0 text-muted-foreground" aria-hidden />
      <input
        ref={field}
        id="console-command"
        role="combobox"
        aria-expanded={open}
        aria-controls="console-suggestions"
        aria-autocomplete="list"
        aria-activedescendant={open && chosen >= 0 ? `console-suggestion-${chosen}` : undefined}
        disabled={disabled}
        value={command}
        onChange={(event) => {
          setCommand(event.target.value)
          setSuggesting(true)
          setHighlight(0)
        }}
        onBlur={() => setSuggesting(false)}
        onKeyDown={(event) => {
          if (open && chosen >= 0 && (event.key === "ArrowDown" || event.key === "ArrowUp")) {
            event.preventDefault()
            const step = event.key === "ArrowDown" ? 1 : words.length - 1
            setHighlight((chosen + step) % words.length)
          } else if (open && chosen >= 0 && event.key === "Tab" && !event.shiftKey) {
            event.preventDefault()
            take(words[chosen])
          } else if (open && event.key === "Escape") {
            event.preventDefault()
            setSuggesting(false)
          } else if (event.key === "ArrowUp" && history.length > 0) {
            event.preventDefault()
            const next = Math.min(cursor + 1, history.length - 1)
            setCursor(next)
            setCommand(history[next])
            setSuggesting(false)
          } else if (event.key === "ArrowDown" && cursor >= 0) {
            event.preventDefault()
            const next = cursor - 1
            setCursor(next)
            setCommand(next < 0 ? "" : history[next])
            setSuggesting(false)
          }
        }}
        placeholder={placeholder}
        aria-label={t("steward.service-page.send-line")}
        className="min-w-0 flex-1 self-stretch bg-transparent text-body max-md:text-base text-foreground outline-none placeholder:text-muted-foreground/60 disabled:cursor-not-allowed disabled:opacity-50"
        autoComplete="off"
        autoCapitalize="off"
        autoCorrect="off"
        spellCheck={false}
      />
      <Hint tip={t("steward.service-page.send")}>
        <Button
          type="submit"
          variant="ghost"
          size="icon"
          disabled={disabled || !command.trim() || send.isPending}
          aria-label={t("steward.service-page.send")}
        >
          <PaperPlaneTiltIcon aria-hidden />
        </Button>
      </Hint>
      {open && offered ? (
        <ConsoleSuggestions words={words} expected={offered.arguments} chosen={chosen} onTake={take} />
      ) : null}
    </form>
  )
}

/**
 * A tap takes a word without moving the focus from the field, so the keyboard on a phone stays up.
 */
function ConsoleSuggestions({
  words,
  expected,
  chosen,
  onTake,
}: {
  words: Word[]
  expected: string[]
  chosen: number
  onTake: (word: Word) => void
}) {
  return (
    <ul
      id="console-suggestions"
      role="listbox"
      aria-label={t("steward.service-page.commands")}
      className="absolute inset-x-0 bottom-full z-20 max-h-60 overflow-y-auto border-y border-border bg-popover py-1 text-popover-foreground shadow-lg sm:right-auto sm:left-4 sm:w-72 sm:rounded-t-md sm:border-x"
    >
      {words.map((word, index) => (
        <li
          key={word.name}
          id={`console-suggestion-${index}`}
          role="option"
          aria-selected={index === chosen}
          ref={index === chosen ? (option) => option?.scrollIntoView?.({ block: "nearest" }) : undefined}
          onMouseDown={(event) => event.preventDefault()}
          onClick={() => onTake(word)}
          className={cn(
            "flex h-8 cursor-pointer items-center truncate px-3 pointer-coarse:min-h-control",
            index === chosen ? "bg-accent text-accent-foreground" : "hover:bg-control",
          )}
        >
          {word.name}
        </li>
      ))}
      {expected.map((argument) => (
        <li
          key={`<${argument}>`}
          role="option"
          aria-selected={false}
          aria-disabled
          className="flex h-8 items-center truncate px-3 text-muted-foreground pointer-coarse:min-h-control"
        >
          {`<${argument}>`}
        </li>
      ))}
    </ul>
  )
}
