import { redirect } from "@tanstack/react-router"

import type { UpdateKind } from "@/lib/api.gen"
import { listSearch, type ListSearch } from "@/lib/list-state"

/** Reads the `?tab=` and `?field=` of a page that is the home of a settings topic on its `tab`. */
export function homeSearch<T extends string>(search: Record<string, unknown>, tab: T): { tab?: T; field?: string } {
  const answer: { tab?: T; field?: string } = {}
  if (search.tab === tab) answer.tab = tab
  if (typeof search.field === "string" && search.field !== "") answer.field = search.field
  return answer
}

export const SERVICE_FILTERS = [] as const

/** Reads the service table search parameters of `/`. */
export function overviewSearch(raw: Record<string, unknown>) {
  return listSearch(raw, SERVICE_FILTERS)
}

export const JOURNAL_FILTERS = ["kind", "window"] as const

/** Keeps the Journal tab, setting anchor, search and facets in the URL. */
export function journalSearch(search: Record<string, unknown>) {
  return { ...homeSearch(search, "alerts"), ...listSearch(search, JOURNAL_FILTERS) }
}

/** What `/services/$name` keeps in its URL. Console is the default and is never written. */
export type ServiceSearch = {
  tab?: "router" | "settings" | "plugins" | "announcements"
  file?: string
  /** The control of an open settings topic that a link leads to. */
  field?: string
  /** The announcement open on the Announcements tab. */
  announcement?: number
}

/** Parses search parameters for `/services/$name`. */
export function serviceSearch(search: Record<string, unknown>): ServiceSearch {
  const answer: ServiceSearch = {}
  if (
    search.tab === "router" ||
    search.tab === "settings" ||
    search.tab === "plugins" ||
    search.tab === "announcements"
  ) {
    answer.tab = search.tab
  }
  if (typeof search.file === "string" && search.file !== "") answer.file = search.file
  if (typeof search.field === "string" && search.field !== "") answer.field = search.field
  if (typeof search.announcement === "number" && Number.isInteger(search.announcement) && search.announcement > 0) {
    answer.announcement = search.announcement
  } else if (typeof search.announcement === "string" && /^\d+$/.test(search.announcement)) {
    const parsed = Number(search.announcement)
    if (Number.isSafeInteger(parsed) && parsed > 0) answer.announcement = parsed
  }
  return answer
}

/** What `/network` keeps in its URL. Gate (`router`) is the default and is never written. */
export type NetworkSearch = {
  tab?: "console" | "router" | "settings" | "plugins"
  file?: string
  /** The control of an open settings topic that a link leads to. */
  field?: string
}

/** Parses search parameters for `/network`. */
export function networkSearch(search: Record<string, unknown>): NetworkSearch {
  const answer: NetworkSearch = {}
  if (search.tab === "console" || search.tab === "router" || search.tab === "settings" || search.tab === "plugins") {
    answer.tab = search.tab
  }
  if (typeof search.file === "string" && search.file !== "") answer.file = search.file
  if (typeof search.field === "string" && search.field !== "") answer.field = search.field
  return answer
}

export const NPC_FILTERS = ["world"] as const

/** Parses search parameters for `/npcs`. */
export function npcsSearch(
  raw: Record<string, unknown>,
): { tab?: "list" | "defaults"; field?: string } & ListSearch<"world"> {
  const list = listSearch(raw, NPC_FILTERS)
  if (raw.tab !== "defaults") return list
  return typeof raw.field === "string" && raw.field !== ""
    ? { ...list, tab: "defaults", field: raw.field }
    : { ...list, tab: "defaults" }
}

/** What `/translations` keeps in its URL: service filter, area, document and text id. */
export type TranslationsSearch = { service?: string; area?: string; document?: string; text?: string }

/** Keeps the service filter, the area listed and the open document or text, each only when it is a word. */
export function translationsSearch(search: Record<string, unknown>): TranslationsSearch {
  return Object.fromEntries(
    (["service", "area", "document", "text"] as const).flatMap((name) => {
      const value = search[name]
      return typeof value === "string" && value !== "" ? [[name, value]] : []
    }),
  )
}

/** What `/announcements` keeps in its URL: either an announcement id or a template id (`base` for `discord/announcement`). */
export type AnnouncementsSearch = {
  announcement?: number
  template?: number | "base"
  field?: string
  lang?: string
}

function parsePositiveId(value: unknown): number | undefined {
  if (typeof value === "number" && Number.isSafeInteger(value) && value > 0) return value
  if (typeof value === "string" && /^\d+$/.test(value)) {
    const parsed = Number(value)
    if (Number.isSafeInteger(parsed) && parsed > 0) return parsed
  }
  return undefined
}

/** Parses search parameters for `/announcements`. */
export function announcementsSearch(search: Record<string, unknown>): AnnouncementsSearch {
  const answer: AnnouncementsSearch = {}
  if (typeof search.field === "string" && /^(?:parts\/\d+)+(?:\/[a-z-]+(?:\/\d+)?)*/.test(search.field)) {
    answer.field = search.field
  }
  if (typeof search.lang === "string" && /^[a-z]{2,3}(?:-[a-z0-9]+)*$/.test(search.lang)) answer.lang = search.lang
  const announcement = parsePositiveId(search.announcement)
  if (announcement !== undefined) {
    answer.announcement = announcement
    return answer
  }
  if (search.template === "base") {
    answer.template = "base"
    return answer
  }
  const template = parsePositiveId(search.template)
  if (template !== undefined) {
    answer.template = template
  }
  return answer
}

/** The roster's switches, each a filter key in the URL beside `link`. */
export const PEOPLE_SWITCHES = ["admin", "supporter"] as const
export const PEOPLE_FILTERS = ["access", ...PEOPLE_SWITCHES, "link"] as const

/** Parses search parameters for `/users`. */
export function accessSearch(raw: Record<string, unknown>) {
  return listSearch(raw, PEOPLE_FILTERS)
}

export type PersonTab = "periods" | "inventories" | "payments" | "journal"

export const PERSON_TABS: readonly PersonTab[] = ["periods", "inventories", "payments", "journal"]

function isPersonTab(value: unknown): value is PersonTab {
  return PERSON_TABS.some((tab) => tab === value)
}

/** What `/users/$id` keeps in its URL. Periods is the default and is never written. */
export function personSearch(raw: Record<string, unknown>): { tab?: PersonTab; entry?: string } {
  const tab = isPersonTab(raw.tab) && raw.tab !== "periods" ? raw.tab : undefined
  const entry =
    tab === "journal" &&
    typeof raw.entry === "string" &&
    /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i.test(raw.entry)
      ? raw.entry
      : undefined
  return { tab, entry }
}

/** The requests list's one filter in the URL: a status or `OVERDUE`. */
export const PAYMENT_FILTERS = ["status"] as const

/** What `/payments` keeps in its URL: the open tab, the list search/filter/sort/page and the setting a link leads to. */
export function paymentsSearch(
  search: Record<string, unknown>,
): { tab?: "paid" | "history" | "settings"; field?: string } & ListSearch<(typeof PAYMENT_FILTERS)[number]> {
  const listing = listSearch(search, PAYMENT_FILTERS)
  if (search.tab === "paid" || search.tab === "history") return { ...listing, tab: search.tab }
  return { ...listing, ...homeSearch(search, "settings") }
}

/** The archive list's filters in the URL: what an archive holds and where its copy is. */
export const ARCHIVE_FILTERS = ["subject", "copy"] as const

export type BackupsSearch = { tab?: "runs" | "storage"; google?: string; field?: string } & ListSearch<
  "subject" | "copy"
>

/** Parses search parameters for `/backups`. */
export function backupsSearch(search: Record<string, unknown>): BackupsSearch {
  const tab = search.tab === "runs" || search.tab === "storage" ? search.tab : undefined
  return {
    ...listSearch(search, ARCHIVE_FILTERS),
    tab,
    google: typeof search.google === "string" ? search.google : undefined,
    field: typeof search.field === "string" && search.field !== "" ? search.field : undefined,
  }
}

export const RUN_FILTERS = ["kind", "status", "service"] as const
export const RUN_STATUSES = ["PENDING", "RUNNING", "DONE", "FAILED", "CANCELLED"] as const
export const OPERATION_TABS = ["updates", "backups", "runs", "storage"] as const
export const OPERATION_KINDS = [
  "UPDATE",
  "RESTART",
  "BACKUP",
  "DOWN",
  "START",
  "RESTORE",
  "RECREATE",
  "DEPLOY",
  "REMOVE_PLUGIN",
  "SWITCH_MODE",
  "LIVE_SWAP",
  "ROLLBACK",
  "INSTALL",
] as const satisfies readonly UpdateKind[]

export type OperationsSearch = {
  /** `available` only until {@link leaveLegacyTab} sends it on. */
  tab?: (typeof OPERATION_TABS)[number] | "available"
  kind?: (typeof OPERATION_KINDS)[number]
  status?: (typeof RUN_STATUSES)[number]
  service?: string
  google?: string
  field?: string
} & ListSearch<(typeof ARCHIVE_FILTERS)[number]>

/**
 * Sends an older `?tab=available` link to the plain hub path, which opens Updates. It drops every other key and the
 * hash, so a storage field, OAuth result or storage anchor beside it cannot pull the page to Schedule & Storage.
 */
export function leaveLegacyTab({ search }: { search: OperationsSearch }) {
  if (search.tab === "available") throw redirect({ to: "/operations", search: {}, replace: true })
}

/** Parses search parameters for `/operations`. */
export function operationsSearch(search: Record<string, unknown>): OperationsSearch {
  const base = listSearch(search, [...ARCHIVE_FILTERS, ...RUN_FILTERS])
  return {
    ...base,
    tab: search.tab === "available" ? "available" : OPERATION_TABS.find((tab) => tab === search.tab),
    kind: OPERATION_KINDS.find((kind) => kind === base.kind),
    status: RUN_STATUSES.find((status) => status === base.status),
    service: base.service,
    google: typeof search.google === "string" ? search.google : undefined,
    field: typeof search.field === "string" && search.field !== "" ? search.field : undefined,
  }
}

export type SystemSearch = {
  tab?: "settings"
  file?: string
  /** The control of an open settings topic that a link leads to. */
  field?: string
}

/** Parses search parameters for `/system`. */
export function systemSearch(search: Record<string, unknown>): SystemSearch {
  const answer: SystemSearch = {}
  if (search.tab === "settings") answer.tab = search.tab
  if (typeof search.file === "string" && search.file !== "") answer.file = search.file
  if (typeof search.field === "string" && search.field !== "") answer.field = search.field
  return answer
}
