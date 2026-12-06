import { QueryClient } from "@tanstack/react-query"
import { act, cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react"
import { toast } from "sonner"
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

import type { AnnouncementView } from "@/lib/api"
import { setAnnouncementDraft, setSentAnnouncementDraft } from "@/lib/announcement-drafts"
import { activeDraftScope } from "@/lib/draft-scope"
import { draftValue, resetDrafts, setDraftValue } from "@/lib/drafts"
import { dateTime } from "@/lib/format"
import { urlOf, wideScreen } from "@/lib/query-fixtures"
import { asButton } from "@/lib/test-elements"
import { backend, deferredResponse, draft, draw, json, sent, text } from "@/lib/announcement-fixtures"
import { Announcements } from "@/components/steward/announcements"

beforeEach(() => wideScreen())

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  resetDrafts()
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

  it("retries only PUT when keeping own edits after a sent announcement save conflict", async () => {
    const calls = backend({ drafts: [], sent: [sent(5, text("Posted", "Gepostet"))] })
    const fetchDefault = globalThis.fetch
    let refuse = true
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      if (urlOf(input) === "/api/announcements/5" && init?.method === "PUT" && refuse) {
        refuse = false
        return Promise.resolve(json(409, { message: "This item changed. Reload it before making changes." }))
      }
      return fetchDefault(input, init)
    })
    setSentAnnouncementDraft(5, { document: text("Posted fix", "Gepostet"), revision: "2026-09-01T10:00:00Z" })
    draw(<Announcements />)

    fireEvent.click(await screen.findByRole("button", { name: /Posted/ }))
    const article = await screen.findByRole("article", { name: /Posted/ })
    fireEvent.click(await within(article).findByRole("button", { name: "Save" }))
    const conflict = await screen.findByRole("alert", { name: "Someone else changed this announcement" })
    fireEvent.click(within(conflict).getByRole("button", { name: "Keep mine" }))

    await waitFor(() => expect(screen.queryByRole("alert", { name: /Someone else changed/ })).toBeNull())
    await waitFor(() => expect(draftValue("announcements", "sent:5")).toBeUndefined())
    expect(calls.filter((call) => call.method === "PUT" && call.url === "/api/announcements/5")).toHaveLength(1)
    expect(calls.filter((call) => call.url.endsWith("/edit"))).toEqual([])
  })

  it("preserves restoring the original text while a sent announcement save is still in flight", async () => {
    backend({ drafts: [], sent: [sent(5, text("Posted", "Gepostet"))] })
    const fetchDefault = globalThis.fetch
    const response = deferredResponse()
    const put = vi.fn<() => void>()
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      if (urlOf(input) === "/api/announcements/5" && init?.method === "PUT") {
        put()
        return response.promise
      }
      return fetchDefault(input, init)
    })
    const client = new QueryClient()
    setSentAnnouncementDraft(5, { document: text("Posted fix", "Gepostet"), revision: "2026-10-01T10:00:00Z" })
    draw(<Announcements />, client)

    fireEvent.click(await screen.findByRole("button", { name: /Posted/ }))
    const article = await screen.findByRole("article", { name: /Posted/ })
    fireEvent.click(await within(article).findByRole("button", { name: "Save" }))
    await waitFor(() => expect(put).toHaveBeenCalledOnce())
    fireEvent.click(within(article).getAllByRole("button", { name: "Source" })[0])
    fireEvent.change(within(article).getByDisplayValue("Posted fix"), { target: { value: "Posted" } })
    response.resolve(json(204, undefined))

    await waitFor(() => expect(client.isMutating()).toBe(0))
    expect(draftValue("announcements", "sent:5")).toMatchObject({ document: text("Posted", "Gepostet") })
  })

  it("allows testing an approved frozen payload even when live document rendering fails", async () => {
    const scheduledDraft: AnnouncementView = {
      ...draft(7, text("Planned", "Geplant"), { en: "222" }),
      scheduledAt: "2030-01-01T10:00:00Z",
      frozenPreviews: { en: { content: "Approved words" } },
      sourceChanged: false,
    }
    const calls = backend({ drafts: [scheduledDraft], sent: [] })
    const fetchDefault = globalThis.fetch
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) =>
      urlOf(input) === "/api/documents/render"
        ? Promise.resolve(json(422, { message: "Broken block" }))
        : fetchDefault(input, init),
    )
    draw(<Announcements />)

    fireEvent.click(await screen.findByRole("button", { name: /Planned/ }))
    const tester = await screen.findByRole("button", { name: "Send to me in Discord" })
    expect(asButton(tester).disabled).toBe(false)
    fireEvent.click(tester)
    await waitFor(() =>
      expect(calls).toContainEqual({ method: "POST", url: "/api/announcements/7/test", body: { language: "en" } }),
    )
  })

  it("duplicates a scheduled draft with its unsaved document edits and approved server channels", async () => {
    const scheduledDraft: AnnouncementView = {
      ...draft(7, text("Planned", "Geplant"), { en: "222" }),
      scheduledAt: "2030-01-01T10:00:00Z",
    }
    const calls = backend({ drafts: [scheduledDraft], sent: [] })
    setAnnouncementDraft(7, {
      document: text("Planned copy", "Geplant"),
      channels: { de: "111" },
      revision: "2026-11-01T10:00:00Z",
    })
    draw(<Announcements />)

    fireEvent.click(await screen.findByRole("button", { name: /Planned/ }))
    const article = await screen.findByRole("article", { name: /Planned/ })
    fireEvent.click(within(article).getByRole("button", { name: "Duplicate" }))

    await waitFor(() =>
      expect(calls).toContainEqual({
        method: "POST",
        url: "/api/announcements",
        body: { document: text("Planned copy", "Geplant"), channels: { en: "222" } },
      }),
    )
  })

  it("shows a live edit that still waits for the bot, allows draft saving and opens explicit acknowledgement for Update on Discord", async () => {
    const waiting = sent(2, text("Maintenance", "Maintenance DE"))
    waiting.targets = waiting.targets.map((target) =>
      target.language === "de"
        ? {
            ...target,
            editing: true,
            unresolvedEditId: 7,
            unresolvedEditState: "PENDING",
            unresolvedEditRevision: 11,
          }
        : target,
    )
    const calls = backend({ drafts: [], sent: [waiting] })
    draw(<Announcements />)

    const article = await screen.findByRole("article", { name: "Maintenance" })
    expect(within(article).getByRole("status").textContent).toBe("Updating on Discord in Deutsch")
    expect(
      within(article).getByText("Updating on Discord in Deutsch", { selector: "[data-slot=status-badge] *" }),
    ).toBeTruthy()
    const editButton = asButton(within(article).getByRole("button", { name: /Edit posted announcement/ }))
    expect(editButton.disabled).toBe(false)
    fireEvent.click(editButton)
    act(() =>
      setSentAnnouncementDraft(2, {
        document: text("Maintenance draft", "Maintenance DE"),
        revision: waiting.changed,
      }),
    )
    expect(asButton(await within(article).findByRole("button", { name: "Update on Discord" })).disabled).toBe(false)
    expect(asButton(within(article).getByRole("button", { name: "Save" })).disabled).toBe(false)

    // Ctrl+S saves the draft even while a Discord update is in flight, without opening live edit confirmation.
    act(() => activeDraftScope()?.save())
    await waitFor(() =>
      expect(calls).toContainEqual({
        method: "PUT",
        url: "/api/announcements/2",
        body: { document: text("Maintenance draft", "Maintenance DE"), channels: { de: "111", en: "222" } },
      }),
    )
    expect(screen.queryByRole("dialog")).toBeNull()
  })

  it("allows editing and saving a draft on a sent announcement without posted Discord message ids", async () => {
    const unposted = sent(3, text("Partial", "Partial DE"), ["de", "en"])
    const calls = backend({ drafts: [], sent: [unposted] })
    draw(<Announcements />)

    const article = await screen.findByRole("article", { name: "Partial" })
    const editButton = asButton(within(article).getByRole("button", { name: /Edit posted announcement/ }))
    expect(editButton.disabled).toBe(false)
    fireEvent.click(editButton)
    act(() =>
      setSentAnnouncementDraft(3, {
        document: text("Partial fix", "Partial DE"),
        revision: unposted.changed,
      }),
    )
    expect(asButton(await within(article).findByRole("button", { name: "Update on Discord" })).disabled).toBe(true)
    fireEvent.click(within(article).getByRole("button", { name: "Save" }))
    await waitFor(() =>
      expect(calls).toContainEqual({
        method: "PUT",
        url: "/api/announcements/3",
        body: { document: text("Partial fix", "Partial DE"), channels: { de: "111", en: "222" } },
      }),
    )
  })

  it("keeps Reschedule and Send to Discord enabled on a scheduled draft even when live validation reports a problem", async () => {
    const scheduledDraft: AnnouncementView = {
      ...draft(7, text("Planned", "Geplant"), { en: "222" }),
      scheduledAt: "2030-01-01T10:00:00Z",
      frozenPreviews: { en: { content: "Approved words" } },
      sourceChanged: false,
    }
    backend({ drafts: [scheduledDraft], sent: [] })
    const fetchDefault = globalThis.fetch
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) =>
      urlOf(input) === "/api/documents/render"
        ? Promise.resolve(
            json(200, { components: 1, most: 40, problems: [{ error: true, text: "Broken block", part: [] }] }),
          )
        : fetchDefault(input, init),
    )
    draw(<Announcements />)

    const article = await screen.findByRole("article", { name: "Planned" })
    await within(article).findByRole("button", { name: "Broken block" })
    expect(asButton(within(article).getByRole("button", { name: "Reschedule" })).disabled).toBe(false)
    expect(asButton(within(article).getByRole("button", { name: "Send to Discord" })).disabled).toBe(false)
  })

  it("lets admins preview and test a saved differing draft or switch to the approved frozen payload", async () => {
    const savedDoc = text("Saved draft words", "Saved DE")
    const scheduledDraft: AnnouncementView = {
      ...draft(7, savedDoc, { en: "222" }),
      scheduledAt: "2030-01-01T10:00:00Z",
      frozenPreviews: { en: { components: [{ type: 10, content: "Approved words" }] } },
      sourceChanged: true,
    }
    const calls = backend({ drafts: [scheduledDraft], sent: [] })
    const fetchDefault = globalThis.fetch
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      if (urlOf(input) === "/api/documents/render") {
        return Promise.resolve(
          json(200, {
            components: 1,
            most: 40,
            problems: [],
            discord: { components: [{ type: 10, content: "Live draft preview" }] },
          }),
        )
      }
      return fetchDefault(input, init)
    })
    draw(<Announcements />)

    await screen.findByText("Live draft preview")
    const tester = await screen.findByRole("button", { name: "Send to me in Discord" })
    fireEvent.click(tester)
    await waitFor(() =>
      expect(calls).toContainEqual({
        method: "POST",
        url: "/api/announcements/7/test",
        body: { language: "en", document: savedDoc, revision: scheduledDraft.changed },
      }),
    )

    fireEvent.click(screen.getByRole("radio", { name: "Approved" }))
    await screen.findByText("Approved words")
    fireEvent.click(screen.getByRole("button", { name: "Send to me in Discord" }))
    await waitFor(() =>
      expect(calls).toContainEqual({ method: "POST", url: "/api/announcements/7/test", body: { language: "en" } }),
    )
  })

  it("updates the stored draft revision after cancelSchedule so the next Save sends the fresh If-Match", async () => {
    const scheduledDraft: AnnouncementView = {
      ...draft(7, text("Planned", "Geplant"), { en: "222" }),
      scheduledAt: "2030-01-01T10:00:00Z",
    }
    backend({ drafts: [scheduledDraft], sent: [] })
    const fetchDefault = globalThis.fetch
    const putHeaders: string[] = []
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      const url = urlOf(input)
      if (url === "/api/announcements/7/schedule" && init?.method === "PUT") {
        return Promise.resolve(new Response(null, { status: 204, headers: { ETag: '"2026-11-01T10:05:00Z"' } }))
      }
      if (url === "/api/announcements/7" && init?.method === "PUT") {
        putHeaders.push(new Headers(init.headers).get("If-Match") ?? "")
        return Promise.resolve(new Response(null, { status: 204, headers: { ETag: '"2026-11-01T10:06:00Z"' } }))
      }
      return fetchDefault(input, init)
    })
    setAnnouncementDraft(7, {
      document: text("Unsaved edit", "Geplant"),
      channels: { en: "222" },
      revision: scheduledDraft.changed,
    })
    draw(<Announcements />)

    const article = await screen.findByRole("article", { name: "Unsaved edit" })
    fireEvent.click(within(article).getByRole("button", { name: "Cancel schedule" }))
    await waitFor(() =>
      expect(draftValue("announcements", "draft:7")).toMatchObject({ revision: "2026-11-01T10:05:00Z" }),
    )

    fireEvent.click(within(article).getByRole("button", { name: "Save" }))
    await waitFor(() => expect(putHeaders).toEqual(["2026-11-01T10:05:00Z"]))
  })

  it("updates the stored draft revision after rescheduling so the next Save sends the fresh If-Match", async () => {
    const scheduledDraft: AnnouncementView = {
      ...draft(7, text("Planned", "Geplant"), { en: "222" }),
      scheduledAt: "2030-01-01T10:00:00Z",
    }
    backend({ drafts: [scheduledDraft], sent: [] })
    const fetchDefault = globalThis.fetch
    const putHeaders: string[] = []
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      const url = urlOf(input)
      if (url === "/api/announcements/7/schedule" && init?.method === "PUT") {
        return Promise.resolve(new Response(null, { status: 204, headers: { ETag: '"2026-11-01T10:08:00Z"' } }))
      }
      if (url === "/api/announcements/7" && init?.method === "PUT") {
        putHeaders.push(new Headers(init.headers).get("If-Match") ?? "")
        return Promise.resolve(new Response(null, { status: 204, headers: { ETag: '"2026-11-01T10:09:00Z"' } }))
      }
      return fetchDefault(input, init)
    })
    setAnnouncementDraft(7, {
      document: text("Unsaved reschedule edit", "Geplant"),
      channels: { en: "222" },
      revision: scheduledDraft.changed,
    })
    draw(<Announcements />)

    const article = await screen.findByRole("article", { name: "Unsaved reschedule edit" })
    fireEvent.click(within(article).getByRole("button", { name: "Reschedule" }))
    const dialog = await screen.findByRole("dialog", { name: "Schedule announcement" })
    fireEvent.change(within(dialog).getByLabelText("Schedule"), { target: { value: "2031-02-03T12:00" } })
    fireEvent.click(within(dialog).getByRole("button", { name: "Schedule" }))
    await waitFor(() =>
      expect(draftValue("announcements", "draft:7")).toMatchObject({ revision: "2026-11-01T10:08:00Z" }),
    )

    fireEvent.click(within(article).getByRole("button", { name: "Save" }))
    await waitFor(() => expect(putHeaders).toEqual(["2026-11-01T10:08:00Z"]))
  })

  it("reports approved revisions without a stale-edit warning when only another language changes in flight", async () => {
    const scheduledDraft: AnnouncementView = {
      ...draft(7, text("Planned", "Geplant"), { en: "222", de: "111" }),
      scheduledAt: "2030-01-01T10:00:00Z",
      frozenPreviews: { en: { content: "Approved words" }, de: { content: "Freigegeben" } },
      sourceChanged: false,
    }
    backend({ drafts: [scheduledDraft], sent: [] })
    const fetchDefault = globalThis.fetch
    const command = deferredResponse()
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      if (urlOf(input) === "/api/commands/bot:6") return command.promise
      return fetchDefault(input, init)
    })
    const success = vi.spyOn(toast, "success").mockImplementation(() => "")
    draw(<Announcements />)

    const tester = await screen.findByRole("button", { name: "Send to me in Discord" })
    fireEvent.click(tester)
    act(() =>
      setAnnouncementDraft(7, {
        document: text("Planned", "Planned DE updated"),
        channels: { en: "222", de: "111" },
        revision: scheduledDraft.changed,
      }),
    )
    command.resolve(json(200, { id: "bot:6", status: "DONE", answer: { language: "en", approval: 42 } }))

    await waitFor(() => expect(success).toHaveBeenCalledWith("Sent approved revision 42 to you on Discord."))
    success.mockRestore()
  })

  it("reports the tested revision on completion, notes a same-language edit made in flight, and binds the next test to the current preview", async () => {
    const firstDoc = text("First words", "Erste Worte")
    const editedDoc = text("Second words", "Erste Worte")
    const item = draft(4, firstDoc, { en: "222", de: "111" })
    const calls = backend({ drafts: [item], sent: [] })
    const fetchDefault = globalThis.fetch
    const firstCommand = deferredResponse()
    let commandCalls = 0
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      const url = urlOf(input)
      if (url === "/api/commands/bot:6") {
        commandCalls += 1
        if (commandCalls === 1) return firstCommand.promise
        return Promise.resolve(json(200, { id: "bot:6", status: "DONE", answer: { language: "en" } }))
      }
      return fetchDefault(input, init)
    })
    const success = vi.spyOn(toast, "success").mockImplementation(() => "")
    draw(<Announcements />)

    const tester = await screen.findByRole("button", { name: "Send to me in Discord" })
    await waitFor(() => expect(asButton(tester).disabled).toBe(false))
    fireEvent.click(tester)
    await waitFor(() => expect(calls).toHaveLength(1))

    // Edit English while the English test is in flight.
    act(() =>
      setAnnouncementDraft(4, { document: editedDoc, channels: { en: "222", de: "111" }, revision: item.changed }),
    )
    firstCommand.resolve(json(200, { id: "bot:6", status: "DONE", answer: { language: "en", revision: item.changed } }))

    await waitFor(() =>
      expect(success).toHaveBeenCalledWith(`Sent saved draft from ${dateTime(item.changed)} to you on Discord.`, {
        description: "You edited English after this test started. Send again to test the current preview.",
      }),
    )

    // Next click tests the current preview (editedDoc, unsaved).
    await waitFor(() => expect(asButton(tester).disabled).toBe(false))
    fireEvent.click(tester)
    await waitFor(() =>
      expect(calls).toContainEqual({
        method: "POST",
        url: "/api/announcements/4/test",
        body: { language: "en", document: editedDoc },
      }),
    )
    success.mockRestore()
  })

  it("asks before a live edit and names each language, channel and message id it changes", async () => {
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

    const ask = await screen.findByRole("dialog", { name: "Update this announcement on Discord?" })
    await waitFor(() => {
      expect(within(ask).getByText("Deutsch in #announcements-de, message msg-de")).toBeTruthy()
      expect(within(ask).getByText("English in #announcements, message msg-en")).toBeTruthy()
    })
    expect(calls).toEqual([])
  })

  it("does not report a same-language edit when switching to another announcement while a private test runs", async () => {
    const first = draft(4, text("First draft", "Erster Entwurf"), { en: "222" })
    const second = draft(8, text("Different announcement", "Anderer Entwurf"), { en: "222" })
    backend({ drafts: [first, second], sent: [] })
    const fetchDefault = globalThis.fetch
    const command = deferredResponse()
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      if (urlOf(input) === "/api/commands/bot:6") return command.promise
      return fetchDefault(input, init)
    })
    const success = vi.spyOn(toast, "success").mockImplementation(() => "")
    draw(<Announcements />)

    const tester = await screen.findByRole("button", { name: "Send to me in Discord" })
    await waitFor(() => expect(asButton(tester).disabled).toBe(false))
    fireEvent.click(tester)

    // Switch to another announcement before the test finishes.
    fireEvent.click(screen.getByRole("button", { name: /Different announcement/ }))
    await screen.findByRole("article", { name: "Different announcement" })

    command.resolve(json(200, { id: "bot:6", status: "DONE", answer: { language: "en", revision: first.changed } }))

    await waitFor(() =>
      expect(success).toHaveBeenCalledWith(`Sent saved draft from ${dateTime(first.changed)} to you on Discord.`),
    )
    success.mockRestore()
  })

  it("locks a sending language, keeps open language channels editable, and cancels queued sends", async () => {
    const partial: AnnouncementView = {
      ...draft(4, text("Launch", "Start"), { en: "222", de: "111" }),
      targets: [
        {
          language: "en",
          channel: "222",
          delivery: "SENDING",
          editing: false,
          lock: "QUEUED",
          postId: 11,
          readbackRequested: false,
        },
        { language: "de", channel: "111", delivery: "UNSENT", editing: false, readbackRequested: false },
      ],
    }
    const calls = backend({ drafts: [partial], sent: [] })
    const success = vi.spyOn(toast, "success").mockImplementation(() => "")
    draw(<Announcements />)

    const article = await screen.findByRole("article", { name: "Launch" })
    expect(within(article).getByText("Waiting for the Discord bot.")).toBeTruthy()
    expect(asButton(await within(article).findByRole("button", { name: "English channel" })).disabled).toBe(true)
    const deChannel = asButton(within(article).getByRole("button", { name: "Deutsch channel" }))
    expect(deChannel.disabled).toBe(false)

    // Edit the open language channel and save while English stays locked.
    fireEvent.click(deChannel)
    fireEvent.click(await screen.findByRole("option", { name: "none" }))
    fireEvent.click(within(article).getByRole("button", { name: "Save" }))
    await waitFor(() =>
      expect(calls).toContainEqual({
        method: "PUT",
        url: "/api/announcements/4",
        body: { document: text("Launch", "Start"), channels: { en: "222" } },
      }),
    )

    // Cancel the queued English send.
    fireEvent.click(within(article).getByRole("button", { name: "Cancel sending" }))
    const dialog = await screen.findByRole("alertdialog", { name: "Cancel sending?" })
    expect(within(dialog).getByRole("button", { name: "Keep waiting" })).toBeTruthy()
    fireEvent.click(within(dialog).getByRole("button", { name: "Cancel sending" }))
    await waitFor(() =>
      expect(calls).toContainEqual({
        method: "POST",
        url: "/api/announcements/4/cancel",
        body: { languages: ["en"] },
      }),
    )
    await waitFor(() => expect(success).toHaveBeenCalledWith("Sending cancelled"))
    success.mockRestore()
  })

  it("shows Sending paused and the channel blocker message when delivery is blocked", async () => {
    const blocked: AnnouncementView = {
      ...draft(4, text("Paused", "Pausiert"), { en: "222" }),
      targets: [
        {
          language: "en",
          channel: "222",
          delivery: "SENDING",
          editing: false,
          lock: "BLOCKED",
          lastError: "MISSING_PERMISSIONS",
          reasonChannel: "222",
          postId: 12,
          readbackRequested: false,
        },
      ],
    }
    backend({ drafts: [blocked], sent: [] })
    draw(<Announcements />)

    const article = await screen.findByRole("article", { name: "Paused" })
    expect(
      await within(article).findByText("The bot needs permissions in #announcements to finish sending."),
    ).toBeTruthy()
    expect(within(article).getAllByText("Sending paused").length).toBeGreaterThan(0)
  })

  it("shows per-language removal consequences and refreshes in place on 409 drift", async () => {
    const planned: AnnouncementView = {
      ...draft(7, text("Planned", "Geplant"), { en: "222", de: "111" }),
      scheduledAt: "2030-01-01T10:00:00Z",
      removalConsequences: [
        { language: "de", channel: "111", consequence: "CANCEL_SCHEDULE" },
        { language: "en", channel: "222", consequence: "CANCEL_SCHEDULE" },
      ],
    }
    backend({ drafts: [planned], sent: [] })
    const fetchDefault = globalThis.fetch
    const deleteRequests: Array<{ ifMatch: string; body: unknown }> = []
    let driftOnce = true
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      if (urlOf(input) === "/api/announcements/7" && init?.method === "DELETE") {
        deleteRequests.push({
          ifMatch: new Headers(init.headers).get("If-Match") ?? "",
          body: typeof init.body === "string" ? JSON.parse(init.body) : undefined,
        })
        if (driftOnce) {
          driftOnce = false
          return Promise.resolve(
            json(409, {
              code: "consequencesChanged",
              message: { key: "steward.announcements.remove-consequences-changed", args: {} },
              changed: "2026-11-01T10:05:00Z",
              consequences: [
                { language: "de", channel: "111", consequence: "CANCEL_QUEUED" },
                { language: "en", channel: "222", consequence: "KEEP_IN_FLIGHT" },
              ],
            }),
          )
        }
        return Promise.resolve(json(204, undefined))
      }
      return fetchDefault(input, init)
    })
    draw(<Announcements />)

    const article = await screen.findByRole("article", { name: "Planned" })
    fireEvent.click(within(article).getByRole("button", { name: "Delete draft" }))

    const dialog = await screen.findByRole("dialog", { name: "Delete this draft?" })
    expect(await within(dialog).findByText("The scheduled English send in #announcements is cancelled.")).toBeTruthy()
    fireEvent.click(within(dialog).getByRole("button", { name: "Delete draft" }))

    expect(
      await within(dialog).findByText("Delivery state changed. Review the updated effects before deleting this draft."),
    ).toBeTruthy()
    expect(within(dialog).getByText("English in #announcements is already sending and keeps its receipt.")).toBeTruthy()
    expect(within(dialog).getByText("The queued Deutsch send in #announcements-de is cancelled.")).toBeTruthy()

    fireEvent.click(within(dialog).getByRole("button", { name: "Delete draft" }))
    await waitFor(() => expect(deleteRequests).toHaveLength(2))
    expect(deleteRequests[1]).toEqual({
      ifMatch: "2026-11-01T10:05:00Z",
      body: {
        consequences: [
          { language: "de", channel: "111", consequence: "CANCEL_QUEUED" },
          { language: "en", channel: "222", consequence: "KEEP_IN_FLIGHT" },
        ],
      },
    })
  })

  it("opens a removed announcement receipt via GET /api/announcements/{id}", async () => {
    const removedReceipt: AnnouncementView = {
      ...sent(42, text("Removed notice", "Entfernte Nachricht"), ["de"]),
      removed: "2026-11-02T12:00:00Z",
      posts: [
        {
          id: 91,
          language: "en",
          channel: "222",
          state: "POSTED",
          messageId: "msg-en",
          created: "2026-11-02T11:55:00Z",
          settled: "2026-11-02T11:55:02Z",
          legacy: false,
          attempts: [],
        },
        {
          id: 92,
          language: "de",
          channel: "111",
          state: "ABSENT",
          reason: "MISSING_PERMISSIONS",
          created: "2026-11-02T11:55:00Z",
          settled: "2026-11-02T11:55:05Z",
          legacy: false,
          attempts: [],
        },
      ],
    }
    backend({ drafts: [], sent: [], receipts: { 42: removedReceipt } })
    draw(<Announcements selected={{ kind: "announcement", id: 42 }} onSelect={() => {}} />)

    const article = await screen.findByRole("article", { name: "Removed notice" })
    expect(within(article).getByText("Removed")).toBeTruthy()
    expect(within(article).getByRole("region", { name: "Delivery receipts" })).toBeTruthy()
    expect(within(article).getByText("The bot was missing permissions in this channel.")).toBeTruthy()
    const jump = within(article).getByRole("link", { name: "Open the English message in Discord" })
    expect(jump.getAttribute("href")).toBe("https://discord.com/channels/999999/222/msg-en")
  })
})
