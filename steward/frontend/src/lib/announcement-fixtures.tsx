import type { ReactNode } from "react"
import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { render } from "@testing-library/react"
import { vi } from "vitest"

import type { AnnouncementList, AnnouncementView, Document, DocumentView } from "@/lib/api"
import { urlOf } from "@/lib/query-fixtures"
import { TooltipProvider } from "@/components/ui/tooltip"

/** Shared fixtures of the Announcements page tests: documents, list rows and a stubbed Steward backend. */
export function json(status: number, body: unknown): Response {
  return new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  })
}

export function deferredResponse() {
  let complete: ((response: Response) => void) | undefined
  const promise = new Promise<Response>((resolve) => {
    complete = resolve
  })
  return { promise, resolve: (response: Response) => complete?.(response) }
}

export function text(en: string, de: string, style?: "TITLE"): Document {
  return { parts: [{ type: "TEXT", lines: [{ text: { en, de }, ...(style ? { style } : {}) }] }] }
}

export const TEMPLATE_DOCUMENT = text("Announcement", "Announcement DE", "TITLE")

export const TEMPLATE: DocumentView = {
  declaration: {
    namespace: "discord",
    name: "announcement",
    title: "Write announcement",
    englishOnly: false,
    area: "Announcements",
    shape: "MESSAGE",
    rows: 0,
    values: {},
    slots: [],
  },
  slotLabels: {},
  services: ["discord-bot"],
  game: false,
  packaged: TEMPLATE_DOCUMENT,
  hash: "h",
  outdated: false,
  adapted: [],
  status: { changed: false, missing: false, identical: false, fallenBack: false, languages: {} },
  revision: "",
}

export function draft(id: number, document: Document, channels: Record<string, string>): AnnouncementView {
  return {
    id,
    document,
    changed: "2026-11-01T10:00:00Z",
    targets: Object.entries(channels).map(([language, channel]) => ({
      language,
      channel,
      delivery: "UNSENT",
      editing: false,
      readbackRequested: false,
    })),
    posts: [],
    edits: [],
    removalConsequences: Object.entries(channels).map(([language, channel]) => ({
      language,
      channel,
      consequence: "NONE",
    })),
  }
}

export function sent(id: number, document: Document, notPosted: string[] = []): AnnouncementView {
  return {
    id,
    document,
    changed: "2026-10-01T10:00:00Z",
    sent: "2026-10-01T10:05:00Z",
    targets: ["de", "en"].map((language) => ({
      language,
      channel: language === "de" ? "111" : "222",
      delivery: notPosted.includes(language) ? "NOT_POSTED" : "POSTED",
      discordMessageId: notPosted.includes(language) ? undefined : `msg-${language}`,
      editing: false,
      readbackRequested: false,
    })),
    posts: [],
    edits: [],
    removalConsequences: [],
  }
}

export type Call = { method: string; url: string; body: unknown }

export function backend(
  partial: Pick<AnnouncementList, "drafts" | "sent"> &
    Partial<
      Pick<AnnouncementList, "templates" | "template" | "languages" | "defaultChannels" | "guildId" | "globals">
    > & {
      receipts?: Record<number, AnnouncementView>
    },
) {
  const list: AnnouncementList = {
    drafts: partial.drafts,
    sent: partial.sent,
    templates: partial.templates ?? [],
    languages: partial.languages ?? ["en", "de"],
    defaultChannels: partial.defaultChannels ?? { en: "222", de: "111" },
    guildId: "guildId" in partial ? partial.guildId : "999999",
    template: "template" in partial ? partial.template : TEMPLATE,
    globals: partial.globals ?? {},
  }
  const receipts = partial.receipts ?? {}
  const calls: Call[] = []
  vi.stubGlobal(
    "fetch",
    vi.fn(async (input: RequestInfo | URL, init?: { method?: string; body?: string }) => {
      const url = urlOf(input)
      const method = init?.method ?? "GET"
      if (method !== "GET" && url !== "/api/documents/render")
        calls.push({ method, url, body: init?.body ? JSON.parse(init.body) : undefined })
      if (url === "/api/announcements" && method === "GET") return json(200, list)
      const receiptMatch = /^\/api\/announcements\/(\d+)$/.exec(url)
      if (receiptMatch && method === "GET") {
        const found = receipts[Number(receiptMatch[1])]
        return found ? json(200, found) : json(404, { message: "Not found" })
      }
      if (url === "/api/announcements" && method === "POST") return json(201, { id: 9 })
      if (/^\/api\/announcements\/\d+\/duplicate$/.test(url)) return json(201, { id: 10 })
      if (/^\/api\/announcements\/\d+\/schedule$/.test(url)) return json(204, undefined)
      if (/^\/api\/announcements\/\d+\/cancel$/.test(url)) return json(200, { cancelled: ["en"] })
      if (/^\/api\/announcements\/\d+$/.test(url)) return json(204, undefined)
      if (/^\/api\/announcements\/\d+\/send$/.test(url)) return json(202, { ids: { de: "announce:5:de" } })
      if (/^\/api\/announcements\/\d+\/edit$/.test(url))
        return json(202, { ids: { de: "announce:7:de", en: "announce:8:en" } })
      if (/^\/api\/announcements\/\d+\/inspect$/.test(url)) return json(202, undefined)
      if (/^\/api\/announcements\/\d+\/test$/.test(url)) return json(202, { id: "bot:6", status: "PENDING" })
      if (/^\/api\/announcement-templates\/\d+$/.test(url)) return json(204, undefined)
      if (url.startsWith("/api/commands/")) return json(200, { id: "announce:5:de", status: "DONE" })
      if (url === "/api/documents/render") return json(200, { components: 1, most: 40, problems: [] })
      if (url === "/api/discord/channels") {
        return json(200, {
          available: true,
          entries: [
            { id: "111", name: "announcements-de", type: 0 },
            { id: "222", name: "announcements", type: 0 },
          ],
        })
      }
      if (url === "/api/game-data") return json(404, {})
      throw new Error(`the page asked for ${method} ${url}, which this test did not expect`)
    }),
  )
  return calls
}

export function draw(
  node: ReactNode,
  queryClient = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } }),
) {
  return render(
    <QueryClientProvider client={queryClient}>
      <TooltipProvider>{node}</TooltipProvider>
    </QueryClientProvider>,
  )
}

export function phone() {
  vi.stubGlobal("matchMedia", (query: string) => ({
    matches: query.startsWith("(max-width"),
    media: query,
    onchange: null,
    addEventListener() {},
    removeEventListener() {},
    addListener() {},
    removeListener() {},
    dispatchEvent: () => false,
  }))
}
