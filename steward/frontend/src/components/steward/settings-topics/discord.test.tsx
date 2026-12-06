import { fireEvent, screen, waitFor, within } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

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

    fireEvent.keyDown(await screen.findByRole("combobox", { name: "Player language" }), { key: "Enter" })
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

    fireEvent.keyDown(await screen.findByRole("combobox", { name: "In-game flag" }), { key: "Enter" })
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

    fireEvent.click(await screen.findByRole("button", { name: "Add region" }))
    await waitFor(() => expect(screen.getAllByRole("option")).toHaveLength(2))
    expect(screen.getByRole("combobox", { name: "Player language" }).textContent).toBe("English")
    fireEvent.change(screen.getByLabelText("Region code"), { target: { value: "de" } })
    fireEvent.change(screen.getByLabelText("Region name"), { target: { value: "Germany" } })
    fireEvent.change(screen.getByLabelText("Discord emoji"), { target: { value: ":flag_de:" } })
    expect(within(savebar()).getByText("In-game flag must not be empty.")).toBeTruthy()
    fireEvent.keyDown(screen.getByRole("combobox", { name: "In-game flag" }), { key: "Enter" })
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

  it("selects the country a focus jump names and focuses its control", async () => {
    const germany = { ...austria, key: "de", name: "Germany", emoji: ":flag_de:", glyph: "flag-de" }
    backend({
      held: { "discord-bot/onboarding": { countries: [austria, germany] }, "network/language-and-time": languages },
      glyphs: [glyph("flag-at", 0xe000), glyph("flag-de", 0xe001)],
    })
    draw(<DiscordOnboardingSettings title="Discord onboarding" focus="discord-bot/onboarding:countries.1.name" />)

    const name = await screen.findByLabelText<HTMLInputElement>("Region name")
    await waitFor(() => expect(name.value).toBe("Germany"))
    await waitFor(() => expect(document.activeElement).toBe(name))
  })

  it("retries pending focus on a country glyph field once the glyph query finishes loading", async () => {
    const germany = { ...austria, key: "de", name: "Germany", emoji: ":flag_de:", glyph: "flag-de" }
    backend({
      held: { "discord-bot/onboarding": { countries: [austria, germany] }, "network/language-and-time": languages },
      glyphs: [glyph("flag-at", 0xe000), glyph("flag-de", 0xe001)],
    })
    let releaseGlyphs!: () => void
    const glyphsGate = new Promise<void>((resolve) => {
      releaseGlyphs = resolve
    })
    const origFetch = globalThis.fetch
    vi.stubGlobal("fetch", async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.pathname : input.url
      if (url === "/glyphs/manifest.json") await glyphsGate
      return origFetch(input, init)
    })

    draw(<DiscordOnboardingSettings title="Discord onboarding" focus="discord-bot/onboarding:countries.1.glyph" />)
    await screen.findByLabelText("Region name")
    // Allow initial animation frames to elapse while glyphs are still loading.
    await new Promise((resolve) => window.setTimeout(resolve, 40))
    expect(document.getElementById("discord-bot/onboarding:countries.1.glyph")).toBeNull()

    releaseGlyphs()
    const trigger = await screen.findByRole("combobox", { name: "In-game flag" })
    await waitFor(() => expect(document.activeElement).toBe(trigger))
  })

  it("still focuses the country glyph field if a first animation frame is cancelled before firing", async () => {
    const germany = { ...austria, key: "de", name: "Germany", emoji: ":flag_de:", glyph: "flag-de" }
    backend({
      held: { "discord-bot/onboarding": { countries: [austria, germany] }, "network/language-and-time": languages },
      glyphs: [glyph("flag-at", 0xe000), glyph("flag-de", 0xe001)],
    })
    const { rerender } = draw(
      <DiscordOnboardingSettings title="Discord onboarding" focus="discord-bot/onboarding:countries.1.glyph" />,
    )
    const trigger = await screen.findByRole("combobox", { name: "In-game flag" })
    await waitFor(() => expect(document.activeElement).toBe(trigger))

    // Blur and re-trigger focus with an unrelated prop change before rAF fires.
    trigger.blur()
    rerender(<DiscordOnboardingSettings title="Discord onboarding" focus="discord-bot/onboarding:countries.0.glyph" />)
    rerender(<DiscordOnboardingSettings title="Discord onboarding" focus="discord-bot/onboarding:countries.1.glyph" />)
    await waitFor(() => expect(document.activeElement).toBe(screen.getByRole("combobox", { name: "In-game flag" })))
  })
})

describe("the Discord access topic", { timeout: 15_000 }, () => {
  it("switches between the network languages in their order and offers no free tag entry", async () => {
    backend({
      held: {
        "discord-bot/access": { languages: [binding("de"), binding("en")] },
        "network/language-and-time": languages,
      },
    })
    draw(<DiscordAccessSettings title="Discord access" />)

    const english = await screen.findByRole("radio", { name: /English/ })
    const german = screen.getByRole("radio", { name: /Deutsch/ })
    expect(english.compareDocumentPosition(german) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(screen.queryByRole("button", { name: "Add" })).toBeNull()
    expect(screen.queryByLabelText("Tag")).toBeNull()
    expect(screen.queryByRole("button", { name: "Remove English" })).toBeNull()
    fireEvent.click(german)
    expect((await screen.findByLabelText<HTMLInputElement>("Language role")).value).toBe("de role")
  })

  it("binds a network language that has no binding yet", async () => {
    const puts = backend({
      held: { "discord-bot/access": { languages: [binding("en")] }, "network/language-and-time": languages },
    })
    draw(<DiscordAccessSettings title="Discord access" />)

    fireEvent.click(await screen.findByRole("radio", { name: /Deutsch.*Not set up/ }))
    fireEvent.click(await screen.findByRole("button", { name: "Bind Deutsch" }))
    fireEvent.change(await screen.findByLabelText("Language role"), { target: { value: "de role" } })
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "discord-bot/access")).toEqual({ languages: [binding("en"), binding("de")] })
  })

  it("removes a stored binding for a language the network does not speak", async () => {
    const puts = backend({
      held: {
        "discord-bot/access": { languages: [binding("en"), binding("de"), binding("fr")] },
        "network/language-and-time": languages,
      },
    })
    draw(<DiscordAccessSettings title="Discord access" />)

    fireEvent.click(await screen.findByRole("radio", { name: /Français/ }))
    expect(await screen.findByText("fr role")).toBeTruthy()
    fireEvent.click(await screen.findByRole("button", { name: "Remove Français" }))
    fireEvent.click(within(savebar()).getByRole("button", { name: "Save" }))

    await waitFor(() => expect(puts).toHaveLength(1))
    expect(changesOf(puts, "discord-bot/access")).toEqual({ languages: [binding("en"), binding("de")] })
  })

  it("selects the language binding a focus jump names and focuses its control", async () => {
    backend({
      held: {
        "discord-bot/access": { languages: [binding("en"), { ...binding("de"), emoji: ":de:" }] },
        "network/language-and-time": languages,
      },
    })
    draw(<DiscordAccessSettings title="Discord access" focus="discord-bot/access:languages.1.emoji" />)

    const emoji = await screen.findByLabelText<HTMLInputElement>("Language picker emoji")
    await waitFor(() => expect(emoji.value).toBe(":de:"))
    await waitFor(() => expect(document.activeElement).toBe(emoji))
    expect(screen.getByRole("group", { name: "Discord picker preview" }).textContent).toContain(":de:")
    expect(screen.getByRole("group", { name: "Discord picker preview" }).textContent).toContain("Deutsch")
  })

  it("treats extra tags as legacy with dependent regions even before removal from network languages and skips empty dl", async () => {
    const france = { ...austria, key: "fr", name: "France", language: "fr" }
    const emptyFr = { ...binding("fr"), "role-name": "" }
    backend({
      held: {
        "discord-bot/access": { languages: [binding("en"), binding("de"), emptyFr] },
        "discord-bot/onboarding": { countries: [austria, france] },
        "network/language-and-time": { languages: ["en", "de", "fr"] },
      },
    })
    draw(<DiscordAccessSettings title="Discord access" />)

    fireEvent.click(await screen.findByRole("radio", { name: /Français/ }))
    expect(await screen.findByText("Used by regions: France.")).toBeTruthy()
    expect(screen.getByRole("button", { name: "Remove Français" })).toBeTruthy()
    expect(document.querySelector("dl")).toBeNull()
  })

  it("focuses and highlights read-only extra-language fields and falls back to the binding summary for empty fields", async () => {
    const france = { ...austria, key: "fr", name: "France", language: "fr" }
    backend({
      held: {
        "discord-bot/access": { languages: [binding("en"), binding("de"), binding("fr")] },
        "discord-bot/onboarding": { countries: [austria, france] },
        "network/language-and-time": languages,
      },
    })
    const { rerender } = draw(
      <DiscordAccessSettings title="Discord access" focus="discord-bot/access:languages.2.role-name" />,
    )

    const roleEl = await waitFor(() => {
      const el = document.getElementById("discord-bot/access:languages.2.role-name")
      if (el === null) throw new Error("not mounted")
      return el
    })
    await waitFor(() => expect(document.activeElement).toBe(roleEl))
    expect(roleEl.getAttribute("data-field-highlight")).toBe("true")
    expect(screen.getByText("Used by regions: France.")).toBeTruthy()

    rerender(<DiscordAccessSettings title="Discord access" focus="discord-bot/access:languages.2.emoji" />)
    await waitFor(() => {
      const summary = document.querySelector<HTMLElement>('[data-field-ids~="discord-bot/access:languages.2.emoji"]')
      expect(summary).not.toBeNull()
      expect(document.activeElement).toBe(summary)
      expect(summary?.getAttribute("data-field-highlight")).toBe("true")
    })
  })
})
