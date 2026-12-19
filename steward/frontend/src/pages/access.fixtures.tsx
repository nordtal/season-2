import type { ReactNode } from "react"
import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { RouterProvider, createMemoryHistory, createRootRoute, createRoute, createRouter } from "@tanstack/react-router"
import { fireEvent, render, screen, within } from "@testing-library/react"
import { vi } from "vitest"

import { TooltipProvider } from "@/components/ui/tooltip"
import { NETWORK_MAP } from "@/lib/query-fixtures"

/** The backend, the roster and the helpers the Users, Payments and Journal page tests share. */

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  })
}

/** Parses a mocked fetch call's JSON body, or undefined when it carried none. */
export function requestBody(init?: RequestInit): unknown {
  return typeof init?.body === "string" ? JSON.parse(init.body) : undefined
}

export function assertElement(value: Element | null, what: string): HTMLElement {
  if (!(value instanceof HTMLElement)) throw new Error(`expected ${what}`)
  return value
}

/** A row by a name it shows, which a row draws twice: once for a desktop's table and once for a phone's card. */
export async function rowFor(name: string): Promise<HTMLElement> {
  const [first] = await screen.findAllByText(name)
  return assertElement(first?.closest("tr") ?? null, `a <tr> for ${name}`)
}

/** The first cell of a row: the person, their badges and, on a phone, last seen. */
export function badges(row: HTMLElement): HTMLElement {
  return assertElement(row.querySelector(":scope > td:first-child"), "the person and their badges")
}

/** Opens a row's actions menu when it has one, behind a button named "Actions for …". */
export async function openActions(name: string): Promise<HTMLElement> {
  const row = await rowFor(name)
  const trigger = within(row).queryByRole("button", { name: /^Actions for/ })
  if (!trigger) return row
  fireEvent.pointerDown(trigger)
  fireEvent.click(trigger)
  return await screen.findByRole("menu")
}

/** Every control offered against one person inside the row's actions menu. */
export async function actionsOf(name: string): Promise<string[]> {
  const row = await rowFor(name)
  const trigger = within(row).queryByRole("button", { name: /^Actions for/ })
  if (!trigger) return []
  fireEvent.pointerDown(trigger)
  fireEvent.click(trigger)
  const menu = await screen.findByRole("menu")
  const labels = within(menu)
    .queryAllByRole("menuitem")
    .map((item) => (item.textContent ?? "").trim())
    .filter((label) => label !== "")
  fireEvent.keyDown(menu, { key: "Escape" })
  return labels
}

/** Opens the grant for one person from their row's actions. */
export async function openGrant(name = "Ally") {
  const actions = await openActions(name)
  fireEvent.click(within(actions).getByRole("menuitem", { name: "Grant access" }))
  return await screen.findByRole("alertdialog")
}

export function person(over: Partial<Record<string, unknown>>): Record<string, unknown> {
  return {
    discordId: "100000000000000001",
    memberState: "MEMBER",
    donor: false,
    admin: false,
    locale: "en",
    localeChosen: false,
    accessStatus: over.accessActive ? "ACTIVE" : over.accessUntil ? "EXPIRED" : "NONE",
    accessAt: over.accessActive ? (over.validUntil ?? over.accessUntil) : over.accessUntil,
    updated: "2026-09-01T00:00:00Z",
    accessActive: false,
    aura: 0,
    spins: 0,
    ...over,
  }
}

const PEOPLE = [
  person({
    discordId: "214906139328839681",
    discordDisplayName: "Ally",
    discordUsername: "alice",
    discordUsernameUpdated: "2026-09-10T00:00:00Z",
    discordDisplayNameUpdated: "2026-09-10T00:00:00Z",
    minecraftUuid: "11111111-2222-3333-4444-555555555555",
    mcName: "AliceMC",
    mcNameUpdated: "2026-09-10T00:00:00Z",
    linked: "2026-08-01T00:00:00Z",
    accessActive: true,
    accessUntil: "2027-01-01T00:00:00Z",
    localeChosen: true,
    country: "us-east",
    timeZone: "America/New_York",
  }),
  person({
    discordId: "300000000000000002",
    discordUsername: "bob",
    discordUsernameUpdated: "2026-09-10T00:00:00Z",
    memberState: "LEFT",
  }),
  person({
    discordId: "400000000000000003",
    discordUsername: "carol",
    discordUsernameUpdated: "2026-09-10T00:00:00Z",
    memberState: "BANNED",
  }),
]

/** 21 accounts that all match one search string, to hold the "filter, then page" order. */
export function manyMatches(): Record<string, unknown>[] {
  return Array.from({ length: 21 }, (_, index) =>
    person({
      discordId: `9${String(index).padStart(17, "0")}`,
      discordUsername: `searchable-${index}`,
      discordUsernameUpdated: "2026-09-10T00:00:00Z",
    }),
  )
}

/** One page of the journal's stream: each entry as its item, after the given items. */
export function journalPage(
  entries: Record<string, unknown>[],
  items: Record<string, unknown>[] = [],
  roster: Record<string, unknown>[] = PEOPLE,
) {
  const identities: Record<string, Record<string, unknown>> = {}
  for (const entry of roster) {
    const identity = {
      discordId: entry.discordId,
      discordUsername: entry.discordUsername,
      discordDisplayName: entry.discordDisplayName,
      discordAvatarUrl: entry.discordAvatarUrl,
      minecraftUuid: entry.minecraftUuid,
      mcName: entry.mcName,
    }
    identities[textOf(entry.discordId)] = identity
    if (entry.minecraftUuid) identities[textOf(entry.minecraftUuid)] = identity
  }
  return {
    items: [
      ...items,
      ...entries.map((entry) => ({ key: `e${String(entry.id)}`, occurred: entry.occurred, actor: entry.actor, entry })),
    ],
    terms: [],
    identities,
  }
}

/** Who is signed in, in every test here: the root of the admin tree below. */
export const ME = "500000000000000000"

function textOf(value: unknown): string {
  return typeof value === "string" || typeof value === "number" ? String(value) : ""
}

export function backend(
  over: {
    people?: () => Record<string, unknown>[]
    payments?: () => Record<string, unknown>[]
    /** Journal entries, newest first, which the backend answers as one page of the stream. */
    journal?: () => Record<string, unknown>[]
    /** The stream's items as they are, for alerts and runs. */
    stream?: () => Record<string, unknown>[]
    /** One person's own requests and periods, which their page asks for by their Discord id. */
    personPayments?: (discordId: string) => Record<string, unknown>[]
    grants?: (discordId: string) => Record<string, unknown>[]
    playtimePost?: (url: string, body: unknown) => { status: number; body: unknown }
    /** An aura or spins set, which the SMP carries out; DONE when polled unless a test says otherwise. */
    smpPost?: (url: string, body: unknown) => void
    smpRun?: () => Record<string, unknown>
    /** A person's inventories; none stored unless a test says otherwise. */
    inventories?: (discordId: string) => Record<string, unknown>
    /** Called when POST /api/people/{id}/inventories/refresh runs. */
    refreshInventories?: (discordId: string) => void
    /** A stack removal, which Steward answers itself. */
    removeStack?: (url: string, body: unknown) => Record<string, unknown>
    /** Called with the body of an opening in the game. */
    openInventory?: (body: unknown) => void
    /** The bot's run of a request, by kind; DONE with an empty answer unless a test says otherwise. */
    answer?: (kind: string) => Record<string, unknown>
  } = {},
) {
  return vi.fn<(url: string, init?: RequestInit) => Promise<Response>>(async (url, init) => {
    const parsed = new URL(url, "http://localhost")
    const path = parsed.pathname
    if (path.endsWith("/playtime") && init?.method === "POST") {
      const answer = over.playtimePost?.(path, requestBody(init)) ?? {
        status: 202,
        body: { id: "bot:set_playtime", status: "PENDING" },
      }
      return json(answer.status, answer.body)
    }
    if (/^\/api\/people\/\d+\/(aura|spins)$/.test(path) && init?.method === "POST") {
      over.smpPost?.(path, requestBody(init))
      return json(202, { id: "smp:1", status: "PENDING" })
    }
    if (path === "/api/commands/smp:1") return json(200, over.smpRun?.() ?? { id: "smp:1", status: "DONE" })
    if (path === "/api/access/settle") {
      // steward books it itself and answers at once; the bot only reacts.
      return json(200, { outcome: "BOOKED", days: 30, until: "2026-10-01T00:00:00Z" })
    }
    if (/^\/api\/people\/\d+\/grant-preview$/.test(path)) {
      const from = "2027-01-01T00:00:00Z"
      const days = Number(parsed.searchParams.get("days"))
      return json(200, { from, until: new Date(Date.parse(from) + days * 86_400_000).toISOString() })
    }
    if (path.startsWith("/api/access/")) {
      // Every other write is a request in the bot's inbox, which the bot carries out: 202 and an id to poll.
      return json(202, { id: `bot:${path.split("/").pop()!}`, status: "PENDING" })
    }
    if (path.startsWith("/api/commands/bot:")) {
      const id = path.slice("/api/commands/".length)
      return json(200, over.answer?.(id.slice("bot:".length).toUpperCase()) ?? { id, status: "DONE", answer: {} })
    }
    if (path.startsWith("/api/pack-exemptions/") && init?.method === "POST") {
      return json(200, { outcome: "CHANGED" })
    }
    if (path.startsWith("/api/admins/") && init?.method === "POST") {
      return json(200, { outcome: path.endsWith("/grant") ? "GRANTED" : "REVOKED", removed: [] })
    }
    if (path === "/api/me") {
      return json(200, { signedIn: true, id: ME, minecraftHeadBaseUrl: "https://crafatar.com/avatars" })
    }
    if (path === "/api/people/lookup") {
      const roster = over.people ? over.people() : PEOPLE
      const discordIds = new Set((parsed.searchParams.get("discord") ?? "").split(",").filter(Boolean))
      const mcUuids = new Set(
        (parsed.searchParams.get("mc") ?? "")
          .split(",")
          .filter(Boolean)
          .map((value) => value.replace(/-/g, "").toLowerCase()),
      )
      const q = parsed.searchParams.get("q")
      const matches =
        discordIds.size > 0 || mcUuids.size > 0
          ? roster.filter(
              (entry) =>
                discordIds.has(textOf(entry.discordId)) ||
                (Boolean(entry.minecraftUuid) &&
                  mcUuids.has(textOf(entry.minecraftUuid).replace(/-/g, "").toLowerCase())),
            )
          : q !== null
            ? roster.filter((entry) =>
                [entry.discordId, entry.discordUsername, entry.discordDisplayName, entry.mcName]
                  .map((value) => textOf(value).toLowerCase())
                  .some((value) => value.includes(q.trim().toLowerCase())),
              )
            : []
      return json(200, {
        items: matches.map((entry) => ({
          discordId: entry.discordId,
          discordUsername: entry.discordUsername,
          discordDisplayName: entry.discordDisplayName,
          discordAvatarUrl: entry.discordAvatarUrl,
          minecraftUuid: entry.minecraftUuid,
          mcName: entry.mcName,
        })),
      })
    }
    if (path === "/api/people") {
      const all = over.people ? over.people() : PEOPLE
      const q = (parsed.searchParams.get("q") ?? "").trim().toLowerCase()
      const filterTokens = new Set(
        parsed.searchParams
          .getAll("filter")
          .flatMap((raw) => raw.split(","))
          .map((token) => token.trim().toLowerCase())
          .filter(Boolean),
      )
      const filtered = all.filter((entry) => {
        if (filterTokens.has("access") && !entry.accessActive) return false
        if (filterTokens.has("admin") && !entry.admin) return false
        if (filterTokens.has("supporter") && !entry.donor) return false
        if (filterTokens.has("linked") && !entry.minecraftUuid) return false
        if (filterTokens.has("unlinked") && entry.minecraftUuid) return false
        if (q !== "") {
          const hay = [
            entry.discordId,
            entry.discordUsername,
            entry.discordDisplayName,
            entry.mcName,
            entry.minecraftUuid,
          ]
            .map((value) => textOf(value).toLowerCase())
            .join(" ")
          if (!hay.includes(q)) return false
        }
        return true
      })
      const sortKey = parsed.searchParams.get("sort") ?? "seen"
      const dir = parsed.searchParams.get("dir") === "asc" ? 1 : -1
      const metric = (entry: Record<string, unknown>): number => {
        if (sortKey === "access")
          return typeof entry.accessUntil === "string" ? Date.parse(entry.accessUntil) : -Infinity
        if (sortKey === "playtime") return typeof entry.playtimeSeconds === "number" ? entry.playtimeSeconds : -1
        if (sortKey === "aura") return Number(entry.aura ?? 0)
        if (sortKey === "spins") return Number(entry.spins ?? 0)
        return entry.online ? Infinity : typeof entry.lastSeen === "string" ? Date.parse(entry.lastSeen) : -Infinity
      }
      const sorted = filtered.toSorted((a, b) => {
        const diff = metric(a) - metric(b)
        if (diff !== 0) return diff * dir
        return textOf(a.discordId).localeCompare(textOf(b.discordId))
      })
      const limit = Number.parseInt(parsed.searchParams.get("limit") ?? "20", 10)
      const offset = Number.parseInt(parsed.searchParams.get("after") ?? "0", 10) || 0
      const items = sorted.slice(offset, offset + limit)
      const next = offset + limit < sorted.length ? String(offset + limit) : undefined
      const adminNames: Record<string, string> = {}
      for (const entry of items) {
        for (const ref of [entry.adminGrantedBy, entry.packExemptBy]) {
          if (typeof ref === "string" && !adminNames[ref]) {
            const found = all.find((candidate) => candidate.discordId === ref)
            adminNames[ref] = textOf(found?.discordDisplayName ?? found?.discordUsername ?? found?.mcName ?? ref)
          }
        }
      }
      const belowOf = (rootId: string) => {
        const below = new Set<string>()
        const queue = all
          .filter((candidate) => candidate.admin && candidate.adminGrantedBy === rootId)
          .map((candidate) => textOf(candidate.discordId))
        while (queue.length > 0) {
          const id = queue.shift()!
          if (below.has(id)) continue
          below.add(id)
          for (const child of all) {
            if (child.admin && child.adminGrantedBy === id) queue.push(textOf(child.discordId))
          }
        }
        return below
      }
      const callerBelow = belowOf(ME)
      const revocableBranchSizes: Record<string, number> = {}
      for (const entry of items) {
        const id = textOf(entry.discordId)
        if (entry.admin && callerBelow.has(id)) {
          revocableBranchSizes[id] = belowOf(id).size
        }
      }
      return json(200, { items, total: sorted.length, ...(next ? { next } : {}), adminNames, revocableBranchSizes })
    }
    const singlePerson = /^\/api\/people\/(\d+)$/.exec(path)
    if (singlePerson) {
      const [, discordId] = singlePerson
      const all = over.people ? over.people() : PEOPLE
      const found = all.find((candidate) => candidate.discordId === discordId)
      if (!found) return json(404, { error: "no user with this id" })
      const nameOf = (id: unknown) => {
        if (typeof id !== "string") return undefined
        const match = all.find((candidate) => candidate.discordId === id)
        return textOf(match?.discordDisplayName ?? match?.discordUsername ?? match?.mcName ?? id)
      }
      const belowOf = (rootId: string) => {
        const below = new Set<string>()
        const queue = all
          .filter((candidate) => candidate.admin && candidate.adminGrantedBy === rootId)
          .map((candidate) => textOf(candidate.discordId))
        while (queue.length > 0) {
          const id = queue.shift()!
          if (below.has(id)) continue
          below.add(id)
          for (const child of all) {
            if (child.admin && child.adminGrantedBy === id) queue.push(textOf(child.discordId))
          }
        }
        return below
      }
      const canRevokeAdmin = Boolean(found.admin) && belowOf(ME).has(discordId)
      const adminBranchSize = found.admin ? belowOf(discordId).size : 0
      return json(200, {
        person: found,
        adminGrantedByName: nameOf(found.adminGrantedBy),
        packExemptByName: nameOf(found.packExemptBy),
        canRevokeAdmin,
        adminBranchSize,
      })
    }
    const own = /^\/api\/people\/(\d+)\/(payments|grants)$/.exec(path)
    if (own) {
      const [, discordId, what] = own
      return json(200, (what === "payments" ? over.personPayments : over.grants)?.(discordId) ?? [])
    }
    const inventories = /^\/api\/people\/(\d+)\/inventories(\/remove|\/open|\/refresh)?$/.exec(path)
    if (inventories) {
      const [, discordId, action] = inventories
      if (!action) return json(200, over.inventories?.(discordId) ?? { linked: true, states: [] })
      if (action === "/refresh") {
        over.refreshInventories?.(discordId)
        return json(200, over.inventories?.(discordId) ?? { linked: true, states: [] })
      }
      const body = requestBody(init)
      if (action === "/open") {
        over.openInventory?.(body)
        return new Response(null, { status: 204 })
      }
      const receipt = over.removeStack?.(path, body)
      return receipt ? json(200, receipt) : json(409, { message: "No removal receipt" })
    }
    if (path === "/api/game-data") return json(200, { datapacks: [], registries: {}, tags: {} })
    if (path === "/api/topology") return json(200, NETWORK_MAP)
    if (path === "/api/payments") {
      const all = over.payments ? over.payments() : []
      const roster = over.people ? over.people() : PEOPLE
      const byId = new Map(roster.map((entry) => [textOf(entry.discordId), entry]))
      const enriched: Record<string, unknown>[] = all.map((entry) => {
        const owner = byId.get(textOf(entry.discordId))
        return {
          ...entry,
          ...(owner
            ? {
                discordUsername: owner.discordUsername,
                discordDisplayName: owner.discordDisplayName,
                discordAvatarUrl: owner.discordAvatarUrl,
                minecraftUuid: owner.minecraftUuid,
                mcName: owner.mcName,
              }
            : {}),
        }
      })
      const nowMs = Date.now()
      const openRows = enriched.filter((entry) => entry.status === "OPEN")
      const overdueRows = openRows.filter((entry) => Date.parse(textOf(entry.expires)) <= nowMs)
      const paidRows = enriched.filter((entry) => entry.status === "PAID")
      const totals = {
        openCount: openRows.length,
        overdueCount: overdueRows.length,
        paidCount: paidRows.length,
        paidCents: paidRows.reduce(
          (sum, entry) => sum + Number(entry.matchedCents ?? Number(entry.amountCents) + Number(entry.donationCents)),
          0,
        ),
        donationCents: paidRows.reduce((sum, entry) => sum + Number(entry.donationCents), 0),
        requestedCents: paidRows.reduce(
          (sum, entry) => sum + Number(entry.amountCents) + Number(entry.donationCents),
          0,
        ),
      }
      const q = (parsed.searchParams.get("q") ?? "").trim().toLowerCase()
      const status = parsed.searchParams.get("status") ?? ""
      const overdue = parsed.searchParams.get("overdue") === "true"
      const filtered = enriched.filter((entry) => {
        if (status && entry.status !== status) return false
        if (overdue && !(entry.status === "OPEN" && Date.parse(textOf(entry.expires)) <= nowMs)) return false
        if (q !== "") {
          const hay = [entry.reference, entry.discordId, entry.discordUsername, entry.discordDisplayName, entry.mcName]
            .map((value) => textOf(value).toLowerCase())
            .join(" ")
          if (!hay.includes(q)) return false
        }
        return true
      })
      const limit = Number.parseInt(parsed.searchParams.get("limit") ?? "50", 10)
      const offset = Number.parseInt(parsed.searchParams.get("after") ?? "0", 10) || 0
      const items = filtered.slice(offset, offset + limit)
      const next = offset + limit < filtered.length ? String(offset + limit) : undefined
      return json(200, { items, ...(next ? { next } : {}), total: filtered.length, totals })
    }
    if (path === "/api/web-push/devices") return json(200, [])
    if (path.startsWith("/api/journal")) {
      const roster = over.people ? over.people() : PEOPLE
      return json(200, journalPage(over.journal?.() ?? [], over.stream?.() ?? [], roster))
    }
    if (path === "/api/alerts") return json(200, { checkedAt: "2026-09-18T09:30:00Z", level: "ok", alerts: [] })
    throw new Error(`the page asked for ${url}, which this test did not expect`)
  })
}

export function draw(node: ReactNode, at = "/") {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  })
  // A router, because Entity draws a service as a link to its page and the roster a person as one to theirs.
  const root = createRootRoute({ component: () => <>{node}</> })
  const service = createRoute({ getParentRoute: () => root, path: "/services/$name" })
  const personPage = createRoute({
    getParentRoute: () => root,
    path: "/users/$id",
    validateSearch: (raw: Record<string, unknown>) =>
      typeof raw.tab === "string" && raw.tab !== "periods" ? { tab: raw.tab } : {},
  })
  const router = createRouter({
    routeTree: root.addChildren([service, personPage]),
    history: createMemoryHistory({ initialEntries: [at] }),
  })
  const drawn = render(
    <QueryClientProvider client={queryClient}>
      <TooltipProvider>
        <RouterProvider router={router} />
      </TooltipProvider>
    </QueryClientProvider>,
  )
  return { ...drawn, router }
}

/** Clicks one of a row's actions, opening its menu first when it has one. */
export async function clickRowAction(name: RegExp) {
  const trigger = await screen.findByRole("button", { name: /^Actions for/ })
  fireEvent.pointerDown(trigger)
  fireEvent.click(trigger)
  const menu = await screen.findByRole("menu")
  fireEvent.click(within(menu).getByRole("menuitem", { name }))
}
