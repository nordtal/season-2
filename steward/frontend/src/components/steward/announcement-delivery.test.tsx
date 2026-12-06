import { act, cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

import type { AnnouncementView } from "@/lib/api"
import { resetDrafts } from "@/lib/drafts"
import { urlOf, wideScreen } from "@/lib/query-fixtures"
import { asButton } from "@/lib/test-elements"
import { backend, draft, draw, json, sent, TEMPLATE, text } from "@/lib/announcement-fixtures"
import { Announcements } from "@/components/steward/announcements"

beforeEach(() => wideScreen())

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  resetDrafts()
})

describe("announcement delivery states, cancel feedback and expiry refetch", () => {
  it("never shows Nothing was posted while a post is CHECKING or UNSETTLED in SentItem, DeliveryPills or Receipt", async () => {
    const checkingSent: AnnouncementView = {
      ...sent(14, text("Checking notice", "Checking notice DE")),
      targets: [
        {
          language: "en",
          channel: "222",
          delivery: "POSTED",
          discordMessageId: "msg-en",
          editing: false,
          readbackRequested: false,
        },
        {
          language: "de",
          channel: "111",
          delivery: "SENDING",
          editing: false,
          lock: "CHECKING",
          lastError: "TIMED_OUT",
          postId: 21,
          readbackRequested: false,
        },
      ],
    }
    backend({ drafts: [], sent: [checkingSent] })
    draw(<Announcements />)

    const article = await screen.findByRole("article", { name: "Checking notice" })
    expect(within(article).getByText("Waiting for Discord to confirm.")).toBeTruthy()
    expect(within(article).queryByText(/Nothing was posted/)).toBeNull()

    cleanup()
    const checkingReceipt: AnnouncementView = {
      ...checkingSent,
      removed: "2026-11-02T12:00:00Z",
      posts: [
        {
          id: 21,
          language: "de",
          channel: "111",
          state: "UNSETTLED",
          reason: "TIMED_OUT",
          created: "2026-11-02T11:55:00Z",
          legacy: false,
          attempts: [],
        },
      ],
    }
    backend({ drafts: [], sent: [], receipts: { 14: checkingReceipt } })
    draw(<Announcements selected={{ kind: "announcement", id: 14 }} onSelect={() => {}} />)

    const receiptArticle = await screen.findByRole("article", { name: "Checking notice" })
    expect(within(receiptArticle).getByText("Sending")).toBeTruthy()
    expect(within(receiptArticle).getByText("Waiting for Discord to confirm.")).toBeTruthy()
    expect(within(receiptArticle).queryByText(/Nothing was posted/)).toBeNull()
  })

  it("shows cancel 409 error feedback in SentItem instead of swallowing it", async () => {
    const partialQueued: AnnouncementView = {
      ...sent(15, text("Partial send", "Partial send DE")),
      targets: [
        {
          language: "en",
          channel: "222",
          delivery: "POSTED",
          discordMessageId: "msg-en",
          editing: false,
          readbackRequested: false,
        },
        {
          language: "de",
          channel: "111",
          delivery: "SENDING",
          editing: false,
          lock: "QUEUED",
          postId: 22,
          readbackRequested: false,
        },
      ],
    }
    backend({ drafts: [], sent: [partialQueued] })
    const fetchDefault = globalThis.fetch
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      if (urlOf(input) === "/api/announcements/15/cancel" && init?.method === "POST") {
        return Promise.resolve(json(409, { message: "The Discord bot already started sending this language." }))
      }
      return fetchDefault(input, init)
    })
    draw(<Announcements />)

    const article = await screen.findByRole("article", { name: "Partial send" })
    fireEvent.click(within(article).getByRole("button", { name: "Cancel sending" }))
    const dialog = await screen.findByRole("alertdialog", { name: "Cancel sending?" })
    fireEvent.click(within(dialog).getByRole("button", { name: "Cancel sending" }))

    expect(await within(article).findByText(/The Discord bot already started sending this language\./)).toBeTruthy()
  })

  it("schedules a single refetch timer at the earliest queued target expiry when the bot is offline", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    try {
      const now = Date.now()
      const expiresSoon = new Date(now + 4_000).toISOString()
      const expiresLater = new Date(now + 12_000).toISOString()
      const queued: AnnouncementView = {
        ...draft(19, text("Queued draft", "Queued draft DE"), { en: "222", de: "111" }),
        targets: [
          {
            language: "en",
            channel: "222",
            delivery: "SENDING",
            editing: false,
            lock: "QUEUED",
            expires: expiresSoon,
            postId: 31,
            readbackRequested: false,
          },
          {
            language: "de",
            channel: "111",
            delivery: "SENDING",
            editing: false,
            lock: "QUEUED",
            expires: expiresLater,
            postId: 32,
            readbackRequested: false,
          },
        ],
      }
      backend({ drafts: [queued], sent: [] })
      const fetchDefault = globalThis.fetch
      let listReads = 0
      vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
        if (urlOf(input) === "/api/announcements" && (!init?.method || init.method === "GET")) {
          listReads += 1
        }
        return fetchDefault(input, init)
      })
      draw(<Announcements />)

      await screen.findByRole("article", { name: "Queued draft" })
      const readsBefore = listReads
      await act(async () => {
        await vi.advanceTimersByTimeAsync(4_100)
      })
      expect(listReads).toBeGreaterThan(readsBefore)
    } finally {
      vi.useRealTimers()
    }
  })

  it("closes the Send dialog on 202 and keeps Cancel sending enabled while the bot is offline", async () => {
    const unsent = draft(23, text("Offline send", "Offline DE"), { en: "222" })
    const queued: AnnouncementView = {
      ...unsent,
      changed: "2026-11-01T10:01:00Z",
      targets: [
        {
          language: "en",
          channel: "222",
          delivery: "SENDING",
          editing: false,
          lock: "QUEUED",
          postId: 44,
          readbackRequested: false,
        },
      ],
    }
    const calls = backend({ drafts: [unsent], sent: [] })
    const fetchDefault = globalThis.fetch
    let sendAccepted = false
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      const url = urlOf(input)
      if (url === "/api/announcements/23/send" && init?.method === "POST") {
        sendAccepted = true
        return Promise.resolve(json(202, { ids: { en: "announce:44:en" } }))
      }
      if (url === "/api/announcements" && (!init?.method || init.method === "GET") && sendAccepted) {
        return Promise.resolve(
          json(200, {
            drafts: [queued],
            sent: [],
            templates: [],
            languages: ["en", "de"],
            defaultChannels: { en: "222", de: "111" },
            guildId: "999999",
            template: TEMPLATE,
            globals: {},
          }),
        )
      }
      if (url.startsWith("/api/commands/announce:")) {
        return Promise.resolve(json(200, { id: "announce:44:en", status: "PENDING" }))
      }
      return fetchDefault(input, init)
    })
    draw(<Announcements />)

    const article = await screen.findByRole("article", { name: "Offline send" })
    fireEvent.click(within(article).getByRole("button", { name: /Send to Discord/ }))
    const dialog = await screen.findByRole("alertdialog")
    fireEvent.click(within(dialog).getByRole("button", { name: "Send announcement" }))

    await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull())
    expect(await within(article).findByText("Waiting for the Discord bot.")).toBeTruthy()
    const cancelButton = asButton(within(article).getByRole("button", { name: "Cancel sending" }))
    expect(cancelButton.disabled).toBe(false)

    fireEvent.click(cancelButton)
    const cancelDialog = await screen.findByRole("alertdialog", { name: "Cancel sending?" })
    fireEvent.click(within(cancelDialog).getByRole("button", { name: "Cancel sending" }))
    await waitFor(() =>
      expect(calls).toContainEqual({
        method: "POST",
        url: "/api/announcements/23/cancel",
        body: { languages: ["en"] },
      }),
    )
  })
})
