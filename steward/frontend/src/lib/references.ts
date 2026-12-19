import type {
  ConfigReference,
  GameData,
  GameEntry,
  GameIcons,
  GameTag,
  GuildList,
  GuildRoleList,
  PersonIdentity,
  ReferenceKind,
} from "@/lib/api"
import { choice, message, t } from "@/lib/texts"
import { sentenceOf } from "@/lib/words"
import { type WorldRoles, worldIconFor } from "@/lib/world-roles"

/**
 * What a setting's value names, read against the game catalogue or the guild. Nothing here refuses a value: the game checks it, and an unlisted id is shown as unknown and never replaced.
 */

/**
 * One thing that a picker offers: the value it writes, the name it shows, and where it hangs in a tree.
 */
export type Choice = {
  id: string
  name: string
  icon?: string
  depth?: number
  /**
   * An advancement's frame (`task`, `goal` or `challenge`) and the line under its tooltip title.
   */
  frame?: string
  description?: string
  channel?: "text" | "voice"
}

export type Choices = {
  choices: Choice[]
  tags: GameTag[]
  /** A choice without an item is drawn with the registry's generic icon. */
  registry?: string
  tree: boolean
  /** Set when nothing can be listed. The value is then typed. */
  unavailable?: string
}

/** One server's unfiltered catalogue scope used to verify existence separately from selectable picker choices. */
export type ScopedCatalogue = {
  version?: string
  registries: Record<string, GameEntry[]>
  tags: Record<string, GameTag[]>
  completeRegistries: ReadonlySet<string>
  /** True only when the target service's own catalogue is present and matches expectedVersion when supplied. */
  authoritative: boolean
}

export type ReferenceMode = "typed" | "observed"
export type ReferenceStatus = "known" | "unknown" | "unresolved"

export type ResolvedGameReference = {
  /** Exact stored or observed raw identifier, never normalized or rewritten. */
  raw: string
  /** Normalized catalogue lookup key (`minecraft:` default namespace, lower case). */
  key: string
  registry: string | null
  status: ReferenceStatus
  /** Primary display label: custom name, else catalogue name or friendly fallback, or preserved raw ID when confirmed unknown. */
  label: string
  /** Underlying catalogue or friendly name, kept separate when a custom name overrides `label`. */
  baseName: string
  /** Non-vanilla namespace when present (omitted for `minecraft`). */
  namespace?: string
  /** Unfiltered catalogue entry when found. */
  entry?: GameEntry
  /** Atlas icon slot key when present in the icon sheet. */
  icon?: string
  /** Plain-language explanation when `status === "unknown"`. */
  warning?: string
}

const MINECRAFT = "minecraft:"

const REGISTRY: Partial<Record<ReferenceKind, string>> = {
  ITEM: "item",
  BLOCK: "block",
  ENTITY_TYPE: "entity_type",
  ADVANCEMENT: "advancement",
  STATISTIC: "statistic",
  ENCHANTMENT: "enchantment",
  BIOME: "biome",
  MOB_EFFECT: "mob_effect",
  SOUND_EVENT: "sound_event",
  DAMAGE_TYPE: "damage_type",
}

/** The kinds that name no game registry, so the catalogue is not fetched for them. */
const NOT_GAME = new Set<ReferenceKind>([
  "COLOUR",
  "DISCORD_CHANNEL",
  "DISCORD_TEXT_CHANNEL",
  "DISCORD_CATEGORY",
  "DISCORD_ROLE",
  "DISCORD_ROLE_NAME",
  "DISCORD_USER",
])

export function isGameReference(reference: ConfigReference): boolean {
  return !NOT_GAME.has(reference.to)
}

export function isColour(reference: ConfigReference | undefined): boolean {
  return reference?.to === "COLOUR"
}

/**
 * Returns the key under which the catalogue files a value: lower case, with `minecraft` where it names no namespace.
 */
export function gameKey(value: string): string {
  const trimmed = value.trim().toLowerCase()
  return trimmed === "" || trimmed.includes(":") ? trimmed : MINECRAFT + trimmed
}

/** Returns the non-vanilla namespace of a reference key, or undefined for vanilla or blank values. */
export function namespaceOf(value: string): string | undefined {
  const key = gameKey(value)
  const colon = key.indexOf(":")
  if (colon <= 0) return undefined
  const namespace = key.slice(0, colon)
  return namespace === "minecraft" ? undefined : namespace
}

/** `minecraft:oak_log` reads "Oak log" where the game names it nowhere. */
export function nameOfId(id: string): string {
  const path = id.slice(id.indexOf(":") + 1)
  return sentenceOf(path.slice(path.lastIndexOf("/") + 1).split(/[_.]+/)) || id
}

/** Returns the target server's catalogue scope when available, and whether it can authoritatively confirm unknown IDs. */
export function scopedCatalogue(
  game: GameData | undefined,
  service?: string,
  expectedVersion?: string,
): ScopedCatalogue {
  if (!game) {
    return { registries: {}, tags: {}, completeRegistries: new Set(), authoritative: false }
  }
  if (service === undefined || service === "network") {
    return {
      version: game.version,
      registries: game.registries,
      tags: game.tags,
      completeRegistries: new Set(),
      authoritative: false,
    }
  }
  if (game.servers !== undefined) {
    const server = game.servers[service]
    if (server !== undefined) {
      const versionMatches = expectedVersion === undefined || server.version === expectedVersion
      return {
        version: server.version,
        registries: server.registries,
        tags: server.tags,
        completeRegistries: new Set(server.completeRegistries),
        authoritative: versionMatches,
      }
    }
    return { registries: {}, tags: {}, completeRegistries: new Set(), authoritative: false }
  }
  const versionMatches = expectedVersion === undefined || game.version === expectedVersion
  return {
    version: game.version,
    registries: game.registries,
    tags: game.tags,
    completeRegistries: new Set(Object.keys(game.registries)),
    authoritative: game.version !== undefined && versionMatches,
  }
}

/**
 * Returns the registry that a reference reads, or none. A statistic's subject is the registry that the statistic counts, read from its sibling's value.
 */
export function registryOf(
  reference: ConfigReference,
  game: GameData | undefined,
  sibling?: string,
  service?: string,
  expectedVersion?: string,
): string | null {
  if (reference.to !== "SUBJECT") return REGISTRY[reference.to] ?? null
  if (!game || !sibling) return null
  const scoped = scopedCatalogue(game, service, expectedVersion)
  const statistic = (scoped.registries.statistic ?? []).find((entry) => entry.id === gameKey(sibling))
  return statistic?.subject ?? null
}

/**
 * Returns whether a reference has nothing to name for its sibling's value, such as the subject of a statistic kept per nothing. Before the catalogue arrives this is not known, so the field stays.
 */
export function namesNothing(
  reference: ConfigReference,
  game: GameData | undefined,
  sibling?: string,
  service?: string,
  expectedVersion?: string,
): boolean {
  if (reference.to !== "SUBJECT") return false
  const scoped = scopedCatalogue(game, service, expectedVersion)
  return scoped.version !== undefined && registryOf(reference, game, sibling, service, expectedVersion) === null
}

/**
 * Returns the slot that stands for an entry: registry-qualified block slot before item slot for blocks, its own id for an item or patterned advancement, else its icon item or egg.
 */
function iconOf(registry: string, entry: GameEntry, items: ReadonlySet<string>): string | undefined {
  const candidates =
    registry === "block"
      ? [`block:${entry.id}`, entry.id]
      : registry === "advancement"
        ? [entry.id, entry.icon]
        : registry === "entity_type"
          ? [`${entry.id}_spawn_egg`]
          : registry === "enchantment"
            ? [`${MINECRAFT}enchanted_book`]
            : [entry.id]
  return candidates.find((id): id is string => id !== undefined && items.has(id))
}

/** Returns the atlas slot key for a registry entry or raw identifier when the icon sheet carries one. */
export function iconSlotFor(
  registry: string | null,
  id: string,
  entry: GameEntry | undefined,
  icons: GameIcons | undefined,
): string | undefined {
  if (!icons) return undefined
  const slots = new Set(Object.keys(icons.slots))
  if (registry !== null && entry !== undefined) return iconOf(registry, entry, slots)
  const key = gameKey(id)
  if (!key) return undefined
  const candidates =
    registry === "block"
      ? [`block:${key}`, key]
      : registry === "entity_type"
        ? [`${key}_spawn_egg`]
        : registry === "enchantment"
          ? [`${MINECRAFT}enchanted_book`]
          : [key]
  return candidates.find((candidate) => slots.has(candidate))
}

/**
 * Resolves a Minecraft reference against the scoped unfiltered catalogue.
 * Only typed configuration references backed by a complete, version-matched server registry can produce `unknown`.
 */
export function resolveGameReference({
  reference,
  value,
  game,
  service,
  expectedVersion,
  sibling,
  mode = "typed",
  customName,
}: {
  reference: ConfigReference
  value: string
  game: GameData | undefined
  service?: string
  expectedVersion?: string
  sibling?: string
  mode?: ReferenceMode
  customName?: string
}): ResolvedGameReference {
  const raw = value
  const key = gameKey(raw)
  const namespace = namespaceOf(key)
  const scoped = scopedCatalogue(game, service, expectedVersion)
  const registry = registryOf(reference, game, sibling, service, expectedVersion)
  const entry =
    registry !== null && key !== ""
      ? (scoped.registries[registry] ?? []).find((candidate) => candidate.id === key)
      : undefined
  const baseName = entry ? nameOf(entry) : key ? nameOfId(key) : raw
  const trimmedCustom = customName?.trim() || undefined
  const icon = iconSlotFor(registry, key, entry, game?.icons)

  if (entry !== undefined) {
    return {
      raw,
      key,
      registry,
      status: "known",
      label: trimmedCustom ?? baseName,
      baseName,
      namespace,
      entry,
      icon,
    }
  }

  const confirmedUnknown =
    mode === "typed" &&
    raw.trim() !== "" &&
    scoped.authoritative &&
    registry !== null &&
    scoped.completeRegistries.has(registry)

  if (confirmedUnknown) {
    const registryName = t("steward.settings.reference-registry", { registry: choice(registry) })
    return {
      raw,
      key,
      registry,
      status: "unknown",
      label: trimmedCustom ?? raw,
      baseName,
      namespace,
      icon,
      warning: t("steward.settings.unknown-reference", { id: raw, registry: registryName }),
    }
  }

  return {
    raw,
    key,
    registry,
    status: "unresolved",
    label: trimmedCustom ?? baseName,
    baseName,
    namespace,
    icon,
  }
}

/** Resolves an observed item stack (inventory, Duel/Wheel capture, NPC equipment) without emitting unknown warnings. */
export function resolveObservedItem(
  item: string,
  game: GameData | undefined,
  options?: { service?: string; customName?: string },
): ResolvedGameReference {
  return resolveGameReference({
    reference: { to: "ITEM", optional: true },
    value: item,
    game,
    service: options?.service,
    mode: "observed",
    customName: options?.customName,
  })
}

/** Resolves an observed enchantment ID to its catalogue display name or friendly fallback without emitting a warning. */
export function resolveObservedEnchantment(
  id: string,
  game: GameData | undefined,
  service?: string,
): ResolvedGameReference {
  return resolveGameReference({
    reference: { to: "ENCHANTMENT", optional: true },
    value: id,
    game,
    service,
    mode: "observed",
  })
}

function isRecipeAdvancement(id: string): boolean {
  const colon = id.indexOf(":")
  const path = colon >= 0 ? id.slice(colon + 1) : id
  return path.startsWith("recipes/")
}

/**
 * Returns an advancement tree flattened in order, with children under their parents. Only non-recipe advancements with a display are in it.
 */
function advancementTree(entries: GameEntry[], items: ReadonlySet<string>): Choice[] {
  const shown = entries.filter((entry) => entry.frame !== undefined && !isRecipeAdvancement(entry.id))
  const ids = new Set(shown.map((entry) => entry.id))
  const children = new Map<string, GameEntry[]>()
  const roots: GameEntry[] = []
  for (const entry of shown) {
    if (entry.parent && ids.has(entry.parent)) {
      const siblings = children.get(entry.parent) ?? []
      siblings.push(entry)
      children.set(entry.parent, siblings)
    } else {
      roots.push(entry)
    }
  }
  const out: Choice[] = []
  const walk = (entry: GameEntry, depth: number) => {
    out.push({
      id: entry.id,
      name: nameOf(entry),
      icon: iconOf("advancement", entry, items),
      depth,
      frame: entry.frame,
      description: entry.description?.trim() || undefined,
    })
    for (const child of (children.get(entry.id) ?? []).toSorted(byName)) walk(child, depth + 1)
  }
  for (const root of roots.toSorted(byName)) walk(root, 0)
  return out
}

function byName(a: GameEntry, b: GameEntry): number {
  return nameOf(a).localeCompare(nameOf(b))
}

function nameOf(entry: GameEntry): string {
  return entry.text?.trim() || nameOfId(entry.id)
}

export function gameChoices(
  game: GameData | undefined,
  registry: string | null,
  except: string[] = [],
  service?: string,
  expectedVersion?: string,
): Choices {
  const scoped = scopedCatalogue(game, service, expectedVersion)
  if (!scoped.version)
    return {
      choices: [],
      tags: [],
      tree: false,
      unavailable: t("steward.settings.no-game-data"),
    }
  if (registry === null) return { choices: [], tags: [], tree: false }
  const left = new Set(except.map(gameKey))
  const entries = (scoped.registries[registry] ?? []).filter((entry) => !left.has(entry.id))
  const items = new Set(Object.keys(game?.icons?.slots ?? {}))
  const tags = scoped.tags[registry] ?? []
  if (registry === "advancement")
    return {
      choices: advancementTree(entries, items),
      tags,
      tree: true,
      registry,
    }
  const choices = entries
    .map((entry) => ({
      id: entry.id,
      name: nameOf(entry),
      icon: iconOf(registry, entry, items),
    }))
    .toSorted((a, b) => a.name.localeCompare(b.name))
  return { choices, tags, tree: false, registry }
}

/**
 * Returns the worlds `service` reported at its last start. A world is named as the server names it, with no
 * namespace, and drawn by the block of its role among `roles`; the list stays as it was while the server is down.
 */
export function worldChoices(game: GameData | undefined, service: string | undefined, roles: WorldRoles = {}): Choices {
  const worlds = service === undefined ? undefined : game?.worlds[service]
  if (!worlds?.length)
    return {
      choices: [],
      tags: [],
      tree: false,
      unavailable: t("steward.settings.no-worlds", { service: service ?? "" }),
    }
  return {
    choices: worlds.map((world) => ({ id: world, name: world, icon: worldIconFor(world, roles) })),
    tags: [],
    tree: false,
  }
}

/** Discord channel types that accept messages via JDA `MessageChannel` (guild text and announcement channels). */
const DISCORD_TEXT_CHANNEL_TYPES = new Set([0, 5])

export function guildChoices(
  list: GuildList | undefined,
  kind: "DISCORD_CHANNEL" | "DISCORD_TEXT_CHANNEL" | "DISCORD_CATEGORY" = "DISCORD_CHANNEL",
): Choices {
  if (!list)
    return {
      choices: [],
      tags: [],
      tree: false,
      unavailable: t("steward.failure.loading"),
    }
  if (!list.available)
    return {
      choices: [],
      tags: [],
      tree: false,
      unavailable: list.reason ? message(list.reason) : t("steward.said.guild-not-listed"),
    }
  const choices = list.entries
    .filter((entry) => {
      if (kind === "DISCORD_CATEGORY") return entry.type === 4
      if (kind === "DISCORD_TEXT_CHANNEL") return DISCORD_TEXT_CHANNEL_TYPES.has(entry.type)
      return entry.type !== 4
    })
    .map((entry): Choice => {
      if (entry.type === 4) return { id: entry.id, name: entry.name }
      const voice = entry.type === 2 || entry.type === 13
      return {
        id: entry.id,
        name: entry.name,
        channel: voice ? "voice" : "text",
      }
    })
  return { choices, tags: [], tree: false }
}

export function guildRoleChoices(list: GuildRoleList | undefined, storeName: boolean): Choices {
  if (!list)
    return {
      choices: [],
      tags: [],
      tree: false,
      unavailable: t("steward.failure.loading"),
    }
  if (!list.available)
    return {
      choices: [],
      tags: [],
      tree: false,
      unavailable: list.reason ? message(list.reason) : t("steward.said.guild-roles-not-listed"),
    }
  return {
    choices: storeName
      ? Array.from(new Set(list.entries.map((entry) => entry.name)), (name) => ({ id: name, name }))
      : list.entries.filter((entry) => entry.assignable).map((entry) => ({ id: entry.id, name: entry.name })),
    tags: [],
    tree: false,
  }
}

export function peopleChoices(people: readonly PersonIdentity[] | undefined): Choices {
  if (!people)
    return {
      choices: [],
      tags: [],
      tree: false,
      unavailable: t("steward.failure.loading"),
    }
  const choices = people.map((person) => ({
    id: person.discordId,
    name: person.discordDisplayName ?? person.discordUsername ?? person.mcName ?? person.discordId,
  }))
  return {
    choices: choices.toSorted((a, b) => a.name.localeCompare(b.name)),
    tags: [],
    tree: false,
  }
}

export function choiceFor(choices: Choice[], value: string): Choice | undefined {
  const exact = choices.find((entry) => entry.id === value)
  if (exact) return exact
  const key = gameKey(value)
  return choices.find((entry) => entry.id === key)
}

export function matching(choices: Choice[], query: string): Choice[] {
  const needle = query.trim().toLowerCase()
  if (!needle) return choices
  return choices.filter((entry) => entry.name.toLowerCase().includes(needle) || entry.id.toLowerCase().includes(needle))
}

export function namespacesOf(choices: Choice[]): string[] {
  const found = new Set<string>()
  for (const entry of choices) if (entry.id.includes(":")) found.add(entry.id.slice(0, entry.id.indexOf(":")))
  return [...found].toSorted((a, b) => (a === "minecraft" ? -1 : b === "minecraft" ? 1 : a.localeCompare(b)))
}
