import { fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { LanguagesSettings } from "@/components/steward/settings-topics/languages"
import { backend, draw, resetTopics, savebar } from "@/components/steward/settings-topics/topic-fixtures"

afterEach(resetTopics)

describe("the Languages topic", { timeout: 15_000 }, () => {
  it("lists legacy languages with dependent regions and removes them after confirmation", async () => {
    const puts = backend({
      held: {
        "network/language-and-time": { languages: ["en", "de", "fr"] },
        "discord-bot/onboarding": {
          countries: [
            {
              key: "fr",
              name: "France",
              zone: "Europe/Paris",
              language: "fr",
              emoji: ":flag_fr:",
              glyph: "flag-fr",
            },
          ],
        },
      },
    })
    draw(<LanguagesSettings title="Languages" />)

    expect(await screen.findByText("Legacy languages")).toBeTruthy()
    expect(screen.getByText("Used by regions: France.")).toBeTruthy()
    fireEvent.click(screen.getByRole("button", { name: "Remove Français" }))
    const dialog = await screen.findByRole("alertdialog")
    fireEvent.click(within(dialog).getByRole("button", { name: "Remove Français" }))
    // DraftDot marks the edited languages field.
    expect(screen.getByLabelText("Unsaved change")).toBeTruthy()
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(puts[0]).toEqual({
      group: "network/language-and-time",
      body: { revision: "r1", changes: { languages: ["en", "de"] } },
    })
  })

  it("shows environment override note and field errors on languages", async () => {
    backend({
      held: { "network/language-and-time": { languages: ["en", "de"] } },
      environment: { "network/language-and-time": ["languages"] },
      environmentOverrides: {
        "network/language-and-time": { languages: { variable: "NORDTAL_LANGUAGES", value: ["en", "de"] } },
      },
    })
    draw(<LanguagesSettings title="Languages" />)

    expect(await screen.findByText(/NORDTAL_LANGUAGES/)).toBeTruthy()
  })

  it("does not claim a legacy language is unused while onboarding regions are still loading or failed", async () => {
    backend({
      held: { "network/language-and-time": { languages: ["en", "de", "fr"] } },
    })
    const origFetch = globalThis.fetch
    vi.stubGlobal("fetch", async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.pathname : input.url
      if (url === "/api/setting-groups/discord-bot/onboarding") {
        return new Response(JSON.stringify({ message: "unavailable" }), {
          status: 500,
          headers: { "Content-Type": "application/json" },
        })
      }
      return origFetch(input, init)
    })

    draw(<LanguagesSettings title="Languages" />)
    fireEvent.click(await screen.findByRole("button", { name: "Remove Français" }))
    const dialog = await screen.findByRole("alertdialog")
    expect(within(dialog).queryByText(/deletes the legacy tag on save/)).toBeNull()
    expect(
      within(dialog).getByText(/Regions that still use it need another language before saving onboarding/),
    ).toBeTruthy()
  })

  it("does not warn that an unbound legacy language needs binding in Discord Access", async () => {
    backend({
      held: {
        "network/language-and-time": { languages: ["en", "de", "fr"] },
        "discord-bot/access": {
          languages: [
            { tag: "en", channel: 1, role: 2, emoji: ":flag_gb:" },
            { tag: "de", channel: 3, role: 4, emoji: ":flag_de:" },
          ],
        },
      },
    })
    draw(<LanguagesSettings title="Languages" />)

    expect(await screen.findByText("Legacy languages")).toBeTruthy()
    expect(screen.queryByText("Unbound in Discord")).toBeNull()
  })
})
