import { ArrowDownIcon, CaretRightIcon, DownloadSimpleIcon, PaperPlaneTiltIcon } from "@/components/ui/icons"
import { Hint } from "@/components/steward/status"
import { SearchField } from "@/components/steward/filter-bar"
import { TERM_ICON } from "@/components/steward/term-icons"
import { useCallback, useLayoutEffect, useMemo, useRef, useState, type RefObject } from "react"

import { continuesPrevious, parseLogLine } from "@/lib/log-line"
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

  const shown = useMemo(() => {
    const needle = query.trim().toLowerCase()
    if (!needle) return stream.entries
    return stream.entries.filter((entry) => entry.kind === "line" && entry.text.toLowerCase().includes(needle))
  }, [stream.entries, query])

  const filtering = query.trim() !== ""

  return (
    <section
      aria-label={t("steward.service-page.console")}
      className="relative flex min-h-80 flex-1 flex-col overflow-hidden rounded-xl border border-border bg-card font-mono text-caption leading-5 text-card-foreground sm:text-xs"
    >
      <div data-slot="console-controls" className="flex shrink-0 items-center gap-1 border-b border-border p-1">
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
          <TERM_ICON.down className="mb-1 size-5 text-muted-foreground" aria-hidden />
          <p className="text-sm text-foreground">
            {offline === "going" ? t("steward.service-page.going-offline") : t("steward.service-page.offline")}
          </p>
        </div>
      ) : stream.failure ? (
        <div role="alert" className="flex flex-1 flex-col items-center justify-center gap-1 px-6 text-center font-sans">
          <TERM_ICON.warning className="mb-1 size-5 text-muted-foreground" aria-hidden />
          <p className="text-sm text-foreground">{t("steward.service-page.log-unreachable")}</p>
          <p className="text-xs text-muted-foreground">{stream.failure}</p>
        </div>
      ) : offline === "gone" && !stream.entries.some((entry) => entry.kind === "line") ? (
        /** A stopped container that never wrote a line has no log to wait for. */
        <div
          role="status"
          className="flex flex-1 flex-col items-center justify-center gap-1 px-6 text-center font-sans"
        >
          <TERM_ICON.down className="mb-1 size-5 text-muted-foreground" aria-hidden />
          <p className="text-sm text-foreground">{t("steward.service-page.offline")}</p>
        </div>
      ) : (
        <LogLines entries={shown} liveFrom={stream.liveFrom} filtering={filtering} />
      )}

      {hasConsole ? (
        <div data-slot="console-input" className="shrink-0 border-t border-border">
          <ConsoleLine name={name} offline={offline} />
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
  ERROR: "text-destructive",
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

const FOLLOWING = 8
const AWAY = 48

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
  const newest = useRef(-1)
  const arrivals = useRef<number[]>([])
  const quietUntil = useRef(0)
  useLayoutEffect(() => {
    const last = entries.at(-1)?.seq ?? -1
    const previous = newest.current
    newest.current = last
    if (last <= previous || previous < 0) return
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
    if (window.matchMedia?.("(prefers-reduced-motion: reduce)").matches) return
    const pane = box.current
    if (!pane) return
    for (const entry of fresh) {
      const row = pane.querySelector<HTMLElement>(`[data-seq="${entry.seq}"]`)
      if (row && typeof row.animate === "function") row.animate(LINE_IN, LINE_IN_TIMING)
    }
  }, [box, entries, liveFrom, still])
}

function LogLines({ entries, liveFrom, filtering }: { entries: LogEntry[]; liveFrom: number; filtering: boolean }) {
  const box = useRef<HTMLDivElement>(null)
  const pinned = useRef(true)
  const [away, setAway] = useState(false)
  const still = useCallback(() => filtering || !pinned.current, [filtering])
  useLineMotion(box, entries, liveFrom, still)

  /** Chronological order: oldest at the top, newest at the bottom, with stack traces inheriting their error's colour. */
  const rows = useMemo(() => {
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
  }, [entries])

  /**
   * Keep the viewport pinned to the newest line at the bottom unless the reader has scrolled up. It follows the
   * newest line's identity, because a full window keeps its length while its lines move on.
   */
  const newest = entries.at(-1)?.seq
  useLayoutEffect(() => {
    const pane = box.current
    if (newest === undefined || !pane || !pinned.current) return
    pane.scrollTop = pane.scrollHeight
  }, [newest])

  if (rows.length === 0) {
    return (
      <div className="flex flex-1 items-center justify-center font-sans text-xs text-muted-foreground">
        {t("steward.service-page.waiting-for-log")}
      </div>
    )
  }

  return (
    <div className="relative min-h-0 flex-1">
      <div
        ref={box}
        onScroll={(event) => {
          const el = event.currentTarget
          const distance = el.scrollHeight - el.scrollTop - el.clientHeight
          pinned.current = distance <= FOLLOWING
          setAway(distance > AWAY)
        }}
        role="region"
        aria-label={t("steward.service-page.log")}
        tabIndex={0}
        className="h-full overflow-auto rounded-sm px-2 py-2 outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset sm:px-3"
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
                  <span className="text-muted-foreground sm:max-w-25 sm:truncate">{line.source}</span>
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
              setAway(false)
              pane.scrollTo({ top: pane.scrollHeight, behavior: "smooth" })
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
function ConsoleLine({ name, offline }: { name: string; offline?: "going" | "gone" }) {
  const send = useConsole(name)
  const tree = useCommandTree(name)
  const field = useRef<HTMLInputElement>(null)
  const [command, setCommand] = useState("")
  const [history, setHistory] = useState<string[]>([])
  const [cursor, setCursor] = useState(-1)
  const [suggesting, setSuggesting] = useState(false)
  const [highlight, setHighlight] = useState(0)
  const disabled = offline !== undefined

  const offered = useMemo(
    () => (!disabled && suggesting && command ? suggest(tree.data?.nodes ?? [], command) : null),
    [disabled, suggesting, command, tree.data],
  )
  const words = offered?.words ?? []
  const open = !disabled && offered !== null && (words.length > 0 || offered.arguments.length > 0)
  const chosen = Math.min(highlight, words.length - 1)
  const placeholder =
    offline === "going"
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
        if (disabled) return
        const line = command.trim()
        if (!line) return
        setSuggesting(false)
        send.mutate(line, {
          onSuccess: () => {
            setHistory((previous) => [line, ...previous].slice(0, 20))
            setCursor(-1)
            setCommand("")
          },
          onError: (error) => {
            notify.failed(error, t("steward.service-page.not-sent"))
          },
        })
      }}
    >
      <CaretRightIcon className="size-4 shrink-0 text-muted-foreground" aria-hidden />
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
            "flex h-9 cursor-pointer items-center truncate px-3 sm:h-7 pointer-coarse:min-h-control",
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
          className="flex h-9 items-center truncate px-3 text-muted-foreground sm:h-7 pointer-coarse:min-h-control"
        >
          {`<${argument}>`}
        </li>
      ))}
    </ul>
  )
}
