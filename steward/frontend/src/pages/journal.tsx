import { Fragment, useMemo, useState } from "react"
import type { ReactNode } from "react"
import { Link } from "@tanstack/react-router"
import { CheckIcon } from "@/components/ui/icons"
import { cn } from "@/lib/utils"

import type { Icon } from "@/components/ui/icons"

import { alertDetailLines, alertServices, deduplicateAlerts, formatAlertMessage, withServiceTitles } from "@/lib/alerts"
import type { Alert, AlertLevel, AlertType, JournalItem, JournalTerm, Measure, PersonIdentity } from "@/lib/api"
import { LOCALE, relative, time } from "@/lib/format"
import { useAlerts, useJournal, useRemovalReceipt, type JournalFilter } from "@/lib/queries"
import { useListReturn } from "@/lib/list-return"
import { runPath } from "@/lib/run-path"
import { choice, runs, t, type MessageRef, type Typed } from "@/lib/texts"
import { listSearch, useListState } from "@/lib/list-state"
import { useNow } from "@/lib/use-now"
import { PAGE_GAP, PAGE_WIDTH } from "@/app/frames"
import { actionIcon } from "@/components/steward/actions"
import { MessageText } from "@/components/steward/message-text"
import { Actor, Entity } from "@/components/steward/entity"
import { RemovedStack } from "@/components/steward/stack-details"
import { FilterBar, FilterChoice, FilterMenu, SearchField } from "@/components/steward/filter-bar"
import { PageHead } from "@/components/steward/page-head"
import { PackOfferDetails } from "@/components/steward/pack-offer-details"
import { RunResult } from "@/components/steward/run-result"
import { ENDINGS } from "@/pages/operations"
import { Panel } from "@/components/steward/panel"
import { QueryState, Skeleton, SkeletonText } from "@/components/steward/query-state"
import { AlertsSettings } from "@/components/steward/settings-topics/alerts"
import { PageTabList, PageTabs, useRouteField, useRouteTab } from "@/components/steward/page-tabs"
import { homeSearch } from "@/lib/setting-home"
import { Status, StatusBadge, runKind, runStatus } from "@/components/steward/status"
import { TERM_ICON, type Glyph } from "@/components/steward/term-icons"
import { serviceGlyph } from "@/components/steward/service-name"
import { serviceTitle } from "@/lib/words"
import { When } from "@/components/steward/when"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { TabsContent } from "@/components/ui/tabs"

const FILL: Record<AlertLevel, string> = {
  ok: "bg-muted-foreground/45",
  warn: "bg-warning",
  down: "bg-destructive",
}

const ALERT_ICON: Record<AlertType, Icon> = {
  service: TERM_ICON.down,
  backup: TERM_ICON.backup,
  disk: TERM_ICON.warning,
  memory: TERM_ICON.warning,
  drift: TERM_ICON.recreate,
  pack: TERM_ICON.pack,
  run: TERM_ICON.failed,
  payment: TERM_ICON.payments,
  bot: TERM_ICON.warning,
}

function actionLabel(action: string): string {
  return t("journal.action", { action: choice(action) })
}

function worst(levels: Iterable<AlertLevel>): AlertLevel | undefined {
  const all = [...levels]
  return all.includes("down") ? "down" : all.includes("warn") ? "warn" : undefined
}

/**
 * Returns each item's left edge: an alert's own level, and on every other item the worst alert open at that moment.
 * An all-clear closes every alert of its type.
 * An all-clear whose alert opened before the oldest loaded item colours the items it spans as a warning.
 */
export function edges(items: readonly JournalItem[]): (AlertLevel | undefined)[] {
  const oldest = Date.parse(items.at(-1)?.occurred ?? "")
  const open = new Map<AlertType, AlertLevel>()
  for (const item of items) {
    if (item.alert?.level === "ok" && item.opened && Date.parse(item.opened) < oldest) open.set(item.alert.type, "warn")
  }
  const result: (AlertLevel | undefined)[] = []
  for (let index = items.length - 1; index >= 0; index--) {
    const alert = items[index].alert
    if (alert?.level === "ok") open.delete(alert.type)
    else if (alert) open.set(alert.type, alert.level)
    result[index] = alert ? alert.level : worst(open.values())
  }
  return result
}

/** Returns how long an alert was open, as the all-clear says it. */
export function lasted(opened: string, cleared: string): string {
  const minutes = Math.max(0, Math.round((Date.parse(cleared) - Date.parse(opened)) / 60_000))
  return minutes >= 60
    ? t("steward.journal.after-hours", { hours: Math.floor(minutes / 60), minutes: minutes % 60 })
    : t("steward.journal.after-minutes", { minutes })
}

const DAY = new Intl.DateTimeFormat(LOCALE, { weekday: "long", day: "numeric", month: "long" })

function dayKey(at: Date): string {
  return `${at.getFullYear()}-${at.getMonth()}-${at.getDate()}`
}

function dayTitle(iso: string, now: number): string {
  const at = new Date(iso)
  const today = new Date(now)
  if (dayKey(at) === dayKey(today)) return t("steward.journal.today")
  if (dayKey(at) === dayKey(new Date(today.getFullYear(), today.getMonth(), today.getDate() - 1)))
    return t("steward.journal.yesterday")
  return DAY.format(at)
}

/** A bar filled to the value with the limit as a tick; percent gauges run to 100, the rest to half again the limit. */
function Meter({ measure, level }: { measure: Measure; level: AlertLevel }) {
  if (measure.value === undefined || measure.limit === undefined) return null
  const max = measure.gauge.endsWith("PERCENT") ? 100 : Math.max(measure.limit * 1.5, measure.value * 1.1)
  return (
    <div
      className="relative h-1.5 w-full max-w-xs rounded-full bg-secondary"
      role="meter"
      aria-valuenow={measure.value}
      aria-valuemax={max}
      aria-label={t("steward.journal.meter", {
        subject: measure.subject,
        value: Math.round(measure.value),
        limit: Math.round(measure.limit),
      })}
    >
      <div
        className={cn("h-full rounded-full", FILL[level])}
        style={{ width: `${Math.min(100, (measure.value / max) * 100)}%` }}
      />
      <div
        className="absolute -top-1 h-3.5 w-0.5 rounded-full bg-foreground"
        style={{ left: `${Math.min(100, (measure.limit / max) * 100)}%` }}
      />
    </div>
  )
}

function JournalServices({ services }: { services: readonly string[] }) {
  if (services.length === 0) return null
  return (
    <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
      {services.map((name) => (
        <Entity key={name} id={name} kind="service" />
      ))}
    </div>
  )
}

function AlertLines({ alert, meters }: { alert: Alert; meters: boolean }) {
  const services = alertServices(alert)
  const prefix = services.length === 1 ? `${serviceTitle(services[0])}: ` : null
  const lines = alertDetailLines(
    services.length === 0 ? alert : { ...alert, detail: alert.detail.filter((line) => line.key !== "alert.older-on") },
  ).map((line) => (prefix && line.startsWith(prefix) ? line.slice(prefix.length) : line))
  return (
    <>
      <JournalServices services={services} />
      {lines.map((line, index) => (
        <p key={index} className="text-body break-words whitespace-pre-line text-muted-foreground">
          <MessageText text={line} />
        </p>
      ))}
      {meters
        ? alert.measured.map((measure) => (
            <Meter key={measure.gauge + measure.subject} measure={measure} level={alert.level} />
          ))
        : null}
    </>
  )
}

type WindowChoice = "24h" | "7d" | "30d"

const WINDOW_HOURS: Record<WindowChoice, number> = {
  "24h": 24,
  "7d": 24 * 7,
  "30d": 24 * 30,
}

function alertKey(alert: Alert): string {
  return `${alert.type}:${alert.subject}:${alert.title.key}`
}

/** Returns a router destination for a page path, the older `/backups` and `/updates` pages as their hub tabs. */
function hubLink(path: string): { to: string; search?: Record<string, string> } {
  if (path === "/backups") return { to: "/operations", search: { tab: "backups" } }
  if (path === "/updates") return { to: "/operations" }
  const [to, query] = path.split("?", 2)
  if (query === undefined) return { to }
  return { to, search: Object.fromEntries(new URLSearchParams(query)) }
}

const PAGE_ALERT_TARGETS = new Set(["backups", "updates", "system", "network", "payments", "users", "overview"])

/** Resolves the route and action label for an open alert, mapping legacy `/backups` and `/updates` paths to Operations. */
function alertTargetLink(alert: Alert): { to: string; search?: Record<string, string>; label: string } {
  const rawPath = alert.path || "/"
  // A failed run's alert names the hub tab as its target but links its own run, which says more.
  if (rawPath.startsWith("/runs/")) return { to: rawPath, label: t("steward.overview.open-run") }
  const resolved = hubLink(rawPath)
  const target = alert.target
  if (target) {
    if (target.kind === "service" && target.id) {
      return { ...resolved, label: t("steward.journal.open-target", { target: serviceTitle(target.id) }) }
    }
    if (PAGE_ALERT_TARGETS.has(target.kind)) {
      return {
        ...resolved,
        label: t("steward.journal.open-target", { target: t("steward.shell.page", { page: target.kind }) }),
      }
    }
  }
  const labelTarget = alert.type === "service" ? serviceTitle(alert.subject) : alert.subject
  return { ...resolved, label: t("steward.journal.open-target", { target: labelTarget }) }
}

/** The alerts open now: deduplicated, each with its status dot, word, and direct link to its target. */
function OpenNow() {
  const alerts = useAlerts()
  const now = useNow()
  return (
    <Panel title={t("steward.journal.open-now")}>
      <QueryState query={alerts} rows={2}>
        {(data) => {
          const open = deduplicateAlerts(data.alerts)
          return open.length === 0 && !data.unreadable ? (
            <p className="flex items-center gap-2 text-body">
              <CheckIcon aria-hidden className="size-3 text-muted-foreground" />
              <span className="font-medium">{t("steward.journal.nothing-open")}</span>
              {data.checkedAt ? (
                <span className="text-muted-foreground">
                  {t("steward.journal.checked", { when: relative(data.checkedAt, now) })}
                </span>
              ) : null}
            </p>
          ) : (
            <ul className="flex flex-col divide-y divide-border">
              {data.unreadable ? (
                <li className="flex flex-col gap-2 py-3">
                  <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
                    <StatusBadge tone="warn">{t("alert.level", { level: "warn" })}</StatusBadge>
                    <span className="text-body font-medium">{t("steward.journal.unreadable")}</span>
                  </div>
                  <p className="text-body break-words text-muted-foreground">{data.unreadable}</p>
                </li>
              ) : null}
              {open.map((alert) => {
                const action = alertTargetLink(alert)
                return (
                  <li
                    key={alertKey(alert)}
                    data-alert={alert.level}
                    className="flex flex-col gap-2 py-3 sm:flex-row sm:items-start sm:justify-between sm:gap-3"
                  >
                    <div className="flex min-w-0 flex-1 flex-col gap-2">
                      <div className="flex min-w-0 flex-wrap items-center gap-x-2 gap-y-1">
                        <StatusBadge tone={alert.level}>{t("alert.level", { level: alert.level })}</StatusBadge>
                        <span className="min-w-0 text-body font-medium break-words">
                          {formatAlertMessage(alert.title)}
                        </span>
                      </div>
                      <AlertLines alert={alert} meters />
                    </div>
                    <Button asChild variant="outline" className="shrink-0 self-start">
                      <Link to={action.to} search={action.search}>
                        {action.label}
                      </Link>
                    </Button>
                  </li>
                )
              })}
            </ul>
          )
        }}
      </QueryState>
    </Panel>
  )
}

function TermBadge({ term, identities }: { term: JournalTerm; identities: ReadonlyMap<string, PersonIdentity> }) {
  const value = term.values[0] ?? term.word
  if (term.kind === "DISCORD") return <Entity id={value} kind="discord" person={identities.get(value) ?? null} />
  if (term.kind === "UUID") return <Entity id={value} kind="minecraft" person={identities.get(value) ?? null} />
  const [icon, label] = ((): [Glyph | undefined, string] => {
    switch (term.kind) {
      case "PAYMENT":
        return [TERM_ICON.payments, value]
      case "DAYS":
        return [TERM_ICON.seasonDates, t("steward.journal.days", { days: Number(value) })]
      case "SERVICE":
        return [serviceGlyph(value), serviceTitle(value)]
      case "LEVEL":
        return [TERM_ICON.alert, t("alert.level", { level: value.toLowerCase() })]
      case "RUN_KIND":
        return [actionIcon(value), runKind(value)]
      case "RUN_STATUS":
        return [TERM_ICON.update, runStatus(value)]
      case "GAUGE":
        return [TERM_ICON.alert, term.word]
      // The word as typed, since it also matches the names it starts: one action's label would hide that.
      case "ACTION":
        return [TERM_ICON.journal, t("steward.journal.quoted", { word: term.word })]
      default:
        return [undefined, t("steward.journal.quoted", { word: term.word })]
    }
  })()
  const icons = { Icon: icon }
  return (
    <Badge variant="outline" className="gap-1 font-normal">
      {icons.Icon ? <icons.Icon aria-hidden className="size-3" /> : null}
      {label}
    </Badge>
  )
}

function itemTitle(item: JournalItem): string {
  if (item.run) return runKind(item.run.kind)
  if (item.alert) return formatAlertMessage(item.alert.title)
  return item.entry ? actionLabel(item.entry.action) : ""
}

/**
 * The item's title, wrapped onto further lines when it does not fit, so a phone shows it whole. A run's title opens the run.
 */
function ItemTitle({ item, returning }: { item: JournalItem; returning?: ReturnType<typeof useListReturn> }) {
  const title = itemTitle(item)
  return item.run ? (
    <Link
      {...runPath(item.run)}
      data-list-row={item.key}
      state={returning?.state}
      onClick={(event) => returning?.onLink(item.key, event)}
      className="min-w-0 text-body font-medium break-words underline-offset-4 tap-target hover:underline"
    >
      {title}
    </Link>
  ) : (
    <span className="min-w-0 text-body font-medium break-words">{title}</span>
  )
}

function itemIcon(item: JournalItem) {
  if (item.run) return actionIcon(item.run.kind)
  if (item.alert) return ALERT_ICON[item.alert.type]
  return actionIcon(item.entry?.action ?? "")
}

const DISCORD_MENTION = /@(\d{17,20})/g

const SERVICE_ARGS = new Set(["service", "services"])

const SERVICE_LIST = new Intl.ListFormat(LOCALE, { type: "conjunction" })

/** Returns a journal line's values with each Discord mention named from the page's resolved identities. */
function withMentions(
  args: Record<string, Typed>,
  identities: ReadonlyMap<string, PersonIdentity>,
): Record<string, Typed> {
  const next = { ...args }
  for (const [key, arg] of Object.entries(args)) {
    if (arg.kind !== "text" || SERVICE_ARGS.has(key)) continue
    next[key] = {
      kind: "text",
      value: arg.value.replace(DISCORD_MENTION, (full, id: string) => {
        const found = identities.get(id)
        return found?.discordDisplayName ?? found?.discordUsername ?? found?.mcName ?? full
      }),
    }
  }
  return next
}

/** Returns the service keys a `service` or `services` value names: one key, a comma list or a list. */
function serviceKeys(arg: Typed | undefined): string[] {
  if (arg?.kind === "text")
    return arg.value
      .split(",")
      .map((part) => part.trim())
      .filter((part) => part !== "")
  if (arg?.kind === "list") return arg.value.flatMap((item) => (item.kind === "text" ? [item.value] : []))
  return []
}

/** A journal line with each service it names as a link with the service's icon, and every other value as words. */
function JournalLine({ line, identities }: { line: MessageRef; identities: ReadonlyMap<string, PersonIdentity> }) {
  const args = withMentions(line.args ?? {}, identities)
  const pieces = runs(line.key, withServiceTitles(args))
  return pieces.map((piece, index) => {
    const services = piece.name && SERVICE_ARGS.has(piece.name) ? serviceKeys(args[piece.name]) : []
    if (services.length === 0) return <MessageText key={index} text={piece.text} />
    return (
      <Fragment key={index}>
        {SERVICE_LIST.formatToParts(services).map((part, at) =>
          part.type === "element" ? (
            <Entity key={at} id={part.value} kind="service" className="align-bottom" />
          ) : (
            part.value
          ),
        )}
      </Fragment>
    )
  })
}

function RemovalDetails({ entry }: { entry: string }) {
  const [expanded, setExpanded] = useState(false)
  const receipt = useRemovalReceipt(entry, expanded)
  return (
    <details onToggle={(event) => setExpanded(event.currentTarget.open)}>
      <summary className="w-fit cursor-pointer rounded-sm text-caption text-primary-text">
        {t("steward.people.removal-details")}
      </summary>
      {expanded ? (
        <div className="max-w-field-lg py-2">
          <QueryState query={receipt} rows={2}>
            {(value) => <RemovedStack receipt={value} />}
          </QueryState>
        </div>
      ) : null}
    </details>
  )
}

/** One item: what happened and when, with its facts and actor below. */
function JournalRow({
  item,
  edge,
  person,
  identities,
  stamp,
  returning,
}: {
  item: JournalItem
  edge: AlertLevel | undefined
  person?: string
  identities: ReadonlyMap<string, PersonIdentity>
  stamp: (iso: string) => ReactNode
  returning?: ReturnType<typeof useListReturn>
}) {
  const icons = { Icon: itemIcon(item) }
  const entry = item.entry
  const alert = item.alert
  const run = item.run
  const concerns =
    entry?.subject && entry.subject !== person && entry.subject !== entry.actor.person ? entry.subject : undefined
  return (
    <li
      data-key={item.key}
      data-edge={edge}
      className="flex min-w-0 flex-col gap-0.5 border-b border-b-border/60 py-1.5 last:border-b-0"
    >
      <div className="flex min-w-0 flex-wrap items-center gap-x-2 gap-y-0.5">
        <div className="flex max-w-full min-w-0 items-center gap-x-2">
          <icons.Icon aria-hidden className="size-3 shrink-0 text-muted-foreground" />
          {entry?.inventoryRemoval ? (
            <span className="text-body font-medium">{t("steward.people.inventory-removal")}</span>
          ) : (
            <ItemTitle item={item} returning={returning} />
          )}
        </div>
        {run ? <Status domain="run" value={run.status} /> : null}
        {run?.stage && !ENDINGS.has(run.stage) ? <Status domain="stage" value={run.stage} /> : null}
        {alert ? <StatusBadge tone={alert.level}>{t("alert.level", { level: alert.level })}</StatusBadge> : null}
        {alert?.level === "ok" && item.opened ? (
          <span className="text-caption text-muted-foreground tnum">{lasted(item.opened, item.occurred)}</span>
        ) : null}
        <div className="ml-auto flex shrink-0 flex-wrap items-center gap-x-3 gap-y-0.5 text-caption text-muted-foreground">
          {item.actor ? (
            <span className="inline-flex min-w-0 items-center gap-1.5">
              <span>{t("steward.journal.actor-by")}</span>
              <Actor
                kind={item.actor.kind}
                id={item.actor.person ?? ""}
                name={item.actor.name}
                person={item.actor.person ? (identities.get(item.actor.person) ?? null) : undefined}
                className="text-muted-foreground"
              />
            </span>
          ) : null}
          <span className="shrink-0 whitespace-nowrap tnum">{stamp(item.occurred)}</span>
        </div>
      </div>
      {run ? (
        <div className="flex flex-wrap items-center gap-x-3 gap-y-0.5 pl-5 empty:hidden">
          <JournalServices services={run.services} />
          <RunResult run={run} className="text-body text-muted-foreground" />
        </div>
      ) : null}
      {item.packOffer ? (
        <div className="pl-5">
          <PackOfferDetails offer={item.packOffer} />
        </div>
      ) : null}
      {alert && alert.level !== "ok" ? (
        <div className="pl-5">
          <AlertLines alert={alert} meters={false} />
        </div>
      ) : null}
      {entry && (concerns || entry.mcUuid || Object.keys(entry.line.args ?? {}).length > 0) ? (
        <div className="flex flex-wrap items-center gap-x-3 gap-y-0.5 pl-5">
          {concerns ? <Entity id={concerns} kind="discord" person={identities.get(concerns) ?? null} /> : null}
          {!concerns && entry.mcUuid ? (
            <Entity id={entry.mcUuid} kind="minecraft" person={identities.get(entry.mcUuid) ?? null} />
          ) : null}
          {Object.keys(entry.line.args ?? {}).length > 0 ? (
            <span className="min-w-0 text-body wrap-anywhere text-muted-foreground">
              <JournalLine line={entry.line} identities={identities} />
            </span>
          ) : null}
        </div>
      ) : null}
      {entry?.inventoryRemoval ? (
        <div className="pl-5">
          <RemovalDetails entry={entry.id} />
        </div>
      ) : null}
      {entry?.announcement !== undefined ? (
        <Link
          to="/announcements"
          search={{ announcement: entry.announcement }}
          className="w-fit pl-5 text-caption text-primary-text underline-offset-4 hover:underline"
        >
          {t("steward.announcements.open-receipt")}
        </Link>
      ) : null}
    </li>
  )
}

function WaitingRows({ count }: { count: number }) {
  return (
    <ul className="flex flex-col" aria-hidden>
      {Array.from({ length: count }, (_, index) => (
        <li key={index} className="flex items-center gap-3 border-b border-border/60 py-2.5 pl-2.5 last:border-b-0">
          <div className="flex grow items-center gap-2">
            <Skeleton className="size-4 rounded-full" />
            <SkeletonText className="w-48 text-body" />
          </div>
          <SkeletonText className="w-10 text-body" />
        </li>
      ))}
    </ul>
  )
}

/**
 * The journal's items under `q`, newest first. With `days`, each day is its own panel and a row shows the time;
 * without, the rows sit in the caller's panel and show how long ago they happened.
 */
export function JournalStream({
  q,
  days,
  limit = 50,
  paged = true,
  person,
  filter,
  suppressOpen,
  empty,
}: {
  q: string
  days: boolean
  limit?: number
  /** `false` where the first page alone is shown, with a link to the journal instead. */
  paged?: boolean
  /** The person the caller is about, whom no row names again. */
  person?: string
  /** Structured category and time-window filters. */
  filter?: JournalFilter
  /** Active open alert keys already shown in OpenNow, suppressed once from the unfiltered stream. */
  suppressOpen?: ReadonlySet<string>
  empty: string
}) {
  const journal = useJournal(q, limit, true, filter)
  const returning = useListReturn(days && !journal.isFetching)
  const now = useNow()
  const pages = journal.data?.pages
  const identities = useMemo(() => {
    const entries = (pages ?? []).flatMap((page) => Object.entries(page.identities ?? {}))
    return new Map<string, PersonIdentity>(entries)
  }, [pages])
  const rawItems = pages?.flatMap((page) => page.items)
  const { list, edge } = useMemo(() => {
    const all = rawItems ?? []
    const allEdges = edges(all)
    if (!suppressOpen || suppressOpen.size === 0) return { list: all, edge: allEdges }
    const suppressed = new Set<string>()
    const keptItems: JournalItem[] = []
    const keptEdges: (AlertLevel | undefined)[] = []
    all.forEach((item, index) => {
      if (item.alert && item.alert.level !== "ok") {
        const key = alertKey(item.alert)
        if (suppressOpen.has(key) && !suppressed.has(key)) {
          suppressed.add(key)
          return
        }
      }
      keptItems.push(item)
      keptEdges.push(allEdges[index])
    })
    return { list: keptItems, edge: keptEdges }
  }, [rawItems, suppressOpen])
  const stamp = days
    ? (iso: string) => <time dateTime={iso}>{time(iso)}</time>
    : (iso: string) => <When at={iso} now={now} />
  const rows = (from: number, to: number) => (
    <ul className="flex flex-col">
      {list.slice(from, to).map((item, index) => (
        <JournalRow
          key={item.key}
          item={item}
          edge={edge[from + index]}
          person={person}
          identities={identities}
          stamp={stamp}
          returning={days ? returning : undefined}
        />
      ))}
    </ul>
  )
  const groups: { title: string; from: number; to: number }[] = []
  list.forEach((item, index) => {
    const title = dayTitle(item.occurred, now)
    if (groups.at(-1)?.title === title) groups[groups.length - 1].to = index + 1
    else groups.push({ title, from: index, to: index + 1 })
  })
  const more =
    paged && journal.hasNextPage ? (
      <Button
        variant="outline"
        className="w-fit"
        disabled={journal.isFetchingNextPage}
        onClick={() => void journal.fetchNextPage()}
      >
        {t("steward.journal.older")}
      </Button>
    ) : null

  return (
    <div ref={days ? returning.root : undefined} tabIndex={days ? -1 : undefined} className="flex flex-col gap-6">
      <QueryState query={journal} isEmpty={() => list.length === 0 && !journal.hasNextPage} empty={{ title: empty }}>
        {(data) =>
          data === undefined ? (
            <WaitingRows count={Math.min(limit, 6)} />
          ) : days ? (
            <>
              {groups.map((group) => (
                <Panel key={group.title} title={group.title}>
                  {rows(group.from, group.to)}
                </Panel>
              ))}
              {more}
            </>
          ) : (
            <>
              {rows(0, list.length)}
              {more}
            </>
          )
        }
      </QueryState>
    </div>
  )
}

/** The words the server recognised in the query, each as one badge. */
function Terms({ q, filter }: { q: string; filter?: JournalFilter }) {
  const journal = useJournal(q, 50, true, filter)
  const page = journal.data?.pages[0]
  const terms = page?.terms ?? []
  const identities = useMemo(() => new Map(Object.entries(page?.identities ?? {})), [page?.identities])
  if (terms.length === 0) return null
  return (
    <div className="flex flex-wrap items-center gap-1.5" aria-label={t("steward.journal.read-as")}>
      {terms.map((term, index) => (
        <TermBadge key={index} term={term} identities={identities} />
      ))}
    </div>
  )
}

const KIND_OPTIONS = [
  { value: "ALERTS", label: t("steward.journal.kind", { kind: "alerts" }) },
  { value: "RUNS", label: t("steward.journal.kind", { kind: "runs" }) },
  { value: "ACCESS", label: t("steward.journal.kind", { kind: "access" }) },
  { value: "SETTINGS", label: t("steward.journal.kind", { kind: "settings" }) },
] as const

const WINDOW_OPTIONS = [
  { value: "24h", label: t("steward.journal.window", { window: "day" }) },
  { value: "7d", label: t("steward.journal.window", { window: "week" }) },
  { value: "30d", label: t("steward.journal.window", { window: "month" }) },
] as const

const JOURNAL_FILTERS = ["kind", "window"] as const

/** The journal: what is open now, structured filters and search, and the stream of entries, alerts and runs by day. */
export function JournalPage() {
  const field = useRouteField()
  const [tab, setTab] = useRouteTab(JOURNAL_TABS, {
    fallback: "stream",
    legacyHashes: { "alert-thresholds": "alerts" },
  })
  return (
    <PageTabs value={tab} onValueChange={setTab} className={PAGE_GAP.standard}>
      <PageHead
        title={t("steward.journal.title")}
        tabs={
          <PageTabList
            tabs={[
              { value: "stream", label: t("steward.journal.stream") },
              { value: "alerts", label: t("steward.settings-kit.alerts-thresholds") },
            ]}
          />
        }
      />
      <TabsContent value="stream">
        <JournalStreamTab />
      </TabsContent>
      <TabsContent value="alerts" className={PAGE_WIDTH.reading}>
        <AlertsSettings title={t("steward.settings-kit.alerts-thresholds")} focus={field} embedded hideHeader />
      </TabsContent>
    </PageTabs>
  )
}

type JournalTab = "stream" | "alerts"

const JOURNAL_TABS: readonly JournalTab[] = ["stream", "alerts"]

/** Keeps the Journal tab, setting anchor, search and facets in the URL. */
export function journalSearch(search: Record<string, unknown>) {
  return { ...homeSearch(search, "alerts"), ...listSearch(search, JOURNAL_FILTERS) }
}

function JournalStreamTab() {
  const list = useListState({ filters: JOURNAL_FILTERS })
  const kind = KIND_OPTIONS.find((option) => option.value === list.filter("kind"))?.value ?? ""
  const windowChoice = WINDOW_OPTIONS.find((option) => option.value === list.filter("window"))?.value
  const alerts = useAlerts()
  const q = list.settled
  const now = useNow()
  const [windowStart, setWindowStart] = useState({ choice: windowChoice, at: now })
  if (windowStart.choice !== windowChoice) setWindowStart({ choice: windowChoice, at: now })
  const since = windowChoice ? new Date(windowStart.at - WINDOW_HOURS[windowChoice] * 3_600_000).toISOString() : ""
  const filter = useMemo<JournalFilter>(() => ({ kinds: kind === "" ? [] : [kind], since }), [kind, since])

  const showOpenNow = q === "" && (kind === "" || kind === "ALERTS") && windowChoice === undefined
  const openAlerts = alerts.data?.alerts
  const openKeys = useMemo(() => {
    if (!showOpenNow || !openAlerts) return undefined
    return new Set(deduplicateAlerts(openAlerts).map(alertKey))
  }, [openAlerts, showOpenNow])

  return (
    <div id="stream" className="flex flex-col gap-6">
      <div className="flex flex-col gap-2">
        <FilterBar>
          <SearchField
            value={list.q}
            onValueChange={list.setQ}
            label={t("steward.journal.search")}
            placeholder={t("steward.journal.search-hint")}
          />
          <FilterMenu active={list.active} onClear={list.clearFilters}>
            <FilterChoice
              value={kind}
              options={KIND_OPTIONS}
              onValueChange={(next) => list.setFilter("kind", next)}
              label={t("steward.journal.kind-filter")}
            />
            <FilterChoice
              value={windowChoice ?? ""}
              options={WINDOW_OPTIONS}
              onValueChange={(next) => list.setFilter("window", next)}
              label={t("steward.journal.window-filter")}
            />
          </FilterMenu>
        </FilterBar>
        <Terms q={q} filter={filter} />
      </div>
      {showOpenNow ? <OpenNow /> : null}
      <JournalStream
        q={q}
        days
        filter={filter}
        suppressOpen={openKeys}
        empty={openKeys && openKeys.size > 0 ? t("steward.journal.no-earlier-entry") : t("steward.journal.no-entry")}
      />
    </div>
  )
}
