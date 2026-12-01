import { fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it } from "vitest"

import { DiscordAccessSettings } from "@/components/steward/settings-topics/discord-access"
import { DiscordOnboardingSettings } from "@/components/steward/settings-topics/discord-onboarding"
import { backend, changesOf, draw, resetTopics, savebar } from "@/components/steward/settings-topics/topic-fixtures"

afterEach(resetTopics)

const languages = { languages: ["en", "de"] }
const austria = {
  key: "at",
  name: "Austria",
  zone: "Europe/Vienna",
  language: "en",
  emoji: ":flag_at:",
  glyph: "flag-at",
}
const glyph = (name: string, codePoint: number) => ({ name, codePoint, height: 8, ascent: 7, image: `${name}.png` })
const binding = (tag: string) => ({
  tag,
  "role-name": `${tag} role`,
  "link-channel": "",
  "hunger-games-channel": "",
  "status-channel": "",
  "announcement-channel": "",
  category: "",
  "rules-channel": "",
  emoji: "",
})

describe("the Discord onboarding topic", { timeout: 15_000 }, () => {
  it("offers the network's languages for a region and saves the one picked", async () => {
    const puts = backend({
      held: { "discord-bot/onboarding": { countries: [austria] }, "network/language-and-time": languages },
      glyphs: [glyph("flag-at", 0xe000)],
    })
    draw(<DiscordOnboardingSettings title="Discord onboarding" />)

    fireEvent.keyDown(await screen.findByRole("combobox", { name: "Language" }), { key: "Enter" })
    expect(screen.getAllByRole("option").map((option) => option.textContent)).toEqual(["English", "Deutsch"])
    fireEvent.click(screen.getByRole("option", { name: "Deutsch" }))
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "discord-bot/onboarding")).toEqual({ countries: [{ ...austria, language: "de" }] })
  })

  it("offers only released flag glyphs and saves the one picked", async () => {
    const puts = backend({
      held: { "discord-bot/onboarding": { countries: [austria] }, "network/language-and-time": languages },
      glyphs: [glyph("flag-at", 0xe000), glyph("flag-de", 0xe001), glyph("coin", 0xe002)],
    })
    draw(<DiscordOnboardingSettings title="Discord onboarding" />)

    fireEvent.keyDown(await screen.findByRole("combobox", { name: "Flag glyph" }), { key: "Enter" })
    expect(screen.getAllByRole("option").map((option) => option.textContent)).toEqual(["flag-at", "flag-de"])
    fireEvent.click(screen.getByRole("option", { name: "flag-de" }))
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "discord-bot/onboarding")).toEqual({ countries: [{ ...austria, glyph: "flag-de" }] })
  })

  it("starts a new region with the first network language and asks for its flag", async () => {
    const puts = backend({
      held: { "discord-bot/onboarding": { countries: [austria] }, "network/language-and-time": languages },
      glyphs: [glyph("flag-at", 0xe000)],
    })
    draw(<DiscordOnboardingSettings title="Discord onboarding" />)

    fireEvent.click(await screen.findByRole("button", { name: "Add country" }))
    await waitFor(() => expect(screen.getAllByRole("option")).toHaveLength(2))
    expect(screen.getByRole("combobox", { name: "Language" }).textContent).toBe("English")
    fireEvent.change(screen.getByLabelText("Key"), { target: { value: "de" } })
    fireEvent.change(screen.getByLabelText("Name"), { target: { value: "Germany" } })
    fireEvent.change(screen.getByLabelText("Discord emoji"), { target: { value: ":flag_de:" } })
    expect(within(savebar()).getByText("Flag glyph must not be empty.")).toBeTruthy()
    fireEvent.keyDown(screen.getByRole("combobox", { name: "Flag glyph" }), { key: "Enter" })
    fireEvent.click(await screen.findByRole("option", { name: "flag-at" }))
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "discord-bot/onboarding")).toEqual({
      countries: [
        austria,
        { key: "de", name: "Germany", zone: "Europe/Berlin", language: "en", emoji: ":flag_de:", glyph: "flag-at" },
      ],
    })
  })
})

describe("the Discord access topic", { timeout: 15_000 }, () => {
  it("names each language binding by its language", async () => {
    backend({
      held: {
        "discord-bot/access": { languages: [binding("en"), binding("de")] },
        "network/language-and-time": languages,
      },
    })
    draw(<DiscordAccessSettings title="Discord access" />)

    expect(await screen.findByRole("option", { name: /English/ })).toBeTruthy()
    expect(screen.getByRole("option", { name: /Deutsch/ })).toBeTruthy()
  })

  it("binds a network language that has no binding yet", async () => {
    const puts = backend({
      held: { "discord-bot/access": { languages: [binding("en")] }, "network/language-and-time": languages },
    })
    draw(<DiscordAccessSettings title="Discord access" />)

    fireEvent.click(await screen.findByRole("button", { name: "Bind Deutsch" }))
    fireEvent.change(await screen.findByLabelText("Role name"), { target: { value: "de role" } })
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "discord-bot/access")).toEqual({ languages: [binding("en"), binding("de")] })
  })

  it("removes the English binding like any other", async () => {
    const puts = backend({
      held: {
        "discord-bot/access": { languages: [binding("en"), binding("de")] },
        "network/language-and-time": languages,
      },
    })
    draw(<DiscordAccessSettings title="Discord access" />)

    fireEvent.click(await screen.findByRole("button", { name: "Remove English" }))
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "discord-bot/access")).toEqual({ languages: [binding("de")] })
  })
})
