import { fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it } from "vitest"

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
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(puts[0]).toEqual({
      group: "network/language-and-time",
      body: { revision: "r1", changes: { languages: ["en", "de"] } },
    })
  })
})
