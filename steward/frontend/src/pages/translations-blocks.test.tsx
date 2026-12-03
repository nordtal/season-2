import { cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import type { Catalog } from "@/lib/api"
import { resetDrafts } from "@/lib/drafts"
import { draw as drawWithRouter } from "@/pages/access.fixtures"
import {
  type Around,
  backend,
  documents,
  draw,
  listing,
  openFilters,
  openItem,
  Page,
  source,
  text,
  view,
} from "@/pages/translations.fixtures"

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  resetDrafts()
})

const block = (key: string, name: string, words: string) =>
  text({ key, bundle: "terms", name, texts: { en: [words] }, shown: ["CHAT", "DISCORD_MESSAGE", "STEWARD"] })

const fixture = listing(
  [
    block("terms.access", "Access", "access"),
    block("terms.network", "Network", "Nordtal"),
    block("terms.spare", "Spare", "spare"),
    text({ key: "welcome", name: "Welcome", texts: { en: ["Welcome to {@terms.network}, {@terms.access}"] } }),
    text({
      key: "greeting",
      name: "Greeting",
      texts: { en: ["Hi on {@terms.network}, {@terms.gone}"] },
      shown: ["CHAT", "DISCORD_MESSAGE", "STEWARD"],
    }),
  ],
  {
    uses: {
      "terms.access": {
        texts: ["smp/welcome"],
        documents: ["discord/notice"],
        blocks: [],
        npcs: [],
        announcements: [],
        announcementTemplates: [],
        places: [],
      },
      "terms.network": {
        texts: ["smp/welcome"],
        documents: [],
        blocks: [],
        npcs: [],
        announcements: [],
        announcementTemplates: [],
        places: [],
      },
      "terms.spare": {
        texts: [],
        documents: [],
        blocks: [],
        npcs: [],
        announcements: [],
        announcementTemplates: [],
        places: [],
      },
    },
  },
)

const notice = view(
  { name: "notice", title: "Notice" },
  {
    parts: [{ type: "TEXT", lines: [{ text: { en: "Buy {@terms.access}" } }] }],
  },
)

function drawPage(around: Around = {}) {
  vi.stubGlobal("fetch", backend(fixture, undefined, { documents: documents([notice]), ...around }))
  draw(<Page />)
}

/** The blocks the list shows, by name. */
const rows = () => ["Access", "Network", "Spare"].filter((name) => screen.queryAllByRole("button", { name }).length > 0)

describe("a building block", () => {
  it("shows how often it is used in its editor head, and not the places every block is shown in", async () => {
    drawPage()
    const access = await openItem("Access", /^Building blocks/)
    expect(within(access).getByText("Used 2 times")).toBeDefined()
    expect(screen.queryByLabelText("Shown in")).toBeNull()

    const network = await openItem("Network", /^Building blocks/)
    expect(within(network).getByText("Used once")).toBeDefined()

    const spare = await openItem("Spare", /^Building blocks/)
    expect(within(spare).getByText("Not used")).toBeDefined()
  })

  it("lists each text and document that uses it, and opens one on a click", async () => {
    drawPage()
    await openItem("Access", /^Building blocks/)

    const uses = screen.getByRole("list", { name: "Used in" })
    expect(
      within(uses)
        .getAllByRole("button")
        .map((use) => use.textContent),
    ).toEqual(["Welcome", "Notice"])
    fireEvent.click(within(uses).getByRole("button", { name: "Notice" }))
    expect(await screen.findByRole("article", { name: "Notice" })).toBeDefined()
  })

  it("filters the list to building blocks with the scope switch or kind chip", async () => {
    drawPage()
    await openItem("Access", /^Building blocks/)
    await openFilters()
    fireEvent.click(
      within(screen.getByRole("group", { name: "Kind" })).getByRole("button", { name: /^Building block/ }),
    )
    expect(rows()).toEqual(["Access", "Network", "Spare"])
    expect(
      within(screen.getByRole("list", { name: "Translations" })).queryByRole("button", { name: "Welcome" }),
    ).toBeNull()
  })
})

describe("a building block reference", () => {
  it("opens its block from the block's words in the preview", async () => {
    drawPage()
    await openItem("Welcome")

    expect(screen.queryByRole("list", { name: "Building blocks it uses" })).toBeNull()
    fireEvent.click(within(screen.getByRole("figure", { name: "Chat" })).getByRole("button", { name: "Nordtal" }))
    expect(await screen.findByRole("article", { name: "Network" })).toBeDefined()
  })

  it("opens its block from its chip in the editor", async () => {
    drawPage()
    await openItem("Welcome")

    fireEvent.click(screen.getByRole("button", { name: /terms\.access/ }))
    fireEvent.click(await screen.findByRole("button", { name: "Open building block" }))
    expect(await screen.findByRole("article", { name: "Access" })).toBeDefined()
  })

  it("to a block the list does not hold opens nothing", async () => {
    drawPage()
    await openItem("Greeting")

    expect(within(screen.getByRole("figure", { name: "Chat" })).queryByRole("button", { name: "something" })).toBeNull()
  })
})

describe("a preview", () => {
  it("draws a building block's words in every place, and a block it cannot find as missing", async () => {
    drawPage()
    await openItem("Greeting")

    for (const place of ["Chat", "Discord message", "Steward"]) {
      expect(screen.getByRole("figure", { name: place }).textContent).toContain("Hi on Nordtal, something")
    }
  })
})

describe("admin building blocks workspace", () => {
  it("counts a block used only by an NPC and disables deletion", async () => {
    const catalog: Catalog = {
      languages: ["en", "de"],
      blocks: [
        {
          key: "snippets.npc-greeting",
          bundle: "snippets",
          name: "NPC greeting",
          custom: true,
          parameters: [],
          texts: { en: "Hello.", de: "Hallo." },
          examples: { en: "Hello.", de: "Hallo." },
          uses: {
            texts: [],
            documents: [],
            blocks: [],
            announcements: [],
            announcementTemplates: [],
            places: [
              {
                consumer: "NPC",
                id: "00000000-0000-0000-0000-000000000001",
                path: "steps/s1/answers/0",
                language: "de",
              },
            ],
            npcs: [{ id: "00000000-0000-0000-0000-000000000001", name: "Runa" }],
          },
        },
      ],
    }
    const base = backend(fixture)
    vi.stubGlobal("fetch", (url: string, init?: { method?: string; body?: string }) =>
      url === "/api/translation-blocks" ? Promise.resolve(Response.json(catalog)) : base(url, init),
    )

    drawWithRouter(<Page />)
    const editor = await openItem("NPC greeting", /^Building blocks/)
    expect(within(editor).getByText("Used once")).toBeTruthy()
    const remove = within(editor).getByRole<HTMLButtonElement>("button", { name: "Delete block" })
    expect(remove.disabled).toBe(true)
    expect(remove.getAttribute("aria-describedby")).toBeTruthy()
    expect(document.getElementById(remove.getAttribute("aria-describedby") ?? "")?.textContent).toBe(
      "Used in 1 place. Remove that reference before deleting.",
    )
    const npc = within(within(editor).getByRole("list", { name: "Used in" })).getByRole("link", { name: "Runa" })
    expect(npc.getAttribute("href")).toBe(
      "/npcs/00000000-0000-0000-0000-000000000001?field=steps%2Fs1%2Fanswers%2F0&lang=de",
    )
  })

  it("creates a standalone custom block, shows announcement usage, impact diff and version history", async () => {
    const saved: Array<{ key: string; body: unknown }> = []
    let catalog: Catalog = {
      languages: ["en", "de"],
      blocks: [
        {
          key: "snippets.retry",
          bundle: "snippets",
          name: "Retry line",
          revision: "2",
          custom: true,
          parameters: [],
          texts: { en: "Try again soon.", de: "retry-de" },
          examples: { en: "Try again soon.", de: "retry-de" },
          uses: {
            texts: ["smp/welcome"],
            documents: ["discord/notice"],
            blocks: [],
            announcements: [7],
            announcementTemplates: [3],
            places: [
              { consumer: "ANNOUNCEMENT", id: "7", path: "parts/0/lines/0", language: "de" },
              { consumer: "TEMPLATE", id: "3", path: "parts/1", language: "en" },
            ],
            npcs: [],
          },
        },
      ],
    }
    const base = backend(fixture, undefined, { documents: documents([notice]) })
    vi.stubGlobal(
      "fetch",
      vi.fn(async (input: string, init?: { method?: string; body?: string }) => {
        if (input === "/api/translation-blocks" && (!init?.method || init.method === "GET")) {
          return new Response(JSON.stringify(catalog), {
            status: 200,
            headers: { "Content-Type": "application/json" },
          })
        }
        if (input.startsWith("/api/translation-blocks/") && init?.method === "PUT") {
          const key = decodeURIComponent(input.slice("/api/translation-blocks/".length))
          const raw: unknown = JSON.parse(init.body ?? "{}")
          const parsed = typeof raw === "object" && raw !== null ? raw : {}
          const name = "name" in parsed && typeof parsed.name === "string" ? parsed.name : key
          const texts =
            "texts" in parsed && typeof parsed.texts === "object" && parsed.texts !== null
              ? Object.fromEntries(
                  Object.entries(parsed.texts).filter(
                    (entry): entry is [string, string] => typeof entry[1] === "string",
                  ),
                )
              : {}
          saved.push({ key, body: parsed })
          const created = {
            key,
            bundle: "snippets",
            name,
            custom: true,
            parameters: [],
            texts,
            examples: texts,
            uses: {
              texts: [],
              documents: [],
              blocks: [],
              announcements: [],
              announcementTemplates: [],
              npcs: [],
              places: [],
            },
          }
          catalog = { ...catalog, blocks: [...catalog.blocks.filter((b) => b.key !== key), created] }
          return new Response(JSON.stringify(catalog), {
            status: 200,
            headers: { "Content-Type": "application/json" },
          })
        }
        if (input === "/api/message-changes" && init?.method === "POST") {
          return new Response(
            JSON.stringify({
              impacts: [
                {
                  consumer: "TEXT",
                  id: "smp/welcome",
                  label: "Welcome",
                  path: "variants/0",
                  language: "en",
                  before: "Try again soon.",
                  after: "Try again later.",
                  issues: [],
                  frozen: false,
                },
              ],
              issues: [],
            }),
            { status: 200, headers: { "Content-Type": "application/json" } },
          )
        }
        if (input.endsWith("/versions") && (!init?.method || init.method === "GET")) {
          return new Response(
            JSON.stringify([
              {
                id: 2,
                block: { key: "snippets.retry", name: "Retry line", parameters: [], texts: { en: "Try again soon." } },
                actor: { kind: "STEWARD" },
                saved: "2026-11-30T10:00:00Z",
              },
              {
                id: 1,
                block: { key: "snippets.retry", name: "Retry line", parameters: [], texts: { en: "Old retry." } },
                actor: { kind: "STEWARD" },
                saved: "2026-11-29T10:00:00Z",
              },
            ]),
            { status: 200, headers: { "Content-Type": "application/json" } },
          )
        }
        if (input === "/api/announcements" && (!init?.method || init.method === "GET")) {
          return new Response(
            JSON.stringify({
              drafts: [
                {
                  id: 7,
                  document: {
                    parts: [{ type: "TEXT", lines: [{ text: { en: "Summer launch", de: "Sommerstart" } }] }],
                  },
                  changed: "2026-11-30T10:00:00Z",
                  targets: [],
                },
              ],
              sent: [],
              templates: [
                {
                  id: 3,
                  name: "Weekly update",
                  document: { parts: [] },
                  changed: "2026-11-29T10:00:00Z",
                },
              ],
              languages: ["en", "de"],
              defaultChannels: {},
              globals: {},
            }),
            { status: 200, headers: { "Content-Type": "application/json" } },
          )
        }
        return base(input, init)
      }),
    )

    draw(<Page />)
    const retry = await openItem("Retry line", /^Building blocks/)
    const announcementLink = await within(retry).findByRole("link", { name: "Summer launch" })
    expect(announcementLink.getAttribute("href")).toBe(
      "/announcements?field=parts%2F0%2Flines%2F0&lang=de&announcement=7",
    )
    const templateLink = await within(retry).findByRole("link", { name: "Weekly update" })
    expect(templateLink.getAttribute("href")).toBe("/announcements?field=parts%2F1&lang=en&template=3")
    expect(within(retry).getByText("Used 4 times")).toBeTruthy()
    expect(within(retry).getByRole<HTMLButtonElement>("button", { name: "Delete block" }).disabled).toBe(true)

    // Edit EN text and observe live impact diff via /api/message-changes and live preview update.
    const enField = await source("Retry line (EN)")
    fireEvent.change(enField, { target: { value: "Try again later." } })
    const impact = await within(retry).findByRole("region", { name: "Affected content" })
    expect(await within(impact).findByText("Try again later.")).toBeTruthy()
    const preview = document.querySelector<HTMLElement>("[data-slot=translations-preview-pane]")
    expect(preview?.textContent).toContain("Try again later.")

    // Expand Versions history.
    fireEvent.click(within(retry).getByRole("button", { name: "Versions" }))
    expect(await within(retry).findByRole("button", { name: "Restore" })).toBeTruthy()

    // Create a new standalone custom block: untouched fields show no premature errors until blurred or submitted.
    fireEvent.click(screen.getByRole("button", { name: "New block" }))
    const createPane = await screen.findByRole("article", { name: "New block" })
    expect(within(createPane).getByRole("button", { name: "Cancel" })).toBeTruthy()
    fireEvent.change(within(createPane).getByLabelText("Key"), { target: { value: "Bad Key!" } })
    expect(await within(createPane).findAllByText("Use lowercase letters, digits, hyphens and dots.")).not.toHaveLength(
      0,
    )
    expect(within(createPane).queryByText("Enter a name.")).toBeNull()
    expect(within(createPane).getByRole<HTMLButtonElement>("button", { name: "Save" }).disabled).toBe(true)

    fireEvent.blur(within(createPane).getByLabelText("Name"))
    expect(await within(createPane).findByText("Enter a name.")).toBeTruthy()

    fireEvent.change(within(createPane).getByLabelText("Key"), { target: { value: "support-line" } })
    fireEvent.change(within(createPane).getByLabelText("Name"), { target: { value: "Support line" } })
    const newEnField = await source("Support line (EN)")
    fireEvent.change(newEnField, { target: { value: "Ask in Discord." } })
    fireEvent.click(within(createPane).getByRole("button", { name: "Save" }))
    await waitFor(() => expect(saved).toHaveLength(1))
    expect(saved[0].key).toBe("snippets.support-line")
  })

  it("resolves custom admin building blocks in ShortTextPreview instead of rendering something", async () => {
    const customFixture = listing([
      text({
        key: "custom-ref",
        name: "Custom ref",
        texts: { en: ["Note: {@snippets.footer}"] },
        shown: ["CHAT"],
      }),
    ])
    const base = backend(customFixture)
    const catalog: Catalog = {
      languages: ["en", "de"],
      blocks: [
        {
          key: "snippets.footer",
          bundle: "snippets",
          name: "Footer",
          custom: true,
          parameters: [],
          texts: { en: "See nordtal.eu", de: "Siehe nordtal.eu" },
          examples: { en: "See nordtal.eu", de: "Siehe nordtal.eu" },
          uses: {
            texts: ["smp/custom-ref"],
            documents: [],
            blocks: [],
            announcements: [],
            announcementTemplates: [],
            places: [],
            npcs: [],
          },
        },
      ],
    }
    vi.stubGlobal(
      "fetch",
      vi.fn(async (input: string, init?: { method?: string; body?: string }) => {
        if (input === "/api/translation-blocks" && (!init?.method || init.method === "GET")) {
          return new Response(JSON.stringify(catalog), {
            status: 200,
            headers: { "Content-Type": "application/json" },
          })
        }
        if (input === "/api/announcements" && (!init?.method || init.method === "GET")) {
          return new Response(
            JSON.stringify({
              drafts: [
                {
                  id: 7,
                  document: {
                    parts: [{ type: "TEXT", lines: [{ text: { en: "Summer launch", de: "Sommerstart" } }] }],
                  },
                  changed: "2026-11-30T10:00:00Z",
                  targets: [],
                },
              ],
              sent: [],
              templates: [
                {
                  id: 3,
                  name: "Weekly update",
                  document: { parts: [] },
                  changed: "2026-11-29T10:00:00Z",
                },
              ],
              languages: ["en", "de"],
              defaultChannels: {},
              globals: {},
            }),
            { status: 200, headers: { "Content-Type": "application/json" } },
          )
        }
        return base(input, init)
      }),
    )

    draw(<Page />)
    await openItem("Custom ref")
    await waitFor(() => {
      expect(screen.getByRole("figure", { name: "Chat" }).textContent).toContain("Note: See nordtal.eu")
    })
  })
})
