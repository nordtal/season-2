import { act, cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest"

import type { AnnouncementView } from "@/lib/api"
import { setSentAnnouncementDraft } from "@/lib/announcement-drafts"
import { resetDrafts } from "@/lib/drafts"
import { dateTime } from "@/lib/format"
import { urlOf, wideScreen } from "@/lib/query-fixtures"
import { asButton } from "@/lib/test-elements"
import { backend, draw, json, phone, sent, text } from "@/lib/announcement-fixtures"
import { Announcements } from "@/components/steward/announcements"

beforeEach(() => wideScreen())

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  resetDrafts()
})

function parseJsonBody(body: BodyInit | null | undefined): Record<string, unknown> {
  const parsed: unknown = JSON.parse(typeof body === "string" ? body : "{}")
  if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) {
    throw new Error("Expected JSON object body")
  }
  return Object.fromEntries(Object.entries(parsed))
}

describe("live announcement PATCH acknowledgement, observed state and deleted targets", () => {
  it("requires explicit acknowledgement for unresolved earlier updates and reuses approvalKey on transport retry", async () => {
    const waiting: AnnouncementView = {
      ...sent(12, text("Season update", "Season update DE")),
      approvedRevision: 21,
      targets: [
        {
          language: "en",
          channel: "222",
          delivery: "POSTED",
          discordMessageId: "msg-en",
          editing: true,
          observedState: "PRESENT",
          observedRevision: 20,
          approvedEditRevision: 21,
          unresolvedEditId: 501,
          unresolvedEditState: "IN_FLIGHT",
          unresolvedEditRevision: 21,
          readbackRequested: false,
        },
      ],
      edits: [
        {
          id: 501,
          language: "en",
          channel: "222",
          messageId: "msg-en",
          revision: 21,
          request: 88,
          actor: { kind: "PERSON", person: "1" },
          state: "IN_FLIGHT",
          created: "2026-11-01T10:00:00Z",
        },
      ],
    }
    backend({ drafts: [], sent: [waiting] })
    const fetchDefault = globalThis.fetch
    const submittedBodies: Array<Record<string, unknown>> = []
    let failFirst = true
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      if (urlOf(input) === "/api/announcements/12/edit" && init?.method === "POST") {
        submittedBodies.push(parseJsonBody(init.body))
        if (failFirst) {
          failFirst = false
          return Promise.resolve(json(503, { message: "Temporary gateway error" }))
        }
        return Promise.resolve(
          new Response(JSON.stringify({ ids: { en: "bot:99" } }), {
            status: 202,
            headers: { "Content-Type": "application/json", ETag: '"2026-11-01T10:05:00Z"' },
          }),
        )
      }
      return fetchDefault(input, init)
    })
    draw(<Announcements />)

    const article = await screen.findByRole("article", { name: "Season update" })
    fireEvent.click(within(article).getByRole("button", { name: /Edit posted announcement/ }))
    act(() =>
      setSentAnnouncementDraft(12, {
        document: text("Season update B", "Season update DE"),
        revision: waiting.changed,
      }),
    )
    fireEvent.click(await within(article).findByRole("button", { name: "Update on Discord" }))

    const dialog = await screen.findByRole("dialog", { name: "Update this announcement on Discord?" })
    const warning = within(dialog).getByRole("alert")
    expect(warning.textContent).toBe(
      "An earlier update is still unresolved. Its earlier content may still arrive on Discord after your new update.",
    )
    expect(within(dialog).getByText("English in #announcements, message msg-en")).toBeTruthy()
    const confirm = asButton(within(dialog).getByRole("button", { name: "Update on Discord" }))
    expect(confirm.disabled).toBe(true)

    const ackCheckbox = within(dialog).getByLabelText(
      "Confirm that the earlier update may still overwrite this message.",
    )
    expect(warning.contains(ackCheckbox)).toBe(false)
    expect(ackCheckbox.className).toContain("focus-visible:ring-2")
    expect(ackCheckbox.className).toContain("focus-visible:ring-ring")
    fireEvent.click(ackCheckbox)
    expect(confirm.disabled).toBe(false)

    // First attempt hits 503; dialog stays open and retry sends the exact same approvalKey.
    fireEvent.click(confirm)
    await within(dialog).findByText(/Temporary gateway error/)
    fireEvent.click(confirm)

    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull())
    expect(submittedBodies).toHaveLength(2)
    expect(submittedBodies[0].approvalKey).toBeTypeOf("string")
    expect(submittedBodies[1].approvalKey).toBe(submittedBodies[0].approvalKey)
    expect(submittedBodies[0].expectedTargets).toEqual([{ language: "en", channel: "222", messageId: "msg-en" }])
    expect(submittedBodies[0].acknowledgements).toEqual({ en: { editId: 501, state: "IN_FLIGHT" } })
  })

  it("refreshes targets and unresolved edits in place on 409 state drift and requires fresh acknowledgement on phone", async () => {
    phone()
    const waiting: AnnouncementView = {
      ...sent(14, text("Patch notice", "Patch notice DE")),
      targets: [
        {
          language: "en",
          channel: "222",
          delivery: "POSTED",
          discordMessageId: "msg-en",
          editing: true,
          unresolvedEditId: 601,
          unresolvedEditState: "PENDING",
          unresolvedEditRevision: 30,
          readbackRequested: false,
        },
      ],
      edits: [
        {
          id: 601,
          language: "en",
          channel: "222",
          messageId: "msg-en",
          revision: 30,
          actor: { kind: "PERSON", person: "1" },
          state: "PENDING",
          created: "2026-11-01T10:00:00Z",
        },
      ],
    }
    backend({ drafts: [], sent: [waiting] })
    const fetchDefault = globalThis.fetch
    const calls: Array<{ ifMatch: string | null; body: Record<string, unknown> }> = []
    vi.stubGlobal("fetch", (input: RequestInfo | URL, init?: RequestInit) => {
      if (urlOf(input) === "/api/announcements/14/edit" && init?.method === "POST") {
        const body = parseJsonBody(init.body)
        calls.push({ ifMatch: new Headers(init.headers).get("If-Match"), body })
        if (calls.length === 1) {
          return Promise.resolve(
            json(409, {
              code: "editAcknowledgementRequired",
              message: "An earlier Discord update is still unresolved.",
              changed: "2026-11-01T10:03:00Z",
              currentTargets: [{ language: "en", channel: "222", messageId: "msg-en" }],
              unresolvedEdits: [
                {
                  id: 601,
                  language: "en",
                  channel: "222",
                  messageId: "msg-en",
                  revision: 30,
                  state: "IN_FLIGHT",
                  created: "2026-11-01T10:00:00Z",
                },
              ],
            }),
          )
        }
        return Promise.resolve(json(202, { ids: { en: "bot:102" } }))
      }
      return fetchDefault(input, init)
    })
    draw(<Announcements selected={{ kind: "announcement", id: 14 }} onSelect={() => {}} />)

    const article = await screen.findByRole("article", { name: "Patch notice" })
    fireEvent.click(within(article).getByRole("button", { name: /Edit posted announcement/ }))
    act(() =>
      setSentAnnouncementDraft(14, {
        document: text("Patch notice v2", "Patch notice DE"),
        revision: waiting.changed,
      }),
    )
    fireEvent.click(await within(article).findByRole("button", { name: "Update on Discord" }))

    const dialog = await screen.findByRole("dialog", { name: "Update this announcement on Discord?" })
    const ackBox = within(dialog).getByLabelText("Confirm that the earlier update may still overwrite this message.")
    fireEvent.click(ackBox)
    fireEvent.click(within(dialog).getByRole("button", { name: "Update on Discord" }))

    await within(dialog).findByText(
      "The update state changed while you were confirming. Review the current targets and unresolved updates before confirming again.",
    )
    expect(within(dialog).getByText("Updating")).toBeTruthy()
    expect(asButton(within(dialog).getByRole("button", { name: "Update on Discord" })).disabled).toBe(true)

    fireEvent.click(ackBox)
    fireEvent.click(within(dialog).getByRole("button", { name: "Update on Discord" }))
    await waitFor(() => expect(calls).toHaveLength(2))

    expect(calls[0].body.acknowledgements).toEqual({ en: { editId: 601, state: "PENDING" } })
    expect(calls[1].ifMatch).toBe("2026-11-01T10:03:00Z")
    expect(calls[1].body.acknowledgements).toEqual({ en: { editId: 601, state: "IN_FLIGHT" } })
    expect(calls[1].body.approvalKey).not.toBe(calls[0].body.approvalKey)
  })

  it("separates observed Discord content, latest approved edit and draft, switches previews and triggers Inspect on Discord", async () => {
    const observedTime = "2026-11-01T11:30:00Z"
    const diverged: AnnouncementView = {
      ...sent(18, text("Draft C", "Draft C DE")),
      approvedRevision: 42,
      sourceChanged: true,
      frozenPreviews: { en: { components: [{ type: 10, content: "Approved revision B" }] } },
      observedPreviews: { en: { components: [{ type: 10, content: "Observed older revision A" }] } },
      targets: [
        {
          language: "en",
          channel: "222",
          delivery: "POSTED",
          discordMessageId: "msg-en",
          editing: false,
          observedState: "PRESENT",
          observedRevision: 41,
          observedAt: observedTime,
          approvedEditRevision: 42,
          readbackRequested: false,
        },
      ],
      edits: [
        {
          id: 701,
          language: "en",
          channel: "222",
          messageId: "msg-en",
          revision: 41,
          actor: { kind: "PERSON", person: "1" },
          state: "APPLIED",
          created: "2026-11-01T11:00:00Z",
          settled: "2026-11-01T11:01:00Z",
        },
        {
          id: 702,
          language: "en",
          channel: "222",
          messageId: "msg-en",
          revision: 42,
          actor: { kind: "PERSON", person: "1" },
          state: "APPLIED",
          created: "2026-11-01T11:10:00Z",
          settled: "2026-11-01T11:11:00Z",
        },
      ],
    }
    const calls = backend({ drafts: [], sent: [diverged] })
    draw(<Announcements />)

    const article = await screen.findByRole("article", { name: "Draft C" })
    expect(within(article).getByText(`Observed on Discord ${dateTime(observedTime)}`)).toBeTruthy()
    expect(within(article).getByText("Observed revision 41")).toBeTruthy()
    expect(within(article).getByText("Latest approved revision 42")).toBeTruthy()
    expect(within(article).getByText("Discord shows a different version from the latest approved update.")).toBeTruthy()
    expect(within(article).getByRole("region", { name: "Discord updates" })).toBeTruthy()

    // Switch preview between Observed on Discord and Approved (latest approval).
    fireEvent.click(screen.getByRole("radio", { name: "Observed on Discord" }))
    expect(await screen.findByText("Observed older revision A")).toBeTruthy()
    fireEvent.click(screen.getByRole("radio", { name: "Approved" }))
    expect(await screen.findByText("Approved revision B")).toBeTruthy()

    // Trigger Inspect on Discord.
    fireEvent.click(within(article).getByRole("button", { name: "Inspect on Discord" }))
    await waitFor(() =>
      expect(calls).toContainEqual({
        method: "POST",
        url: "/api/announcements/18/inspect",
        body: { languages: ["en"] },
      }),
    )
  })

  it("marks deleted original Discord targets cleanly while preserving Save, Test and Duplicate", async () => {
    const deleted: AnnouncementView = {
      ...sent(21, text("Deleted notice", "Deleted notice DE")),
      targets: [
        {
          language: "en",
          channel: "222",
          delivery: "POSTED",
          discordMessageId: "msg-en",
          editing: false,
          observedState: "DELETED",
          lastError: "MESSAGE_NOT_FOUND",
          readbackRequested: false,
        },
      ],
      edits: [],
    }
    const calls = backend({ drafts: [], sent: [deleted] })
    draw(<Announcements />)

    const article = await screen.findByRole("article", { name: "Deleted notice" })
    expect(within(article).getAllByText("Deleted in Discord").length).toBeGreaterThan(0)
    expect(within(article).getByText("This message was deleted in Discord.")).toBeTruthy()
    expect(within(article).queryByRole("link", { name: /Open the English message in Discord/ })).toBeNull()

    // Edit posted announcement allows Save and Test, while Update on Discord stays disabled with explanation.
    fireEvent.click(within(article).getByRole("button", { name: /Edit posted announcement/ }))
    act(() =>
      setSentAnnouncementDraft(21, {
        document: text("Deleted notice revised", "Deleted notice DE"),
        revision: deleted.changed,
      }),
    )
    expect(asButton(await within(article).findByRole("button", { name: "Update on Discord" })).disabled).toBe(true)
    expect(
      within(article).getByText(
        "Deleted messages cannot be updated. Save or test your edits, or duplicate this announcement to publish a new one.",
      ),
    ).toBeTruthy()

    fireEvent.click(within(article).getByRole("button", { name: "Save" }))
    await waitFor(() =>
      expect(calls).toContainEqual({
        method: "PUT",
        url: "/api/announcements/21",
        body: { document: text("Deleted notice revised", "Deleted notice DE"), channels: { en: "222" } },
      }),
    )

    const tester = await screen.findByRole("button", { name: "Send to me in Discord" })
    expect(asButton(tester).disabled).toBe(false)
    fireEvent.click(tester)
    await waitFor(() =>
      expect(calls).toContainEqual({
        method: "POST",
        url: "/api/announcements/21/test",
        body: {
          language: "en",
          document: text("Deleted notice", "Deleted notice DE"),
          revision: deleted.changed,
        },
      }),
    )

    // Closing the edit bar returns to the read-only bar where Duplicate stays enabled.
    fireEvent.click(within(article).getByRole("button", { name: "Discard" }))
    fireEvent.click(within(article).getByRole("button", { name: "Duplicate" }))
    await waitFor(() =>
      expect(calls).toContainEqual({
        method: "POST",
        url: "/api/announcements/21/duplicate",
        body: undefined,
      }),
    )
  })

  it("enables Update on Discord when observed state is uncertain or unrecognized, tests observed preview and shows Discord edit timestamps", async () => {
    const observedTime = "2026-11-01T11:30:00Z"
    const discordEditedTime = "2026-11-01T11:25:00Z"
    const uncertain: AnnouncementView = {
      ...sent(25, text("Uncertain notice", "Uncertain notice DE")),
      approvedRevision: 50,
      frozenPreviews: { en: { components: [{ type: 10, content: "Approved 50" }] } },
      observedPreviews: { en: { components: [{ type: 10, content: "Observed 49" }] } },
      targets: [
        {
          language: "en",
          channel: "222",
          delivery: "POSTED",
          discordMessageId: "msg-en",
          editing: false,
          observedState: "UNCERTAIN",
          observedAt: observedTime,
          readbackRequested: false,
        },
        {
          language: "de",
          channel: "111",
          delivery: "POSTED",
          discordMessageId: "msg-de",
          editing: false,
          observedState: "PRESENT",
          observedRevision: 49,
          observedAt: observedTime,
          observedDiscordEditedAt: discordEditedTime,
          readbackRequested: false,
        },
      ],
      edits: [
        {
          id: 801,
          language: "de",
          channel: "111",
          messageId: "msg-de",
          revision: 49,
          actor: { kind: "PERSON", person: "1" },
          state: "APPLIED",
          discordEditedAt: discordEditedTime,
          created: "2026-11-01T11:20:00Z",
          settled: "2026-11-01T11:25:00Z",
        },
      ],
    }
    const calls = backend({ drafts: [], sent: [uncertain] })
    draw(<Announcements />)

    const article = await screen.findByRole("article", { name: "Uncertain notice" })
    expect(within(article).getAllByText(`Edited in Discord ${dateTime(discordEditedTime)}`).length).toBe(2)

    // Preview defaults to Observed on Discord when !draftDiffers && observedDistinct; test must send observed: true.
    expect(screen.getByRole("radio", { name: "Approved" })).toBeTruthy()
    expect(screen.getByRole("radio", { name: "Observed on Discord" })).toBeTruthy()
    fireEvent.click(await screen.findByRole("button", { name: "Send to me in Discord" }))
    await waitFor(() =>
      expect(calls).toContainEqual({
        method: "POST",
        url: "/api/announcements/25/test",
        body: { language: "en", observed: true },
      }),
    )

    // Opening Edit posted announcement enables Update on Discord without requiring a dummy draft edit.
    fireEvent.click(within(article).getByRole("button", { name: /Edit posted announcement/ }))
    expect(asButton(await within(article).findByRole("button", { name: "Update on Discord" })).disabled).toBe(false)
  })
})
