import { waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it } from "vitest"

import { DiscordAccessSettings } from "@/components/steward/settings-topics/discord-access"
import { DuelsSettings } from "@/components/steward/settings-topics/duels"
import { HungerGamesSettings } from "@/components/steward/settings-topics/hunger-games"
import { SpawnSettings } from "@/components/steward/settings-topics/spawn"
import { backend, draw, resetTopics } from "@/components/steward/settings-topics/topic-fixtures"
import { fieldId } from "@/lib/setting-groups"

afterEach(resetTopics)

describe("list-leaf fieldId anchors", { timeout: 15_000 }, () => {
  it("exposes and highlights the protected-areas list anchor on Spawn", async () => {
    backend()
    const id = fieldId("smp/spawn", "protected-areas")
    draw(<SpawnSettings title="Spawn" focus={id} />)

    await waitFor(() => {
      const target = document.getElementById(id)
      expect(target).not.toBeNull()
      expect(target?.getAttribute("data-field-highlight")).toBe("true")
    })
  })

  it("exposes and highlights negotiation-area and arena list anchors on Duels", async () => {
    backend({ held: { "smp/duels": { "duel-kits": [] } } })
    const negId = fieldId("smp/duels", "negotiation-area")
    const arenaId = fieldId("smp/duels", "arena")
    const { rerender } = draw(<DuelsSettings title="Duels" focus={negId} />)

    await waitFor(() => {
      expect(document.getElementById(negId)?.getAttribute("data-field-highlight")).toBe("true")
      expect(document.getElementById(arenaId)).not.toBeNull()
    })

    rerender(<DuelsSettings title="Duels" focus={arenaId} />)
    await waitFor(() => {
      expect(document.getElementById(arenaId)?.getAttribute("data-field-highlight")).toBe("true")
    })
  })

  it("exposes and highlights the refill-tiers list anchor on Hunger Games", async () => {
    backend()
    const id = fieldId("hunger-games/config", "refill-tiers")
    draw(<HungerGamesSettings title="Hunger Games" focus={id} />)

    await waitFor(() => {
      const target = document.getElementById(id)
      expect(target).not.toBeNull()
      expect(target?.getAttribute("data-field-highlight")).toBe("true")
    })
  })

  it("exposes and highlights the languages list anchor on Discord access", async () => {
    backend()
    const id = fieldId("discord-bot/access", "languages")
    draw(<DiscordAccessSettings title="Access & channels" focus={id} />)

    await waitFor(() => {
      const target = document.getElementById(id)
      expect(target).not.toBeNull()
      expect(target?.getAttribute("data-field-highlight")).toBe("true")
    })
  })
})
