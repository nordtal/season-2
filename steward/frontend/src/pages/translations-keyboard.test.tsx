import { cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { resetDrafts } from "@/lib/drafts"
import { asTextArea } from "@/lib/test-elements"
import { backend, draw, listing, openItem, Page, source, text } from "@/pages/translations.fixtures"

vi.mock("sonner", () => ({
  toast: {
    success: vi.fn<(message: string) => void>(),
    warning: vi.fn<(message: string) => void>(),
    info: vi.fn<(message: string) => void>(),
    error: vi.fn<(message: string) => void>(),
  },
}))

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  vi.clearAllMocks()
  resetDrafts()
})

describe("Ctrl+Enter focus transfer", () => {
  it("moves keyboard focus into the first editable field of the next item after saving a short text", async () => {
    const saved: unknown[] = []
    vi.stubGlobal(
      "fetch",
      backend(
        listing(
          [
            text({ key: "a", name: "First", texts: { en: ["One"], de: ["one-de"] } }),
            text({ key: "b", name: "Second", texts: { en: ["Two"], de: ["two-de"] } }),
          ],
          { languages: ["en", "de"] },
        ),
        (body) => {
          saved.push(body)
          return {}
        },
      ),
    )
    draw(<Page />)
    await openItem("First")

    const firstField = await source("First (EN)")
    firstField.focus()
    fireEvent.change(firstField, { target: { value: "One updated" } })
    fireEvent.keyDown(firstField, { key: "Enter", ctrlKey: true })

    await waitFor(() => expect(saved).toHaveLength(1))
    const secondArticle = await screen.findByRole("article", { name: "Second" })
    const secondFirstField = await within(secondArticle).findByRole("textbox", { name: "Second (EN)" })
    await waitFor(() => expect(document.activeElement).toBe(secondFirstField))
  })
})

describe("Round 4 defect regressions", () => {
  it("Enter does not steal focus from buttons, switches, or links outside the list, and opens the editor from a list row", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        listing([
          text({ key: "a", name: "First", texts: { en: ["One"], de: ["one-de"] } }),
          text({ key: "b", name: "Second", texts: { en: ["Two"], de: ["two-de"] } }),
          text({ key: "c", bundle: "steward", name: "Steward item", texts: { en: ["Three"] }, shown: ["STEWARD"] }),
        ]),
      ),
    )
    draw(
      <div>
        <a href="/overview">Overview</a>
        <Page />
      </div>,
    )
    await openItem("First")

    const link = screen.getByRole("link", { name: "Overview" })
    link.focus()
    const linkEvent = new KeyboardEvent("keydown", { key: "Enter", bubbles: true, cancelable: true })
    link.dispatchEvent(linkEvent)
    expect(linkEvent.defaultPrevented).toBe(false)
    expect(document.activeElement).toBe(link)

    const sw = screen.getByRole("switch", { name: "Steward texts" })
    sw.focus()
    const swEvent = new KeyboardEvent("keydown", { key: "Enter", bubbles: true, cancelable: true })
    sw.dispatchEvent(swEvent)
    expect(swEvent.defaultPrevented).toBe(false)
    expect(document.activeElement).toBe(sw)

    const addVariant = screen.getAllByRole("button", { name: "Add a variant" })[0]
    addVariant.focus()
    const addEvent = new KeyboardEvent("keydown", { key: "Enter", bubbles: true, cancelable: true })
    addVariant.dispatchEvent(addEvent)
    expect(addEvent.defaultPrevented).toBe(false)
    expect(document.activeElement).toBe(addVariant)

    const row = screen.getByRole("button", { name: "First" })
    row.focus()
    const rowEvent = new KeyboardEvent("keydown", { key: "Enter", bubbles: true, cancelable: true })
    row.dispatchEvent(rowEvent)
    expect(rowEvent.defaultPrevented).toBe(true)
    const firstField = screen.getByRole("textbox", { name: "First (EN)" })
    expect(document.activeElement).toBe(firstField)
  })

  it("holds the shown item in URL state so typing into a missing item does not swap it out", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        listing(
          [
            text(
              { key: "a", name: "First", texts: { en: ["One"] } },
              {
                status: {
                  changed: false,
                  missing: true,
                  identical: false,
                  fallenBack: false,
                  languages: {
                    en: { changed: false, missing: false, identical: false, fallenBack: false },
                    de: { changed: false, missing: true, identical: false, fallenBack: false },
                  },
                },
              },
            ),
            text(
              { key: "b", name: "Second", texts: { en: ["Two"] } },
              {
                status: {
                  changed: false,
                  missing: true,
                  identical: false,
                  fallenBack: false,
                  languages: {
                    en: { changed: false, missing: false, identical: false, fallenBack: false },
                    de: { changed: false, missing: true, identical: false, fallenBack: false },
                  },
                },
              },
            ),
            text({ key: "z", name: "Translated", texts: { en: ["Done"], de: ["done-de"] } }),
          ],
          { languages: ["en", "de"] },
        ),
      ),
    )
    draw(<Page />)
    await screen.findByRole("article", { name: "First" })
    fireEvent.click(screen.getByRole("button", { name: /^Missing language/ }))

    const deSource = await source("First (DE)")
    fireEvent.change(deSource, { target: { value: "one-de" } })
    expect(screen.getByRole("article", { name: "First" })).toBeTruthy()
  })

  it("Save and next opens the next filtered item when typing removes the current item from the filter", async () => {
    const missingStatus = {
      changed: false,
      missing: true,
      identical: false,
      fallenBack: false,
      languages: {
        en: { changed: false, missing: false, identical: false, fallenBack: false },
        de: { changed: false, missing: true, identical: false, fallenBack: false },
      },
    }
    vi.stubGlobal(
      "fetch",
      backend(
        listing(
          [
            text({ key: "a", name: "First", texts: { en: ["One"] } }, { status: missingStatus }),
            text({ key: "b", name: "Second", texts: { en: ["Two"] } }, { status: missingStatus }),
            text({ key: "c", name: "Third", texts: { en: ["Three"] } }, { status: missingStatus }),
            text({ key: "z", name: "Translated", texts: { en: ["Done"], de: ["done-de"] } }),
          ],
          { languages: ["en", "de"] },
        ),
        () => ({}),
      ),
    )
    draw(<Page />)
    await screen.findByRole("button", { name: /^Missing language/ })
    fireEvent.click(screen.getByRole("button", { name: /^Missing language/ }))
    await openItem("Second")

    const deSource = await source("Second (DE)")
    fireEvent.change(deSource, { target: { value: "two-de" } })
    fireEvent.keyDown(deSource, { key: "Enter", ctrlKey: true })

    expect(await screen.findByRole("article", { name: "Third" })).toBeTruthy()
  })

  it("ignores list navigation keys while a listbox or menu is open", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        listing([
          text({ key: "a", name: "First", texts: { en: ["One"] } }),
          text({ key: "b", name: "Second", texts: { en: ["Two"] } }),
        ]),
      ),
    )
    draw(
      <div>
        <div role="listbox">
          <div role="option" tabIndex={0}>
            Choice
          </div>
        </div>
        <Page />
      </div>,
    )
    await openItem("First")

    const option = screen.getByRole("option", { name: "Choice" })
    option.focus()
    fireEvent.keyDown(option, { key: "ArrowDown" })
    fireEvent.keyDown(option, { key: "j" })
    expect(screen.getByRole("article", { name: "First" })).toBeTruthy()
  })

  it("keeps text typed while a save is in flight", async () => {
    let resolveSave!: () => void
    const saveGate = new Promise<void>((resolve) => {
      resolveSave = resolve
    })
    const initial = listing([text({ key: "a", name: "First", texts: { en: ["Hello"] } })], { languages: ["en"] })
    const savedTexts = listing(
      [text({ key: "a", name: "First", texts: { en: ["Hello"] }, overrides: { en: ["HelloA"] } })],
      { languages: ["en"] },
    )
    const baseFetch = backend(initial)
    vi.stubGlobal(
      "fetch",
      vi.fn(async (url: string, init?: { method?: string; body?: string }) => {
        if (url === "/api/messages" && init?.method === "PUT") {
          await saveGate
          return new Response(
            JSON.stringify({
              texts: savedTexts,
              warnings: [],
              reload: { status: "APPLIED", message: { key: "steward.reload.live" } },
            }),
            {
              status: 200,
              headers: { "Content-Type": "application/json" },
            },
          )
        }
        return baseFetch(url, init)
      }),
    )
    draw(<Page />)
    await openItem("First")

    const field = await source("First")
    fireEvent.change(field, { target: { value: "HelloA" } })
    fireEvent.click(screen.getByRole("button", { name: "Save" }))
    fireEvent.change(field, { target: { value: "HelloABC" } })
    resolveSave()

    await waitFor(() => expect(asTextArea(field).value).toBe("HelloABC"))
    expect(screen.getByRole("button", { name: "Save" })).toBeTruthy()
  })

  it("uses one name (Missing language) on the item head and renders service filters as chips with counts", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        listing(
          [
            text(
              { key: "a", name: "First", texts: { en: ["One"] } },
              {
                services: ["smp"],
                status: {
                  changed: false,
                  missing: true,
                  identical: false,
                  fallenBack: false,
                  languages: {
                    en: { changed: false, missing: false, identical: false, fallenBack: false },
                    de: { changed: false, missing: true, identical: false, fallenBack: false },
                  },
                },
              },
            ),
            text({ key: "z", name: "Translated", texts: { en: ["Done"], de: ["done-de"] } }, { services: ["smp"] }),
            text(
              {
                key: "b",
                bundle: "admin",
                name: "Second",
                texts: { en: ["Two"], de: ["two-de"] },
                shown: ["DISCORD_MESSAGE"],
              },
              { path: "discord-bot/discord-bot", services: ["discord-bot"] },
            ),
          ],
          { languages: ["en", "de"] },
        ),
      ),
    )
    draw(<Page />)
    const article = await openItem("First")
    expect(within(article).queryByText("Not translated")).toBeNull()
    expect(within(article).getAllByText("Missing language").length).toBeGreaterThanOrEqual(2)

    const serviceGroup = screen.getByRole("group", { name: "Service" })
    expect(within(serviceGroup).getByRole("button", { name: /SMP\s*2/ })).toBeTruthy()
    expect(within(serviceGroup).getByRole("button", { name: /Discord bot\s*1/ })).toBeTruthy()
  })
})
