import { describe, expect, it } from "vitest"

import type { GameData } from "@/lib/api"
import { words } from "@/lib/query-fixtures"
import {
  choiceFor,
  gameChoices,
  gameKey,
  guildChoices,
  namespaceOf,
  namespacesOf,
  registryOf,
  resolveGameReference,
  resolveObservedItem,
} from "@/lib/references"

const GAME: GameData = {
  version: "26.2",
  datapacks: ["vanilla"],
  registries: {
    item: [
      { id: "minecraft:spruce_log", text: "Spruce Log" },
      { id: "minecraft:oak_log", text: "Oak Log" },
      { id: "nordtal:coin" },
      { id: "minecraft:zombie_spawn_egg", text: "Zombie Spawn Egg" },
    ],
    entity_type: [{ id: "minecraft:zombie", text: "Zombie" }],
    statistic: [
      { id: "minecraft:mine_block", text: "Times Mined", subject: "block" },
      { id: "minecraft:jump", text: "Jumps" },
    ],
    advancement: [
      { id: "minecraft:story/root", text: "Minecraft", frame: "task", icon: "minecraft:grass_block" },
      { id: "minecraft:story/mine_stone", text: "Stone Age", parent: "minecraft:story/root", frame: "task" },
      {
        id: "minecraft:story/enter_the_nether",
        text: "We Need to Go Deeper",
        parent: "minecraft:story/root",
        frame: "goal",
        description: "Build, light and enter a Nether Portal",
      },
      { id: "minecraft:story/hidden_helper", parent: "minecraft:story/root" },
    ],
  },
  worlds: {},
  tags: { item: [{ id: "minecraft:logs", values: ["minecraft:oak_log", "minecraft:spruce_log"] }] },
  icons: { url: "/icons.png", columns: 32, slots: { "minecraft:oak_log": 0, "minecraft:zombie_spawn_egg": 1 } },
}

describe("gameKey", () => {
  it("reads a bare or upper-case name as the minecraft key and keeps another namespace", () => {
    expect(gameKey("OAK_LOG")).toBe("minecraft:oak_log")
    expect(gameKey(" minecraft:oak_log ")).toBe("minecraft:oak_log")
    expect(gameKey("nordtal:coin")).toBe("nordtal:coin")
    expect(gameKey("")).toBe("")
  })
})

describe("gameChoices", () => {
  it("offers a registry by name, with an icon only where the sheet has one", () => {
    const items = gameChoices(GAME, "item")
    expect(items.choices.map((choice) => choice.name)).toEqual(["Coin", "Oak Log", "Spruce Log", "Zombie Spawn Egg"])
    expect(items.choices.find((choice) => choice.id === "minecraft:oak_log")?.icon).toBe("minecraft:oak_log")
    expect(items.choices.find((choice) => choice.id === "minecraft:spruce_log")?.icon).toBeUndefined()
    expect(items.tags).toEqual(GAME.tags.item)
  })

  it("draws an advancement with its own slot before its icon item's", () => {
    const hero = { id: "minecraft:adventure/hero_of_the_village", frame: "challenge", icon: "minecraft:white_banner" }
    const game: GameData = {
      ...GAME,
      registries: {
        advancement: [hero, { id: "minecraft:adventure/plain", frame: "task", icon: "minecraft:white_banner" }],
      },
      icons: {
        url: "/icons.png",
        columns: 32,
        slots: { "minecraft:white_banner": 0, "minecraft:adventure/hero_of_the_village": 1 },
      },
    }
    const icons = gameChoices(game, "advancement").choices.map((choice) => [choice.id, choice.icon])
    expect(icons).toEqual([
      ["minecraft:adventure/hero_of_the_village", "minecraft:adventure/hero_of_the_village"],
      ["minecraft:adventure/plain", "minecraft:white_banner"],
    ])
  })

  it("draws a mob with its spawn egg", () => {
    expect(gameChoices(GAME, "entity_type").choices[0].icon).toBe("minecraft:zombie_spawn_egg")
  })

  it("offers advancements as their tree, only those with a display, with frame and description", () => {
    const tree = gameChoices(GAME, "advancement")
    expect(tree.tree).toBe(true)
    expect(tree.choices.map((choice) => [choice.name, choice.depth])).toEqual([
      ["Minecraft", 0],
      ["Stone Age", 1],
      ["We Need to Go Deeper", 1],
    ])
    expect(tree.choices[2]).toMatchObject({ frame: "goal", description: "Build, light and enter a Nether Portal" })
  })

  it("says why nothing is listed before any server exported", () => {
    expect(gameChoices(undefined, "item").unavailable).toBe("Game data has not been reported by any server yet.")
  })
})

describe("registryOf", () => {
  it("reads a subject's registry off the statistic beside it, and none for an untyped one", () => {
    const subject = { to: "SUBJECT", dependsOn: "statistic", optional: false } as const
    expect(registryOf(subject, GAME, "minecraft:mine_block")).toBe("block")
    expect(registryOf(subject, GAME, "MINE_BLOCK")).toBe("block")
    expect(registryOf(subject, GAME, "minecraft:jump")).toBeNull()
    expect(registryOf({ to: "ITEM", optional: false }, GAME)).toBe("item")
    expect(registryOf({ to: "DISCORD_CHANNEL", optional: false }, GAME)).toBeNull()
  })
})

describe("choiceFor", () => {
  it("finds a value written as a bare name, and nothing for an id nobody lists", () => {
    const items = gameChoices(GAME, "item").choices
    expect(choiceFor(items, "OAK_LOG")?.id).toBe("minecraft:oak_log")
    expect(choiceFor(items, "minecraft:gone")).toBeUndefined()
  })
})

describe("guildChoices", () => {
  it("leaves categories out and marks voice channels", () => {
    const channels = guildChoices({
      available: true,
      entries: [
        { id: "1", name: "Talk", type: 4 },
        { id: "2", name: "general", type: 0 },
        { id: "3", name: "Lounge", type: 2 },
      ],
    })
    expect(channels.choices).toEqual([
      { id: "2", name: "general", channel: "text" },
      { id: "3", name: "Lounge", channel: "voice" },
    ])
  })

  it("includes only categories for DISCORD_CATEGORY and only text and announcement channels for DISCORD_TEXT_CHANNEL", () => {
    const guild = {
      available: true,
      entries: [
        { id: "1", name: "Community", type: 4 },
        { id: "2", name: "general", type: 0 },
        { id: "3", name: "Lounge", type: 2 },
        { id: "4", name: "news", type: 5 },
        { id: "5", name: "Stage", type: 13 },
        { id: "6", name: "ideas", type: 15 },
        { id: "7", name: "media", type: 16 },
      ],
    }
    expect(guildChoices(guild, "DISCORD_CATEGORY").choices).toEqual([{ id: "1", name: "Community" }])
    expect(guildChoices(guild, "DISCORD_TEXT_CHANNEL").choices).toEqual([
      { id: "2", name: "general", channel: "text" },
      { id: "4", name: "news", channel: "text" },
    ])
  })

  it("passes on why the guild cannot be listed", () => {
    expect(guildChoices({ available: false, reason: words("no bot token"), entries: [] }).unavailable).toBe(
      "no bot token",
    )
  })
})

describe("namespacesOf", () => {
  it("puts minecraft first", () => {
    expect(namespacesOf(gameChoices(GAME, "item").choices)).toEqual(["minecraft", "nordtal"])
  })
})

describe("resolveGameReference and block icons", () => {
  const SCOPED: GameData = {
    version: "26.2",
    datapacks: ["vanilla"],
    registries: GAME.registries,
    tags: GAME.tags,
    worlds: {},
    icons: {
      url: "/icons.png",
      columns: 32,
      slots: {
        "minecraft:oak_log": 0,
        "minecraft:water": 1,
        "block:minecraft:water": 2,
      },
    },
    servers: {
      smp: {
        version: "26.2",
        datapacks: ["vanilla"],
        registries: {
          item: [{ id: "minecraft:oak_log", text: "Oak Log" }],
          block: [{ id: "minecraft:water", text: "Water" }],
          statistic: [{ id: "minecraft:mine_block", text: "Times Mined", subject: "block" }],
          advancement: [
            { id: "minecraft:story/root", text: "Minecraft", frame: "task" },
            { id: "minecraft:recipes/decorations/torch" },
          ],
          enchantment: [],
          biome: [{ id: "minecraft:plains", text: "Plains" }],
        },
        tags: {},
        completeRegistries: ["item", "block", "statistic", "advancement", "enchantment"],
      },
    },
  }

  it("prefers registry-qualified block slots over item slots", () => {
    const blockChoices = gameChoices(SCOPED, "block", [], "smp")
    expect(blockChoices.choices.find((entry) => entry.id === "minecraft:water")?.icon).toBe("block:minecraft:water")
  })

  it("distinguishes absent, partial and complete empty registries on typed references", () => {
    const emptyComplete = resolveGameReference({
      reference: { to: "ENCHANTMENT", optional: false },
      value: "minecraft:sharpness",
      game: SCOPED,
      service: "smp",
      mode: "typed",
    })
    expect(emptyComplete.status).toBe("unknown")
    expect(emptyComplete.label).toBe("minecraft:sharpness")
    expect(emptyComplete.warning).toContain("minecraft:sharpness")

    const partial = resolveGameReference({
      reference: { to: "BIOME", optional: false },
      value: "minecraft:desert",
      game: SCOPED,
      service: "smp",
      mode: "typed",
    })
    expect(partial.status).toBe("unresolved")
    expect(partial.warning).toBeUndefined()
    expect(partial.label).toBe("Desert")

    const absentRegistry = resolveGameReference({
      reference: { to: "MOB_EFFECT", optional: false },
      value: "minecraft:speed",
      game: SCOPED,
      service: "smp",
      mode: "typed",
    })
    expect(absentRegistry.status).toBe("unresolved")
    expect(absentRegistry.warning).toBeUndefined()
  })

  it("never warns for unsupported services, version mismatches, or observed stacks", () => {
    const wrongService = resolveGameReference({
      reference: { to: "ITEM", optional: false },
      value: "custom:relic",
      game: SCOPED,
      service: "hunger-games",
      mode: "typed",
    })
    expect(wrongService.status).toBe("unresolved")
    expect(wrongService.warning).toBeUndefined()
    expect(wrongService.namespace).toBe("custom")

    const wrongVersion = resolveGameReference({
      reference: { to: "ITEM", optional: false },
      value: "custom:relic",
      game: SCOPED,
      service: "smp",
      expectedVersion: "26.3",
      mode: "typed",
    })
    expect(wrongVersion.status).toBe("unresolved")
    expect(wrongVersion.warning).toBeUndefined()

    const unscopedWithServers = resolveGameReference({
      reference: { to: "ITEM", optional: false },
      value: "custom:relic",
      game: SCOPED,
      mode: "typed",
    })
    expect(unscopedWithServers.status).toBe("unresolved")
    expect(unscopedWithServers.warning).toBeUndefined()

    const unscopedUnionOnly = resolveGameReference({
      reference: { to: "ITEM", optional: false },
      value: "custom:relic",
      game: GAME,
      mode: "typed",
    })
    expect(unscopedUnionOnly.status).toBe("unresolved")
    expect(unscopedUnionOnly.warning).toBeUndefined()

    const observed = resolveObservedItem("custom:relic", SCOPED, { service: "smp", customName: "Ancient Blade" })
    expect(observed.status).toBe("unresolved")
    expect(observed.warning).toBeUndefined()
    expect(observed.label).toBe("Ancient Blade")
    expect(observed.baseName).toBe("Relic")
    expect(observed.namespace).toBe("custom")
  })

  it("keeps recipe advancements valid in unfiltered existence even when omitted from picker choices", () => {
    const choices = gameChoices(SCOPED, "advancement", [], "smp")
    expect(choices.choices.map((entry) => entry.id)).toEqual(["minecraft:story/root"])

    const recipe = resolveGameReference({
      reference: { to: "ADVANCEMENT", optional: false },
      value: "minecraft:recipes/decorations/torch",
      game: SCOPED,
      service: "smp",
      mode: "typed",
    })
    expect(recipe.status).toBe("known")
    expect(recipe.label).toBe("Torch")
    expect(recipe.warning).toBeUndefined()
  })

  it("resolves contextual statistic subjects against the scoped server and keeps custom names over unknown IDs", () => {
    const subjectRef = { to: "SUBJECT", dependsOn: "statistic", optional: false } as const
    const validSubject = resolveGameReference({
      reference: subjectRef,
      value: "minecraft:water",
      sibling: "minecraft:mine_block",
      game: SCOPED,
      service: "smp",
      mode: "typed",
    })
    expect(validSubject.status).toBe("known")
    expect(validSubject.icon).toBe("block:minecraft:water")

    const unknownStatSubject = resolveGameReference({
      reference: subjectRef,
      value: "minecraft:water",
      sibling: "minecraft:unknown_stat",
      game: SCOPED,
      service: "smp",
      mode: "typed",
    })
    expect(unknownStatSubject.status).toBe("unresolved")
    expect(unknownStatSubject.warning).toBeUndefined()

    const customNamedUnknown = resolveGameReference({
      reference: { to: "ITEM", optional: false },
      value: "custom:lost_blade",
      game: SCOPED,
      service: "smp",
      mode: "typed",
      customName: "Frostbite",
    })
    expect(customNamedUnknown.status).toBe("unknown")
    expect(customNamedUnknown.label).toBe("Frostbite")
    expect(customNamedUnknown.raw).toBe("custom:lost_blade")
    expect(namespaceOf("minecraft:oak_log")).toBeUndefined()
    expect(namespaceOf("custom:lost_blade")).toBe("custom")
  })
})
