import { cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { resetDrafts } from "@/lib/drafts"
import { asTextArea } from "@/lib/test-elements"
import {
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

  it("lands Enter from the list on the first text field of a Discord document, not its accent colour picker", async () => {
    const discordDoc = view(
      { name: "welcome", title: "Welcome panel" },
      {
        parts: [
          {
            type: "CONTAINER",
            accent: "#4a63d8",
            parts: [{ type: "TEXT", lines: [{ text: { en: "Hello", de: "Hallo" }, style: "TITLE" }] }],
          },
        ],
      },
    )
    vi.stubGlobal(
      "fetch",
      backend(listing([], { languages: ["en", "de"] }), undefined, {
        documents: documents([discordDoc]),
        render: () => ({ components: [] }),
      }),
    )
    draw(<Page />)
    const card = await openItem("Welcome panel", /^Discord/)

    const row = screen.getByRole("button", { name: "Welcome panel" })
    row.focus()
    fireEvent.keyDown(row, { key: "Enter" })

    const active = document.activeElement
    expect(active).not.toBeNull()
    expect(active?.closest('[data-document-text-field="true"]')).not.toBeNull()
    expect(within(card).queryByLabelText("Accent")).not.toBe(active)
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

    const filtersBtn = screen.getByRole("button", { name: "Filters" })
    filtersBtn.focus()
    const filtersEvent = new KeyboardEvent("keydown", { key: "Enter", bubbles: true, cancelable: true })
    filtersBtn.dispatchEvent(filtersEvent)
    expect(filtersEvent.defaultPrevented).toBe(false)
    expect(document.activeElement).toBe(filtersBtn)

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
    await openFilters()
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
    await openFilters()
    await screen.findByRole("button", { name: /^Missing language/ })
    fireEvent.click(screen.getByRole("button", { name: /^Missing language/ }))
    fireEvent.click(screen.getByRole("button", { name: "Filters" }))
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

    await openFilters()
    const serviceGroup = screen.getByRole("group", { name: "Service" })
    expect(within(serviceGroup).getByRole("button", { name: /SMP\s*2/ })).toBeTruthy()
    expect(within(serviceGroup).getByRole("button", { name: /Discord bot\s*1/ })).toBeTruthy()
  })
})

const noop = () => undefined

function stubViewportWidth(width: number) {
  vi.stubGlobal("matchMedia", (query: string) => {
    const max = /^\(max-width:\s*(\d+)px\)$/.exec(query)
    const matches = max ? width <= Number(max[1]) : false
    return {
      matches,
      media: query,
      onchange: null,
      addEventListener: noop,
      removeEventListener: noop,
      addListener: noop,
      removeListener: noop,
      dispatchEvent: () => false,
    }
  })
}

describe("Round 5 closing review regressions", () => {
  it("moves focus into the phone editor when Enter opens the selected row", async () => {
    stubViewportWidth(390)
    vi.stubGlobal(
      "fetch",
      backend(listing([text({ key: "a", name: "First", texts: { en: ["One"], de: ["one-de"] } })])),
    )
    draw(<Page />)

    const row = await screen.findByRole("button", { name: "First" })
    row.focus()
    fireEvent.keyDown(row, { key: "Enter" })
    const editor = await screen.findByRole("article", { name: "First" })
    await waitFor(() => expect(editor.contains(document.activeElement)).toBe(true))
    expect(document.activeElement?.getAttribute("role")).toBe("textbox")
  })

  it("focuses the search field after / from phone Editor and Preview and after Escape from phone Editor", async () => {
    stubViewportWidth(390)
    vi.stubGlobal(
      "fetch",
      backend(
        listing([
          text({ key: "a", name: "First", texts: { en: ["One"], de: ["one-de"] } }),
          text({ key: "b", name: "Second", texts: { en: ["Two"], de: ["two-de"] } }),
        ]),
      ),
    )
    draw(<Page />)

    // Open an item from the phone list to enter the Editor screen (list unmounts).
    fireEvent.click(await screen.findByRole("button", { name: "First" }))
    await screen.findByRole("article", { name: "First" })
    expect(screen.queryByRole("searchbox", { name: "Search the texts" })).toBeNull()

    // Pressing / on the phone Editor screen mounts the list and focuses search.
    fireEvent.keyDown(document.body, { key: "/" })
    const searchAfterEditorSlash = await screen.findByRole("searchbox", { name: "Search the texts" })
    await waitFor(() => expect(document.activeElement).toBe(searchAfterEditorSlash))

    // Switch to Preview screen (list unmounts), then press /.
    fireEvent.click(screen.getByRole("radio", { name: "Preview" }))
    expect(screen.queryByRole("searchbox", { name: "Search the texts" })).toBeNull()
    fireEvent.keyDown(document.body, { key: "/" })
    const searchAfterPreviewSlash = await screen.findByRole("searchbox", { name: "Search the texts" })
    await waitFor(() => expect(document.activeElement).toBe(searchAfterPreviewSlash))

    // Switch to Editor screen, focus a field, then press Escape.
    fireEvent.click(screen.getByRole("radio", { name: "Editor" }))
    const firstField = await source("First (EN)")
    firstField.focus()
    fireEvent.keyDown(firstField, { key: "Escape" })
    const searchAfterEscape = await screen.findByRole("searchbox", { name: "Search the texts" })
    await waitFor(() => expect(document.activeElement).toBe(searchAfterEscape))
  })

  it("focuses the search field after / at 1100 px when the preview pane has replaced the list", async () => {
    stubViewportWidth(1100)
    vi.stubGlobal(
      "fetch",
      backend(
        listing([
          text({ key: "a", name: "First", texts: { en: ["One"], de: ["one-de"] } }),
          text({ key: "b", name: "Second", texts: { en: ["Two"], de: ["two-de"] } }),
        ]),
      ),
    )
    draw(<Page />)
    const article = await openItem("First")

    const previewToggle = within(article)
      .getAllByRole("button", { name: "Preview" })
      .find((button) => button.getAttribute("aria-pressed") === null)
    expect(previewToggle).toBeTruthy()
    fireEvent.click(previewToggle!)
    expect(screen.queryByRole("searchbox", { name: "Search the texts" })).toBeNull()

    fireEvent.keyDown(document.body, { key: "/" })
    const searchInput = await screen.findByRole("searchbox", { name: "Search the texts" })
    await waitFor(() => expect(document.activeElement).toBe(searchInput))
  })

  it("lets Enter on a non-selected list row activate that row instead of focusing the open item's editor", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        listing([
          text({ key: "a", name: "First", texts: { en: ["One"], de: ["one-de"] } }),
          text({ key: "b", name: "Second", texts: { en: ["Two"], de: ["two-de"] } }),
        ]),
      ),
    )
    draw(<Page />)
    await openItem("First")

    const secondRow = screen.getByRole("button", { name: "Second" })
    secondRow.focus()
    const unselectedEnter = new KeyboardEvent("keydown", { key: "Enter", bubbles: true, cancelable: true })
    secondRow.dispatchEvent(unselectedEnter)
    expect(unselectedEnter.defaultPrevented).toBe(false)
    expect(document.activeElement).toBe(secondRow)

    // Once native button activation opens Second, Enter on the selected row enters its editor.
    fireEvent.click(secondRow)
    await screen.findByRole("article", { name: "Second" })
    secondRow.focus()
    const selectedEnter = new KeyboardEvent("keydown", { key: "Enter", bubbles: true, cancelable: true })
    secondRow.dispatchEvent(selectedEnter)
    expect(selectedEnter.defaultPrevented).toBe(true)
    expect(document.activeElement).toBe(screen.getByRole("textbox", { name: "Second (EN)" }))
  })

  it("keeps toolbar buttons, Visual/Source switch, and short-text actions keyboard reachable with roving tabIndex", async () => {
    vi.stubGlobal(
      "fetch",
      backend(
        listing([
          text({
            key: "a",
            name: "First",
            texts: { en: ["One"], de: ["one-de"] },
            overrides: { en: ["Custom"] },
            args: [{ name: "player", kind: "name", global: false, action: false }],
          }),
        ]),
      ),
    )
    draw(<Page />)
    const article = await openItem("First")
    const toolbar = within(article).getAllByRole("toolbar")[0]
    const insertButton = within(toolbar).getByRole("button", { name: "Insert value or building block" })
    const previewButton = within(toolbar).getByRole("button", { name: "Preview" })
    const sourceButton = within(toolbar).getByRole("button", { name: "Source" })
    expect(insertButton.tabIndex).toBe(0)
    expect(previewButton.tabIndex).toBe(0)
    expect(sourceButton.tabIndex).toBe(0)

    insertButton.focus()
    fireEvent.keyDown(insertButton, { key: "ArrowRight" })
    expect(document.activeElement).not.toBe(insertButton)

    const addVariant = within(article).getAllByRole("button", { name: "Add a variant" })[0]
    expect(addVariant.tabIndex).toBe(0)
    const resetButton = within(article).getByRole("button", { name: "Reset to the packaged text" })
    expect(resetButton.tabIndex).toBe(0)
  })

  it("closes inline completion on Escape without stealing focus to the search field, and opens list drawer on Escape at 768 px", async () => {
    stubViewportWidth(768)
    vi.stubGlobal(
      "fetch",
      backend(
        listing([
          text({
            key: "a",
            name: "First",
            texts: { en: ["Hello"], de: ["Hallo"] },
            args: [{ name: "player", kind: "name", global: false, action: false }],
          }),
        ]),
      ),
    )
    draw(<Page />)
    await screen.findByRole("article", { name: "First" })

    const field = await source("First (EN)")
    field.focus()
    fireEvent.change(field, { target: { value: "Hello {", selectionStart: 7, selectionEnd: 7 } })
    fireEvent.select(field, { target: { selectionStart: 7, selectionEnd: 7 } })
    await screen.findByRole("listbox", { name: "Insert value or building block" })

    fireEvent.keyDown(field, { key: "Escape" })
    await waitFor(() => expect(screen.queryByRole("listbox", { name: "Insert value or building block" })).toBeNull())
    expect(document.activeElement).toBe(field)

    // Second Escape (no completion open) opens the 768 px list drawer and focuses search.
    fireEvent.keyDown(field, { key: "Escape" })
    const searchInput = await screen.findByRole("searchbox", { name: "Search the texts" })
    await waitFor(() => expect(document.activeElement).toBe(searchInput))
  })
})
