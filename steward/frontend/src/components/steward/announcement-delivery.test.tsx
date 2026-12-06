import { act, cleanup, fireEvent, screen, within } from "@testing-library/react"
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

import type { AnnouncementView } from "@/lib/api"
import { resetDrafts } from "@/lib/drafts"
import { urlOf, wideScreen } from "@/lib/query-fixtures"
import { backend, draft, draw, json, sent, text } from "@/lib/announcement-fixtures"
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
        { language: "en", channel: "222", delivery: "POSTED", discordMessageId: "msg-en", editing: false },
        {
          language: "de",
          channel: "111",
          delivery: "SENDING",
          editing: false,
          lock: "CHECKING",
          lastError: "TIMED_OUT",
          postId: 21,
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
        { language: "en", channel: "222", delivery: "POSTED", discordMessageId: "msg-en", editing: false },
        { language: "de", channel: "111", delivery: "SENDING", editing: false, lock: "QUEUED", postId: 22 },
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
          },
          {
            language: "de",
            channel: "111",
            delivery: "SENDING",
            editing: false,
            lock: "QUEUED",
            expires: expiresLater,
            postId: 32,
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
})
