import { useState, type ReactNode } from "react"
import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react"
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

import type { AnnouncementList, AnnouncementView, Document, DocumentView } from "@/lib/api"
import { setAnnouncementDraft } from "@/lib/announcement-drafts"
import { matches, same, titleOf } from "@/lib/announcements"
import { draftValue, resetDrafts, setDraftValue } from "@/lib/drafts"
import { urlOf, wideScreen } from "@/lib/query-fixtures"
import { keys } from "@/lib/query-keys"
import { asButton } from "@/lib/test-elements"
import { Announcements, type AnnouncementSelection } from "@/components/steward/announcements"
import { AnnouncementItem } from "@/components/steward/announcement-item"
import { TooltipProvider } from "@/components/ui/tooltip"

function json(status: number, body: unknown): Response {
  return new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  })
}

function deferredResponse() {
  let complete: ((response: Response) => void) | undefined
  const promise = new Promise<Response>((resolve) => {
    complete = resolve
  })
  return { promise, resolve: (response: Response) => complete?.(response) }
}

function text(en: string, de: string, style?: "TITLE"): Document {
  return { parts: [{ type: "TEXT", lines: [{ text: { en, de }, ...(style ? { style } : {}) }] }] }
}

const TEMPLATE_DOCUMENT = text("Announcement", "Announcement DE", "TITLE")

const TEMPLATE: DocumentView = {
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

function draft(id: number, document: Document, channels: Record<string, string>): AnnouncementView {
  return {
    id,
    document,
    changed: "2026-11-01T10:00:00Z",
    targets: Object.entries(channels).map(([language, channel]) => ({
      language,
      channel,
      delivery: "UNSENT",
      editing: false,
    })),
  }
}

function sent(id: number, document: Document, notPosted: string[] = []): AnnouncementView {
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
    })),
  }
}

type Call = { method: string; url: string; body: unknown }

function backend(
  partial: Pick<AnnouncementList, "drafts" | "sent"> &
    Partial<Pick<AnnouncementList, "templates" | "template" | "languages" | "defaultChannels" | "guildId" | "globals">>,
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
  const calls: Call[] = []
  vi.stubGlobal(
    "fetch",
    vi.fn(async (input: RequestInfo | URL, init?: { method?: string; body?: string }) => {
      const url = urlOf(input)
      const method = init?.method ?? "GET"
      if (method !== "GET" && url !== "/api/documents/render")
        calls.push({ method, url, body: init?.body ? JSON.parse(init.body) : undefined })
      if (url === "/api/announcements" && method === "GET") return json(200, list)
      if (url === "/api/announcements" && method === "POST") return json(201, { id: 9 })
      if (/^\/api\/announcements\/\d+\/duplicate$/.test(url)) return json(201, { id: 10 })
      if (/^\/api\/announcements\/\d+\/schedule$/.test(url)) return json(204, undefined)
      if (/^\/api\/announcements\/\d+$/.test(url)) return json(204, undefined)
      if (/^\/api\/announcements\/\d+\/send$/.test(url)) return json(202, { ids: { de: "announce:5:de" } })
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

function draw(
  node: ReactNode,
  queryClient = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } }),
) {
  return render(
    <QueryClientProvider client={queryClient}>
      <TooltipProvider>{node}</TooltipProvider>
    </QueryClientProvider>,
  )
}

function phone() {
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

beforeEach(() => wideScreen())

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  resetDrafts()
})

describe("Announcements", () => {
  it("starts a new draft from the inline template without fetching /api/documents", async () => {
    const calls = backend({ drafts: [], sent: [] })
    draw(<Announcements />)

    // Base template is selected by default when there are no drafts or sent items.
    await screen.findByRole("article", { name: "Base template" })
    const compose = screen.getByRole("button", { name: "Write announcement" })
    await waitFor(() => expect(asButton(compose).disabled).toBe(false))
    fireEvent.click(compose)

    await waitFor(() =>
      expect(calls).toEqual([
        {
          method: "POST",
          url: "/api/announcements",
          body: { document: TEMPLATE_DOCUMENT, channels: { en: "222", de: "111" } },
        },
      ]),
    )
  })

  it("copies only configured locales when composing on an English-only network", async () => {
    const calls = backend({ drafts: [], sent: [], languages: ["en"] })
    draw(<Announcements />)
    fireEvent.click(await screen.findByRole("button", { name: "Write announcement" }))
    await waitFor(() =>
      expect(calls).toEqual([
        {
          method: "POST",
          url: "/api/announcements",
          body: {
            document: { parts: [{ type: "TEXT", lines: [{ style: "TITLE", text: { en: "Announcement" } }] }] },
            channels: { en: "222" },
          },
        },
      ]),
    )
  })

  it("saves the base template with its inline revision, preserves newer edits and refreshes Compose", async () => {
    const template = { ...TEMPLATE, revision: "inline" }
    const firstEdit = text("New packaged wording", "Announcement DE", "TITLE")
    const savedTemplate = { ...template, written: firstEdit, revision: "saved" }
    const response = deferredResponse()
    const calls = backend({ drafts: [], sent: [], template })
    const fetchDefault = globalThis.fetch
    let returned = false
    const put = vi.fn<(init: RequestInit | undefined) => void>()
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      const url = urlOf(input)
      if (url === "/api/documents/discord/announcement" && init?.method === "PUT") {
        put(init)
        return response.promise
      }
      if (url === "/api/announcements" && init?.method === "GET" && returned)
        return Promise.resolve(
          json(200, {
            drafts: [],
            sent: [],
            templates: [],
            languages: ["en", "de"],
            defaultChannels: { en: "222", de: "111" },
            template: savedTemplate,
            globals: {},
          }),
        )
      return fetchDefault(input, init)
    })
    const client = new QueryClient()
    client.setQueryData(keys.documents, { documents: [{ ...template, revision: "separate-cache" }], globals: {} })
    setDraftValue("documents", "discord/announcement", firstEdit)
    draw(<Announcements />, client)
    const article = await screen.findByRole("article", { name: "Base template" })
    fireEvent.click(within(article).getByRole("button", { name: "Save" }))
    await waitFor(() => expect(put).toHaveBeenCalledOnce())
    expect(new Headers(put.mock.calls[0]?.[0]?.headers).get("If-Match")).toBe("inline")
    fireEvent.click(within(article).getAllByRole("button", { name: "Source" })[0])
    fireEvent.change(within(article).getByDisplayValue("New packaged wording"), { target: { value: "Announcement" } })
    returned = true
    response.resolve(json(200, { documents: [savedTemplate], globals: {} }))

    await waitFor(() =>
      expect(client.getQueryData<AnnouncementList>(keys.announcements)?.template?.revision).toBe("saved"),
    )
    await waitFor(() => expect(client.isMutating()).toBe(0))
    expect(draftValue("documents", "discord/announcement")).toEqual(TEMPLATE_DOCUMENT)
    fireEvent.click(screen.getByRole("button", { name: "Write announcement" }))
    await waitFor(() => expect(calls[0]?.body).toMatchObject({ document: firstEdit }))
  })

  it("keeps edits made to an announcement draft while the submitted snapshot saves", async () => {
    backend({ drafts: [draft(4, text("Original", "Deutsch"), { en: "222" })], sent: [] })
    const fetchDefault = globalThis.fetch
    const response = deferredResponse()
    const put = vi.fn<() => void>()
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      if (urlOf(input) === "/api/announcements/4" && init?.method === "PUT") {
        put()
        return response.promise
      }
      return fetchDefault(input, init)
    })
    const client = new QueryClient()
    const channels = { en: "222" }
    const later = { document: text("Later edit", "Deutsch"), channels }
    setAnnouncementDraft(4, { document: text("Submitted edit", "Deutsch"), channels })
    draw(<Announcements />, client)
    fireEvent.click(await screen.findByRole("button", { name: "Save" }))
    await waitFor(() => expect(put).toHaveBeenCalledOnce())
    act(() => setAnnouncementDraft(4, later))
    response.resolve(json(204, undefined))
    await waitFor(() => expect(client.isMutating()).toBe(0))
    expect(draftValue("announcements", "draft:4")).toEqual(later)
  })

  it.each([
    [{ kind: "base" } as const, "Base template"],
    [{ kind: "template", id: 3 } as const, "Weekly update"],
    [{ kind: "announcement", id: 4 } as const, "Original"],
  ])("opens a phone deep link directly in the editor for %j", async (selected, heading) => {
    phone()
    backend({
      drafts: [draft(4, text("Original", "Deutsch"), { en: "222" })],
      sent: [],
      templates: [{ id: 3, name: "Weekly update", document: TEMPLATE_DOCUMENT, changed: "2026-10-01T10:00:00Z" }],
    })
    draw(<Announcements selected={selected} onSelect={() => {}} />)
    const editor = await screen.findByRole("region", { name: "Editor" })
    expect(within(editor).getByRole("article", { name: heading })).toBeTruthy()
    expect(screen.queryByRole("searchbox")).toBeNull()
  })

  it("moves focus to the editor when a row is opened on a phone", async () => {
    phone()
    backend({ drafts: [draft(4, text("Original", "Deutsch"), { en: "222" })], sent: [] })
    draw(<Announcements />)
    fireEvent.click(await screen.findByRole("button", { name: /Original/ }))
    expect(document.activeElement).toBe(screen.getByRole("region", { name: "Editor" }))
  })

  it("disables New from template when the renderer reports an error", async () => {
    backend({ drafts: [], sent: [] })
    const fetchDefault = globalThis.fetch
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) =>
      urlOf(input) === "/api/documents/render"
        ? Promise.resolve(
            json(200, { components: 1, most: 40, problems: [{ error: true, text: "Invalid body", part: [] }] }),
          )
        : fetchDefault(input, init),
    )
    draw(<Announcements />)
    const action = await screen.findByRole("button", { name: "New from template" })
    await waitFor(() => expect(asButton(action).disabled).toBe(true))
  })

  it("shows a New from template refusal inside the phone editor", async () => {
    phone()
    backend({ drafts: [], sent: [] })
    const fetchDefault = globalThis.fetch
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) =>
      urlOf(input) === "/api/announcements" && init?.method === "POST"
        ? Promise.resolve(json(400, { message: "Template could not be copied" }))
        : fetchDefault(input, init),
    )
    draw(<Announcements selected={{ kind: "base" }} onSelect={() => {}} />)
    const editor = await screen.findByRole("region", { name: "Editor" })
    fireEvent.click(within(editor).getByRole("button", { name: "New from template" }))
    expect(await within(editor).findByText(/Template could not be copied/)).toBeTruthy()
  })

  it("clears the draft's Discord preview as soon as a sent announcement is opened", async () => {
    backend({
      drafts: [draft(4, text("Draft title", "Deutsch"), { en: "222" })],
      sent: [sent(2, text("Sent title", "Deutsch"))],
    })
    const fetchDefault = globalThis.fetch
    const renderedSent = deferredResponse()
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      if (urlOf(input) !== "/api/documents/render") return fetchDefault(input, init)
      if (typeof init?.body === "string" && init.body.includes("Sent title")) return renderedSent.promise
      return Promise.resolve(
        json(200, {
          components: 1,
          most: 40,
          problems: [],
          discord: { components: [{ type: 10, content: "Draft preview" }] },
        }),
      )
    })
    draw(<Announcements />)
    await screen.findByText("Draft preview")
    fireEvent.click(screen.getByRole("button", { name: /Sent title/ }))
    expect(screen.getByRole("article", { name: "Sent title" })).toBeTruthy()
    expect(screen.queryByText("Draft preview")).toBeNull()
    renderedSent.resolve(
      json(200, {
        components: 1,
        most: 40,
        problems: [],
        discord: { components: [{ type: 10, content: "Sent preview" }] },
      }),
    )
    expect(await screen.findByText("Sent preview")).toBeTruthy()
  })

  it("explains why compose is disabled when the template is missing", async () => {
    backend({ drafts: [], sent: [], template: undefined })
    draw(<Announcements />)

    expect(
      await screen.findByText(
        "Write announcement is unavailable because the Discord bot’s announcement document could not be loaded.",
      ),
    ).toBeTruthy()
    expect(asButton(screen.getByRole("button", { name: "Write announcement" })).disabled).toBe(true)
  })

  it("saves a draft with a channel removed and sends it to the one channel left", async () => {
    const calls = backend({ drafts: [draft(4, text("Tonight", "Tonight DE"), { de: "111", en: "222" })], sent: [] })
    draw(<Announcements />)

    fireEvent.click(await screen.findByRole("button", { name: /Tonight/ }))
    const article = await screen.findByRole("article", { name: "Tonight" })
    expect(within(article).getByText("English channel")).toBeTruthy()
    expect(within(article).getByText("Deutsch channel")).toBeTruthy()

    fireEvent.click(await within(article).findByRole("button", { name: "Deutsch channel" }))
    fireEvent.click(await screen.findByRole("option", { name: "none" }))
    expect(await within(article).findByText("Not sent in this language")).toBeTruthy()

    fireEvent.click(within(article).getByRole("button", { name: /Send to Discord/ }))
    const dialog = await screen.findByRole("alertdialog")
    expect(within(dialog).getByText(/to #announcements on Discord immediately\./)).toBeTruthy()
    fireEvent.click(within(dialog).getByRole("button", { name: "Send announcement" }))

    await waitFor(() =>
      expect(calls).toEqual([
        {
          method: "PUT",
          url: "/api/announcements/4",
          body: { document: text("Tonight", "Tonight DE"), channels: { en: "222" } },
        },
        { method: "POST", url: "/api/announcements/4/send", body: undefined },
      ]),
    )
  })

  it("shows target channels and Discord jump links on sent announcements and searches across them", async () => {
    const calls = backend({
      drafts: [],
      sent: [sent(2, text("The end opens", "The end DE"), ["de"]), sent(1, text("Maintenance", "Maintenance DE"))],
    })
    draw(<Announcements />)

    expect(await screen.findByText("1 announcement not fully posted")).toBeTruthy()
    expect(screen.getByRole("button", { name: /Maintenance/ })).toBeTruthy()
    fireEvent.change(screen.getByRole("searchbox", { name: "Search announcements and templates" }), {
      target: { value: "end de" },
    })
    expect(screen.queryByRole("button", { name: /Maintenance/ })).toBeNull()
    const templates = screen.getByRole("region", { name: "Templates" })
    expect(within(templates).getByText("No matches")).toBeTruthy()
    fireEvent.click(screen.getByRole("button", { name: /The end opens/ }))

    const article = await screen.findByRole("article", { name: "The end opens" })
    expect(within(article).getByText("Not posted in Deutsch")).toBeTruthy()
    expect(within(article).getByText("Posted in English")).toBeTruthy()
    const targets = within(article).getByRole("region", { name: "Target channels" })
    expect(await within(targets).findByText("#announcements")).toBeTruthy()
    expect(within(targets).getByText("#announcements-de")).toBeTruthy()
    const jumpLink = within(targets).getByRole("link", { name: "Open in Discord (English)" })
    expect(jumpLink.getAttribute("href")).toBe("https://discord.com/channels/999999/222/msg-en")

    expect(within(article).getByRole("button", { name: /Edit posted announcement/ })).toBeTruthy()
    fireEvent.click(asButton(within(article).getByRole("button", { name: /Post in Deutsch/ })))

    await waitFor(() => expect(calls).toEqual([{ method: "POST", url: "/api/announcements/2/send", body: undefined }]))
  })

  it("lists templates alongside drafts and sent and edits saved templates via PUT", async () => {
    const calls = backend({
      drafts: [],
      sent: [],
      templates: [{ id: 3, name: "Weekly update", document: TEMPLATE_DOCUMENT, changed: "2026-10-01T10:00:00Z" }],
    })
    draw(<Announcements />)

    const templateButton = await screen.findByRole("button", { name: /Weekly update/ })
    fireEvent.click(templateButton)
    const article = await screen.findByRole("article", { name: "Weekly update" })
    const nameInput = within(article).getByLabelText("Template name")
    fireEvent.change(nameInput, { target: { value: "Friday update" } })
    fireEvent.click(within(article).getByRole("button", { name: "Save" }))

    await waitFor(() =>
      expect(calls).toEqual([
        {
          method: "PUT",
          url: "/api/announcement-templates/3",
          body: { name: "Friday update", document: TEMPLATE_DOCUMENT },
        },
      ]),
    )
  })

  it("auto-selects the first announcement on desktop and docks the live preview beside the editor", async () => {
    const onSelect = vi.fn<(next: AnnouncementSelection | undefined, replace?: boolean) => void>()
    backend({ drafts: [draft(4, text("Tonight", "Tonight DE"), { de: "111", en: "222" })], sent: [] })
    draw(<Announcements selected={undefined} onSelect={onSelect} />)

    await screen.findByRole("article", { name: "Tonight" })
    expect(document.querySelector("[data-slot=announcements-preview-pane]")).not.toBeNull()
    const compose = screen.getByRole("button", { name: "Write announcement" })
    expect(compose.getAttribute("data-variant")).toBe("default")
    await waitFor(() => expect(onSelect).toHaveBeenCalledWith({ kind: "announcement", id: 4 }, true))
  })

  it("keeps a newly created draft selected on desktop while the list refetch is still pending", async () => {
    const existing = draft(4, text("Existing", "Bestehend"), { en: "222" })
    const created = draft(9, text("Fresh draft", "Neuer Entwurf"), { en: "222" })
    backend({ drafts: [existing], sent: [] })
    const baseFetch = globalThis.fetch
    let getCount = 0
    let resolveRefetch: ((res: Response) => void) | undefined
    vi.stubGlobal(
      "fetch",
      vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
        const url = urlOf(input)
        const method = init?.method ?? "GET"
        if (url === "/api/announcements" && method === "GET") {
          getCount += 1
          if (getCount === 1) return baseFetch(input, init)
          return new Promise<Response>((resolve) => {
            resolveRefetch = resolve
          })
        }
        return baseFetch(input, init)
      }),
    )

    const seenSelections: Array<AnnouncementSelection | undefined> = []
    function Controlled() {
      const [selected, setSelected] = useState<AnnouncementSelection | undefined>()
      return (
        <Announcements
          selected={selected}
          onSelect={(next) => {
            seenSelections.push(next)
            setSelected(next)
          }}
        />
      )
    }

    draw(<Controlled />)
    await screen.findByRole("article", { name: "Existing" })
    await waitFor(() => expect(seenSelections).toEqual([{ kind: "announcement", id: 4 }]))

    fireEvent.click(screen.getByRole("button", { name: "Write announcement" }))
    await waitFor(() => expect(resolveRefetch).toBeDefined())
    await waitFor(() =>
      expect(seenSelections).toEqual([
        { kind: "announcement", id: 4 },
        { kind: "announcement", id: 9 },
      ]),
    )

    resolveRefetch?.(
      json(200, {
        drafts: [existing, created],
        sent: [],
        templates: [],
        languages: ["en", "de"],
        defaultChannels: { en: "222", de: "111" },
        guildId: "999999",
        template: TEMPLATE,
        globals: {},
      }),
    )

    await screen.findByRole("article", { name: "Fresh draft" })
    expect(seenSelections).toEqual([
      { kind: "announcement", id: 4 },
      { kind: "announcement", id: 9 },
    ])
  })

  it("validates past timestamps, shows timezone and Cancel, and renders server errors inside ScheduleDialog", async () => {
    const calls = backend({ drafts: [draft(4, text("Tonight", "Tonight DE"), { en: "222" })], sent: [] })
    const baseFetch = globalThis.fetch
    vi.stubGlobal(
      "fetch",
      vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
        const url = urlOf(input)
        if (/^\/api\/announcements\/\d+\/schedule$/.test(url)) {
          return json(400, { error: "The scheduled time must be in the future." })
        }
        return baseFetch(input, init)
      }),
    )
    draw(<Announcements />)

    fireEvent.click(await screen.findByRole("button", { name: /Tonight/ }))
    const article = await screen.findByRole("article", { name: "Tonight" })
    fireEvent.click(within(article).getByRole("button", { name: "Schedule" }))

    const dialog = await screen.findByRole("dialog", { name: "Schedule announcement" })
    expect(within(dialog).getByRole("button", { name: "Cancel" })).toBeTruthy()
    expect(within(dialog).getByText(Intl.DateTimeFormat().resolvedOptions().timeZone)).toBeTruthy()

    const input = within(dialog).getByLabelText("Schedule")
    fireEvent.change(input, { target: { value: "2020-01-01T10:00" } })
    expect(within(dialog).getByRole("alert").textContent).toContain("Choose a future date.")
    expect(asButton(within(dialog).getByRole("button", { name: "Schedule" })).disabled).toBe(true)

    fireEvent.change(input, { target: { value: "2030-01-01T10:00" } })
    expect(asButton(within(dialog).getByRole("button", { name: "Schedule" })).disabled).toBe(false)
    fireEvent.click(within(dialog).getByRole("button", { name: "Schedule" }))

    expect(await within(dialog).findByText(/The scheduled time must be in the future\./)).toBeTruthy()
    expect(calls).toEqual([])
  })

  it("locks editing on a scheduled draft until its schedule is cancelled", async () => {
    const scheduledDraft: AnnouncementView = {
      ...draft(7, text("Planned", "Geplant"), { en: "222" }),
      scheduledAt: "2030-01-01T10:00:00Z",
    }
    const calls = backend({ drafts: [scheduledDraft], sent: [] })
    draw(<Announcements />)

    fireEvent.click(await screen.findByRole("button", { name: /Planned/ }))
    const article = await screen.findByRole("article", { name: "Planned" })
    expect(within(article).getByText("Cancel the schedule before editing this draft.")).toBeTruthy()
    expect(asButton(await within(article).findByRole("button", { name: "English channel" })).disabled).toBe(true)
    expect(within(article).queryByRole("button", { name: "Save" })).toBeNull()

    fireEvent.click(within(article).getByRole("button", { name: "Reschedule" }))
    const dialog = await screen.findByRole("dialog", { name: "Schedule announcement" })
    fireEvent.click(within(dialog).getByRole("button", { name: "Cancel schedule" }))

    await waitFor(() => expect(calls).toEqual([{ method: "PUT", url: "/api/announcements/7/schedule", body: {} }]))
  })

  it("resets unsaved local draft edits when the announcement transitions to scheduled externally", async () => {
    const initial = draft(8, text("Original", "Original DE"), { de: "111", en: "222" })
    backend({ drafts: [initial], sent: [] })
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
    const renderItem = (announcement: AnnouncementView) => (
      <QueryClientProvider client={queryClient}>
        <TooltipProvider>
          <AnnouncementItem
            announcement={announcement}
            template={TEMPLATE}
            globals={{}}
            languages={["en", "de"]}
            language="en"
            onLanguage={() => {}}
            heading="Original"
            onBack={() => {}}
            onOpened={() => {}}
          />
        </TooltipProvider>
      </QueryClientProvider>
    )
    const { rerender } = render(renderItem(initial))

    const article = screen.getByRole("article", { name: "Original" })
    fireEvent.click(await within(article).findByRole("button", { name: "Deutsch channel" }))
    fireEvent.click(await screen.findByRole("option", { name: "none" }))
    expect(await within(article).findByText("Not sent in this language")).toBeTruthy()

    const scheduledDoc = text("Scheduled copy", "Geplant DE")
    rerender(
      renderItem({
        ...draft(8, scheduledDoc, { de: "111", en: "222" }),
        scheduledAt: "2030-01-01T10:00:00Z",
      }),
    )

    await waitFor(() => expect(within(article).queryByText("Not sent in this language")).toBeNull())
    fireEvent.click(within(article).getByRole("button", { name: /Send to Discord/ }))
    const dialog = await screen.findByRole("alertdialog")
    expect(within(dialog).getByText(/#announcements-de, #announcements/)).toBeTruthy()
  })
})

describe("announcement edits that meet other changes", () => {
  it("offers the saved version or the own one when a save meets a newer revision", async () => {
    const calls = backend({ drafts: [draft(4, text("Saved title", "Saved DE"), { en: "222" })], sent: [] })
    const fetchDefault = globalThis.fetch
    let refuse = true
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      if (urlOf(input) === "/api/announcements/4" && init?.method === "PUT" && refuse) {
        refuse = false
        return Promise.resolve(json(409, { message: "This item changed. Reload it before making changes." }))
      }
      return fetchDefault(input, init)
    })
    setAnnouncementDraft(4, {
      document: text("My title", "Saved DE"),
      channels: { en: "222" },
      revision: "2026-10-31T10:00:00Z",
    })
    draw(<Announcements />)
    fireEvent.click(await screen.findByRole("button", { name: "Save" }))

    const conflict = await screen.findByRole("alert", { name: "Someone else changed this announcement" })
    expect(within(conflict).getByText("Saved version: Saved title")).toBeTruthy()
    expect(within(conflict).getByText("Your version: My title")).toBeTruthy()
    expect(within(conflict).getByText("Texts differ in English.")).toBeTruthy()
    expect(screen.queryByText(/This item changed/)).toBeNull()

    fireEvent.click(within(conflict).getByRole("button", { name: "Keep mine" }))
    await waitFor(() => expect(screen.queryByRole("alert", { name: /Someone else changed/ })).toBeNull())
    await waitFor(() => expect(draftValue("announcements", "draft:4")).toBeUndefined())
    expect(calls.filter((call) => call.method === "PUT").map((call) => call.url)).toEqual(["/api/announcements/4"])
  })

  it("clears the browser draft once a save without a conflict is written", async () => {
    backend({ drafts: [draft(4, text("Saved title", "Saved DE"), { en: "222" })], sent: [] })
    setAnnouncementDraft(4, { document: text("My title", "Saved DE"), channels: { en: "222" } })
    draw(<Announcements />)
    fireEvent.click(await screen.findByRole("button", { name: "Save" }))
    await waitFor(() => expect(draftValue("announcements", "draft:4")).toBeUndefined())
  })

  it("drops the own edits for the saved version, and the list and heading follow", async () => {
    backend({ drafts: [draft(4, text("Saved title", "Saved DE"), { en: "222" })], sent: [] })
    const fetchDefault = globalThis.fetch
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) =>
      urlOf(input) === "/api/announcements/4" && init?.method === "PUT"
        ? Promise.resolve(json(409, { message: "This item changed." }))
        : fetchDefault(input, init),
    )
    setAnnouncementDraft(4, { document: text("My title", "Saved DE"), channels: { en: "222" } })
    draw(<Announcements />)
    expect(await screen.findByRole("article", { name: "My title" })).toBeTruthy()
    fireEvent.click(screen.getByRole("button", { name: "Save" }))
    const conflict = await screen.findByRole("alert", { name: "Someone else changed this announcement" })

    fireEvent.click(within(conflict).getByRole("button", { name: "Reload saved version" }))
    expect(await screen.findByRole("article", { name: "Saved title" })).toBeTruthy()
    expect(screen.getByRole("button", { name: /Saved title/ })).toBeTruthy()
    expect(draftValue("announcements", "draft:4")).toBeUndefined()
  })

  it("shows a live edit that still waits for the bot after a reload and holds back a second one", async () => {
    const waiting = sent(2, text("Maintenance", "Maintenance DE"))
    waiting.targets = waiting.targets.map((target) => ({ ...target, editing: target.language === "de" }))
    backend({ drafts: [], sent: [waiting] })
    draw(<Announcements />)

    const article = await screen.findByRole("article", { name: "Maintenance" })
    expect(within(article).getByRole("status").textContent).toBe("Updating on Discord in Deutsch …")
    expect(
      within(article).getByText("Updating on Discord in Deutsch …", { selector: "[data-slot=status-badge] *" }),
    ).toBeTruthy()
    expect(asButton(within(article).getByRole("button", { name: /Edit posted announcement/ })).disabled).toBe(true)
  })

  it("asks before a live edit and names each language and channel it changes", async () => {
    const calls = backend({ drafts: [], sent: [sent(2, text("Maintenance", "Maintenance DE"))] })
    draw(<Announcements />)
    const article = await screen.findByRole("article", { name: "Maintenance" })
    fireEvent.click(within(article).getByRole("button", { name: /Edit posted announcement/ }))
    act(() =>
      setDraftValue("announcements", "sent:2", {
        document: text("Maintenance tonight", "Maintenance DE"),
        revision: "r",
      }),
    )
    fireEvent.click(await within(article).findByRole("button", { name: "Update on Discord" }))

    const ask = await screen.findByRole("alertdialog", { name: "Update this announcement on Discord?" })
    await waitFor(() =>
      expect(within(ask).getByText(/Deutsch in #announcements-de, English in #announcements/)).toBeTruthy(),
    )
    expect(calls).toEqual([])
  })
})

describe("the announcement list", () => {
  it("keeps titles in English while German is edited and tells a fresh draft from the base template", async () => {
    backend({
      drafts: [draft(4, text("Tonight", "Tonight DE"), { en: "222" }), draft(5, TEMPLATE_DOCUMENT, { en: "222" })],
      sent: [],
    })
    draw(<Announcements initialLanguage="de" />)

    const drafts = await screen.findByRole("region", { name: "Drafts" })
    expect(within(drafts).getByRole("button", { name: /Tonight/ })).toBeTruthy()
    expect(within(drafts).queryByRole("button", { name: /Tonight DE/ })).toBeNull()
    expect(within(drafts).getByRole("button", { name: /Untitled announcement/ })).toBeTruthy()
    const templates = screen.getByRole("region", { name: "Templates" })
    expect(within(templates).getByRole("button", { name: /Base template/ })).toBeTruthy()
    expect(within(templates).getByText("Every new announcement starts from it")).toBeTruthy()
  })
})

describe("titleOf and matches", () => {
  it("take the first line without its marks and search every language", () => {
    expect(titleOf(text("**Tonight**", "Tonight DE"), "de")).toBe("Tonight DE")
    expect(titleOf(text("**Tonight**", "Tonight DE"), "en")).toBe("Tonight")
    expect(titleOf({ parts: [] }, "en")).toBe("")
    expect(matches(text("Tonight", "Tonight DE"), "NIGHT D")).toBe(true)
    expect(matches(text("Tonight", "Tonight DE"), "tomorrow")).toBe(false)
    expect(matches(text("Tonight", "Tonight DE"), " ")).toBe(true)
  })
})

describe("same", () => {
  it("ignores the order of keys but not of list entries", () => {
    expect(same({ en: "a", de: "b" }, { de: "b", en: "a" })).toBe(true)
    expect(same({ parts: [{ text: { en: "a", de: "b" } }] }, { parts: [{ text: { de: "b", en: "a" } }] })).toBe(true)
    expect(same(["a", "b"], ["b", "a"])).toBe(false)
    expect(same({ en: "a" }, { en: "a", de: "b" })).toBe(false)
  })
})
