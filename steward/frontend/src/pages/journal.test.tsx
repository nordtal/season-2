import { cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { Actor, Alert, JournalItem } from "@/lib/api"
import { JournalPage, edges, lasted } from "@/pages/journal"
import { IDENTIFIER_PATTERN } from "@/components/steward/identity"
import { backend, draw, journalPage } from "@/pages/access.fixtures"
import { runSummary } from "@/lib/query-fixtures"

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

/** Somebody the roster no longer knows is named as such. */
const JOURNAL_ENTRIES = () => [
  {
    id: "j1",
    occurred: "2026-09-18T09:00:00Z",
    action: "GRANT_ACCESS",
    actor: { kind: "PERSON", person: "214906139328839681" },
    subject: "300000000000000002",
    line: {
      key: "journal.grant-access",
      args: { days: { kind: "number", value: 30 }, until: { kind: "instant", value: "2026-10-18T09:00:00Z" } },
    },
  },
]

it("clears Journal filters while retaining a pending search, then clears search independently", async () => {
  const fetched = backend({})
  vi.stubGlobal("fetch", fetched)
  const { router } = draw(<JournalPage />)
  const search = await screen.findByRole("searchbox", { name: "Search the journal" })
  fireEvent.click(screen.getByRole("button", { name: "Filters" }))
  const filters = await screen.findByRole("dialog")
  fireEvent.click(within(filters).getByRole("button", { name: "Runs" }))
  fireEvent.click(within(filters).getByRole("button", { name: "24 h" }))
  await waitFor(() => expect(router.history.location.search).toContain("window=24h"))
  fireEvent.change(search, { target: { value: "maintenance" } })
  fireEvent.click(within(filters).getByRole("button", { name: "Clear filters" }))
  await waitFor(() => expect(router.history.location.search).toBe("?q=maintenance"))
  fireEvent.click(within(filters).getByRole("button", { name: "Runs" }))
  fireEvent.click(screen.getByRole("button", { name: "Clear the search" }))
  await waitFor(() => expect(router.history.location.search).toBe("?kind=RUNS"))
  expect(document.activeElement).toBe(search)
})

describe("JournalPage - profiles, never user ids", () => {
  it("draws the names of both people and neither of their ids without calling /api/people", async () => {
    const fetched = backend({ journal: JOURNAL_ENTRIES })
    vi.stubGlobal("fetch", fetched)
    draw(<JournalPage />)

    await screen.findAllByText("Access granted")
    expect(await screen.findByText("Ally")).toBeTruthy()
    expect(screen.getByText("bob")).toBeTruthy()
    expect(screen.getByText(/^Granted 30 days of access until /)).toBeTruthy()
    expect(IDENTIFIER_PATTERN.test(document.body.textContent ?? "")).toBe(false)
    const peopleCalls = fetched.mock.calls.filter(([url]) => url.startsWith("/api/people"))
    expect(peopleCalls).toEqual([])
  })

  it("says so rather than going anonymous for somebody the roster does not know", async () => {
    const fetched = backend({
      journal: () => [
        {
          id: "j2",
          occurred: "2026-09-18T09:00:00Z",
          action: "REVOKE_ACCESS",
          actor: { kind: "PERSON", person: "999999999999999999" },
          line: { key: "journal.revoke-access", args: { grants: { kind: "number", value: 1 } } },
        },
      ],
    })
    vi.stubGlobal("fetch", fetched)
    draw(<JournalPage />)

    await screen.findByText("Revoked 1 grant of access.")
    expect(await screen.findByText("Discord name unknown")).toBeTruthy()
    // The id lives in the popover, next to a button that copies it.
    expect(IDENTIFIER_PATTERN.test(document.body.textContent ?? "")).toBe(false)
    expect(fetched.mock.calls.filter(([url]) => url.startsWith("/api/people"))).toEqual([])
  })

  it("names the host as the host", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        journal: () => [
          {
            id: "j3",
            occurred: "2026-09-18T09:00:00Z",
            action: "CONSOLE",
            actor: { kind: "HOST" },
            line: {
              key: "journal.console",
              args: { service: { kind: "text", value: "smp" }, command: { kind: "text", value: "list" } },
            },
          },
        ],
      }),
    )
    draw(<JournalPage />)

    const service = await screen.findByRole("link", { name: "SMP" })
    expect(service.getAttribute("href")).toBe("/services/smp")
    expect(service.closest("span.wrap-anywhere")?.textContent).toBe("Typed “list” into the console of SMP.")
    expect((await screen.findAllByText("Host"))[0].closest("[data-entity='unknown']")).toBeNull()
  })

  it("resolves Discord display names and service titles inside journal lines", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        journal: () => [
          {
            id: "j4",
            occurred: "2026-09-18T09:05:00Z",
            action: "REVOKE_ADMIN",
            actor: { kind: "PERSON", person: "214906139328839681" },
            line: {
              key: "journal.revoke-admin",
              args: { count: { kind: "number", value: 1 }, below: { kind: "text", value: "@300000000000000002" } },
            },
          },
          {
            id: "j5",
            occurred: "2026-09-18T09:00:00Z",
            action: "SAVE_SETTINGS",
            actor: { kind: "PERSON", person: "214906139328839681" },
            line: {
              key: "journal.save-settings",
              args: { group: { kind: "text", value: "round" }, service: { kind: "text", value: "hunger-games" } },
            },
          },
        ],
      }),
    )
    draw(<JournalPage />)

    expect(await screen.findByText("Removed the admin role, and from bob below.")).toBeTruthy()
    const service = screen.getByRole("link", { name: "Hunger Games" })
    expect(service.closest("span.wrap-anywhere")?.textContent).toBe("Saved round of Hunger Games.")
  })

  it("draws Steward itself when no admin was behind the line", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        journal: () => [
          {
            id: "j3",
            occurred: "2026-09-18T09:00:00Z",
            action: "SETTLE",
            actor: { kind: "STEWARD" },
            line: {
              key: "journal.settle-by-hand",
              args: {
                reference: { kind: "text", value: "NT-7" },
                days: { kind: "number", value: 30 },
                ordered: { kind: "number", value: 30 },
                donation: { kind: "money", value: { minor: 0, currency: "EUR" } },
              },
            },
          },
        ],
      }),
    )
    draw(<JournalPage />)

    await screen.findAllByText("Payment settled")
    expect(screen.getByText("Steward")).toBeTruthy()
  })
})

const ALERT: Omit<Alert, "level"> = {
  actor: { kind: "STEWARD" },
  type: "service",
  subject: "smp",
  title: { key: "alert.not-running", args: { service: { kind: "text", value: "smp" } } },
  detail: [],
  measured: [{ gauge: "CONTAINER_STATE", subject: "smp", state: "exited" }],
  path: "/services/smp",
  target: { kind: "service", id: "smp" },
}
it("links the services named by an older-images alert without repeating the list", async () => {
  const alert: Alert = {
    ...ALERT,
    level: "warn",
    title: { key: "alert.older-image", args: { count: { kind: "number", value: 1 } } },
    measured: [{ gauge: "OLDER_IMAGE", subject: "smp" }],
    detail: [
      {
        key: "alert.older-on",
        args: {
          services: { kind: "list", value: [{ kind: "text", value: "SMP" }] },
          count: { kind: "number", value: 1 },
        },
      },
    ],
  }
  vi.stubGlobal(
    "fetch",
    backend({ stream: () => [{ key: "images", occurred: "2026-09-18T09:00:00Z", actor: alert.actor, alert }] }),
  )
  draw(<JournalPage />)

  const row = (await screen.findByText("An older image is running")).closest("li")!
  expect(within(row).getByRole("link", { name: "SMP" }).getAttribute("href")).toBe("/services/smp")
  expect(row.textContent).not.toContain("older than the registry")
  expect(row.firstElementChild?.querySelector("time")?.getAttribute("datetime")).toBe("2026-09-18T09:00:00Z")
})

it("links the service of a service alert and keeps its diagnostic line", async () => {
  const alert: Alert = {
    ...ALERT,
    level: "down",
    detail: [
      {
        key: "alert.docker-state",
        args: { service: { kind: "text", value: "smp" }, state: { kind: "text", value: "exited" } },
      },
    ],
  }
  vi.stubGlobal(
    "fetch",
    backend({ stream: () => [{ key: "down", occurred: "2026-09-18T09:00:00Z", actor: alert.actor, alert }] }),
  )
  draw(<JournalPage />)

  const row = (await screen.findByText("SMP is not running")).closest("li")!
  expect(within(row).getByRole("link", { name: "SMP" }).getAttribute("href")).toBe("/services/smp")
  expect(within(row).getByText("Docker reports the state exited.")).toBeTruthy()
})

const STEWARD: Actor = { kind: "STEWARD" }

/** An outage of smp from 09:00 to 09:42 with a console line during it, newest first. */
const OUTAGE = (): JournalItem[] => [
  {
    key: "e3",
    occurred: "2026-09-18T09:42:00Z",
    actor: STEWARD,
    // An all-clear names its action, not the subject the alert measured.
    alert: {
      ...ALERT,
      level: "ok",
      subject: "services",
      measured: [],
      title: { key: "alert.clear", args: { type: { kind: "text", value: "service" } } },
    },
    opened: "2026-09-18T09:00:00Z",
  },
  {
    key: "e2",
    occurred: "2026-09-18T09:10:00Z",
    actor: { kind: "HOST" },
    entry: {
      id: "e2",
      occurred: "2026-09-18T09:10:00Z",
      action: "CONSOLE",
      actor: { kind: "HOST" },
      line: {
        key: "journal.console",
        args: { service: { kind: "text", value: "smp" }, command: { kind: "text", value: "list" } },
      },
    },
  },
  { key: "e1", occurred: "2026-09-18T09:00:00Z", actor: STEWARD, alert: { ...ALERT, level: "down" } },
]

function edge(key: string): string | null | undefined {
  return document.querySelector(`[data-key='${key}']`)?.getAttribute("data-edge")
}

describe("JournalPage - an alert's span", () => {
  it("draws the alert's edge along the entries while it is open, and the all-clear says how long it lasted", async () => {
    vi.stubGlobal("fetch", backend({ stream: OUTAGE }))
    draw(<JournalPage />)

    expect(await screen.findByText("after 42 min")).toBeTruthy()
    expect([edge("e3"), edge("e2"), edge("e1")]).toEqual(["ok", "down", "down"])
  })

  it("leaves the entries before and after an outage without an edge", () => {
    const before: JournalItem = { key: "e0", occurred: "2026-09-18T08:00:00Z", actor: { kind: "STEWARD" } }
    const after: JournalItem = { key: "e4", occurred: "2026-09-18T10:00:00Z", actor: { kind: "STEWARD" } }
    expect(edges([after, ...OUTAGE(), before])).toEqual([undefined, "ok", "down", "down", undefined])
  })

  it("says hours once an alert lasted an hour or more", () => {
    expect(lasted("2026-09-18T09:00:00Z", "2026-09-18T10:05:00Z")).toBe("after 1 h 5 min")
  })
})

describe("JournalPage - an alert's detail", () => {
  it("draws an address as code, without the backticks of the text", async () => {
    const url = "https://pack.nordtal.eu/nordtal.zip"
    vi.stubGlobal(
      "fetch",
      backend({
        stream: () => [
          {
            key: "p1",
            occurred: "2026-09-18T09:00:00Z",
            actor: STEWARD,
            alert: {
              ...ALERT,
              level: "down",
              detail: [{ key: "alert.offered-pack", args: { url: { kind: "text", value: url } } }],
              measured: [],
            },
          },
        ],
      }),
    )
    draw(<JournalPage />)

    const code = await screen.findByText(url, { selector: "code" })
    expect(code.closest("p")?.textContent).toContain(`${url} does not answer.`)
    expect(document.body.textContent).not.toContain("`")
  })
})

describe("JournalPage - a run is one row that links to its page", () => {
  it("draws the run's kind, status, services, its finished work and why it failed", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        stream: () => [
          {
            key: "r0000000000000000042",
            occurred: "2026-09-18T09:00:00Z",
            actor: STEWARD,
            run: {
              id: 42,
              kind: "UPDATE",
              status: "FAILED",
              services: ["smp", "proxy"],
              summary: runSummary({
                services: 1,
                notes: [{ step: "VERIFY", outcome: "FAILED", reason: "NOT_HEALTHY", services: ["proxy"] }],
              }),
            },
          },
        ],
      }),
    )
    draw(<JournalPage />)

    const link = await screen.findByRole("link", { name: "Update" })
    expect(link.getAttribute("href")).toBe("/runs/42")
    expect(screen.getByRole("link", { name: "Proxy" }).getAttribute("href")).toBe("/services/proxy")
    expect(screen.getByText("1 service")).toBeTruthy()
    expect(screen.getByText("Wait until healthy on Proxy: No healthy report came in time.")).toBeTruthy()
    expect(screen.getAllByText("failed").length).toBeGreaterThan(0)
  })

  it("says what a finished update did and leaves routine player telemetry to the run page", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        stream: () => [
          {
            key: "r0000000000000000043",
            occurred: "2026-09-18T09:00:00Z",
            actor: STEWARD,
            run: {
              id: 43,
              kind: "UPDATE",
              status: "DONE",
              services: ["smp"],
              summary: runSummary({ services: 2, artefacts: 4 }),
            },
          },
        ],
      }),
    )
    draw(<JournalPage />)

    expect(await screen.findByText("2 services, 4 artefacts")).toBeTruthy()
    expect(screen.queryByText(/player count/)).toBeNull()
  })
})

describe("JournalPage - a backup run", () => {
  it("links to its page under Backups", async () => {
    vi.stubGlobal(
      "fetch",
      backend({
        stream: () => [
          {
            key: "r0000000000000000249",
            occurred: "2026-10-23T03:00:00Z",
            actor: STEWARD,
            run: { id: 249, kind: "BACKUP", status: "DONE", services: [], summary: runSummary({ saved: 3 }) },
          },
        ],
      }),
    )
    draw(<JournalPage />)

    const link = await screen.findByRole("link", { name: "Backup" })
    expect(link.getAttribute("href")).toBe("/runs/249")
  })
})

describe("JournalPage - open now", () => {
  it("lists what is open with its level, and says nothing is open otherwise", async () => {
    const fetched = backend({})
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) =>
      url === "/api/alerts"
        ? new Response(
            JSON.stringify({ checkedAt: "2026-09-18T09:30:00Z", level: "down", alerts: [{ ...ALERT, level: "down" }] }),
            {
              status: 200,
              headers: { "content-type": "application/json" },
            },
          )
        : fetched(url, init),
    )
    draw(<JournalPage />)

    expect(await screen.findByText("SMP is not running")).toBeTruthy()
    expect(screen.getByRole("link", { name: "Open SMP" }).getAttribute("href")).toBe("/services/smp")
    expect(document.querySelector("[data-alert='down']")).toBeTruthy()
  })

  it("uses display names for open problem titles and detail lines", async () => {
    const fetched = backend({})
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) =>
      url === "/api/alerts"
        ? new Response(
            JSON.stringify({
              checkedAt: "2026-09-18T09:30:00Z",
              level: "down",
              alerts: [
                {
                  actor: { kind: "STEWARD" },
                  type: "service",
                  level: "down",
                  subject: "hunger-games",
                  title: { key: "alert.not-running", args: { service: { kind: "text", value: "hunger-games" } } },
                  detail: [
                    {
                      key: "alert.docker-state",
                      args: {
                        service: { kind: "text", value: "hunger-games" },
                        state: { kind: "text", value: "exited" },
                      },
                    },
                  ],
                  measured: [{ gauge: "CONTAINER_STATE", subject: "hunger-games", state: "exited" }],
                  path: "/services/hunger-games",
                },
              ],
            }),
            {
              status: 200,
              headers: { "content-type": "application/json" },
            },
          )
        : fetched(url, init),
    )
    draw(<JournalPage />)

    expect(await screen.findByText("Hunger Games is not running")).toBeTruthy()
    expect(screen.getByRole("link", { name: "Open Hunger Games" }).getAttribute("href")).toBe("/services/hunger-games")
    expect(screen.getByText("Docker reports the state exited.")).toBeTruthy()
  })

  it("shows a Discord name or the unknown-name label in role alert details", async () => {
    const member = "200000000000000003"
    const fetched = backend({
      stream: () => [
        {
          key: "role-not-changed",
          occurred: "2026-09-18T09:00:00Z",
          actor: STEWARD,
          alert: {
            actor: STEWARD,
            type: "bot",
            level: "warn",
            subject: "discord-bot",
            title: { key: "alert.role-not-changed", args: { role: "access", given: true } },
            detail: ["Lars", member].map((name) => ({
              key: "alert.failed-for",
              args: { person: { kind: "mention", value: { member, name } }, error: "Missing Permissions" },
            })),
            measured: [],
            path: "/users",
            target: { kind: "users" },
          },
        },
      ],
    })
    vi.stubGlobal("fetch", fetched)
    draw(<JournalPage />)

    expect(await screen.findByText("@Lars: Missing Permissions")).toBeTruthy()
    expect(screen.getByText("Discord name unknown: Missing Permissions")).toBeTruthy()
    expect(document.body.textContent).not.toContain(member)
  })

  it("says nothing is open when nothing is", async () => {
    vi.stubGlobal("fetch", backend({}))
    draw(<JournalPage />)
    expect(await screen.findByText("No open entries")).toBeTruthy()
  })
})

describe("JournalPage - one search field", () => {
  it("filters as the admin types after a short debounce and shows how the server read the words", async () => {
    const fetched = backend({ journal: JOURNAL_ENTRIES })
    const asked: string[] = []
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
      asked.push(url)
      if (url.startsWith("/api/journal?") && url.includes("q=")) {
        const terms = [
          { kind: "PAYMENT", word: "nt-abcdef", values: ["NT-ABCDEF"] },
          { kind: "DAYS", word: "30d", values: ["30"] },
          { kind: "ACTION", word: "grant", values: ["GRANT_ACCESS"] },
        ]
        return new Response(JSON.stringify({ items: [], terms }), {
          status: 200,
          headers: { "content-type": "application/json" },
        })
      }
      return fetched(url, init)
    })
    draw(<JournalPage />)

    const field = await screen.findByRole<HTMLInputElement>("searchbox", { name: "Search the journal" })
    fireEvent.change(field, { target: { value: " nt-abcdef 30d grant " } })
    await waitFor(() => expect(asked).toContain("/api/journal?limit=50&q=nt-abcdef+30d+grant"))
    expect(await screen.findByText("NT-ABCDEF")).toBeTruthy()
    expect(screen.getByText("30 days or more")).toBeTruthy()
    // A word that names one action also matches names, so the badge says the word, not the action.
    expect(screen.getByText("“grant”")).toBeTruthy()
    expect(screen.queryByRole("heading", { name: "Open now" })).toBeNull()
  })

  it("asks for the next page after the last one's cursor", async () => {
    const fetched = backend({})
    const asked: string[] = []
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
      asked.push(url)
      if (url === "/api/journal?limit=50") {
        return new Response(JSON.stringify({ ...journalPage(JOURNAL_ENTRIES()), next: "2026-09-18T09:00:00Z_ej1" }), {
          status: 200,
          headers: { "content-type": "application/json" },
        })
      }
      return fetched(url, init)
    })
    draw(<JournalPage />)

    fireEvent.click(await screen.findByRole("button", { name: "Older entries" }))
    await waitFor(() => expect(asked).toContain("/api/journal?limit=50&after=2026-09-18T09%3A00%3A00Z_ej1"))
  })

  it("filters by category and time window through structured query parameters", async () => {
    const fetched = backend({ journal: JOURNAL_ENTRIES })
    const asked: string[] = []
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => {
      asked.push(url)
      return fetched(url, init)
    })
    draw(<JournalPage />)

    fireEvent.click(await screen.findByRole("button", { name: "Filters" }))
    const filters = await screen.findByRole("dialog")
    fireEvent.click(within(filters).getByRole("button", { name: "Alerts" }))
    await waitFor(() => expect(asked.some((url) => url.includes("/api/journal?limit=50&kind=ALERTS"))).toBe(true))

    fireEvent.click(within(filters).getByRole("button", { name: "7 d" }))
    await waitFor(() => expect(asked.some((url) => url.includes("kind=ALERTS") && url.includes("since="))).toBe(true))
  })

  it("links open alerts via their structured target and suppresses duplicate active raises in the unfiltered stream", async () => {
    const fetched = backend({
      stream: () => [
        { key: "e1", occurred: "2026-09-18T09:00:00Z", actor: STEWARD, alert: { ...ALERT, level: "down" } },
      ],
    })
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) =>
      url === "/api/alerts"
        ? new Response(
            JSON.stringify({
              checkedAt: "2026-09-18T09:30:00Z",
              level: "down",
              alerts: [
                { ...ALERT, level: "down" },
                { ...ALERT, level: "down" },
              ],
            }),
            { status: 200, headers: { "content-type": "application/json" } },
          )
        : fetched(url, init),
    )
    draw(<JournalPage />)

    const openLinks = await screen.findAllByRole("link", { name: "Open SMP" })
    expect(openLinks).toHaveLength(1)
    expect(openLinks[0].getAttribute("href")).toBe("/services/smp")
    expect(document.querySelectorAll("[data-key='e1']")).toHaveLength(0)
    expect(screen.getByText("No earlier entries")).toBeTruthy()
    expect(screen.queryByText("No entries")).toBeNull()
  })

  it("omits the redundant Alert thresholds sub-header when embedded on the journal tab", async () => {
    vi.stubGlobal("fetch", backend({}))
    draw(<JournalPage />, "/journal#alert-thresholds")

    expect(await screen.findByRole("region", { name: "Alert thresholds" })).toBeTruthy()
    expect(screen.queryByRole("heading", { name: "Alert thresholds" })).toBeNull()
    expect(screen.getByRole("tab", { name: "Alert thresholds" }).getAttribute("aria-selected")).toBe("true")
    expect(screen.queryByRole("searchbox")).toBeNull()
  })

  it("links No offsite copy yet in Open now to /operations?tab=backups instead of legacy /backups", async () => {
    const fetched = backend({})
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) =>
      url === "/api/alerts"
        ? new Response(
            JSON.stringify({
              checkedAt: "2026-09-18T09:30:00Z",
              level: "warn",
              alerts: [
                {
                  type: "backup",
                  level: "warn",
                  subject: "offsite copy",
                  title: { key: "alert.no-offsite", args: {} },
                  detail: [],
                  measured: [],
                  path: "/backups",
                  target: { kind: "backups" },
                  actor: { kind: "STEWARD", name: "Steward" },
                },
              ],
            }),
            { status: 200, headers: { "content-type": "application/json" } },
          )
        : fetched(url, init),
    )
    draw(<JournalPage />)

    expect(await screen.findByText("No offsite copy yet")).toBeTruthy()
    const link = screen.getByRole("link", { name: "Open Backups" })
    expect(link.getAttribute("href")).toBe("/operations?tab=backups")
  })

  it("opens the failed run itself from a run-failure alert, ahead of its Backups target", async () => {
    const fetched = backend({})
    vi.stubGlobal("fetch", async (url: string, init?: RequestInit) =>
      url === "/api/alerts"
        ? new Response(
            JSON.stringify({
              checkedAt: "2026-09-18T09:30:00Z",
              level: "down",
              alerts: [
                {
                  type: "run",
                  level: "down",
                  subject: "42",
                  title: { key: "alert.no-offsite", args: {} },
                  detail: [],
                  measured: [],
                  path: "/runs/42",
                  target: { kind: "backups", id: "42" },
                  actor: { kind: "STEWARD", name: "Steward" },
                },
              ],
            }),
            { status: 200, headers: { "content-type": "application/json" } },
          )
        : fetched(url, init),
    )
    draw(<JournalPage />)

    const link = await screen.findByRole("link", { name: "Open run" })
    expect(link.getAttribute("href")).toBe("/runs/42")
    expect(screen.queryByRole("link", { name: "Open Backups" })).toBeNull()
  })
})
