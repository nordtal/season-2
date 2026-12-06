import { useMemo } from "react"

import type { ConfigDocument } from "@/lib/api"
import { useConfig } from "@/lib/queries-settings"

/** The three core worlds of SMP, by the role each plays. */
export type WorldRoles = { nordtal?: string; nether?: string; end?: string }

const KEYS = { nordtal: "world-nordtal", nether: "world-nether", end: "world-end" } as const

const ICONS = {
  nordtal: "minecraft:grass_block",
  nether: "minecraft:netherrack",
  end: "minecraft:end_stone",
} as const

function effective(document: ConfigDocument, key: string): string | undefined {
  const pinned = document.environmentOverrides?.[key]?.value
  if (typeof pinned === "string" && pinned !== "") return pinned
  const stored = document.values?.[key]
  return typeof stored === "string" && stored !== "" ? stored : undefined
}

/** The effective core world names of a `smp/worlds` document: the deployment's value where it pins one. */
export function worldRolesOf(document: ConfigDocument | undefined): WorldRoles {
  if (document === undefined) return {}
  return {
    nordtal: effective(document, KEYS.nordtal),
    nether: effective(document, KEYS.nether),
    end: effective(document, KEYS.end),
  }
}

/** The effective core world names of SMP, or none while they load. */
export function useWorldRoles(): WorldRoles {
  const document = useConfig("smp/worlds").data
  return useMemo(() => worldRolesOf(document), [document])
}

/** The role `world` plays among the core worlds, or undefined for an extra or unknown world. */
export function roleOf(world: string, roles: WorldRoles): keyof WorldRoles | undefined {
  if (world === "") return undefined
  if (world === roles.nether) return "nether"
  if (world === roles.end) return "end"
  if (world === roles.nordtal) return "nordtal"
  return undefined
}

/** The block that stands for a world: netherrack for the Nether world, end stone for the End world, grass otherwise. */
export function worldIconFor(world: string, roles: WorldRoles): string {
  const role = roleOf(world, roles)
  return role === undefined ? ICONS.nordtal : ICONS[role]
}

/** The block that stands for a core world role, whatever its name. */
export function roleIcon(role: keyof WorldRoles): string {
  return ICONS[role]
}
