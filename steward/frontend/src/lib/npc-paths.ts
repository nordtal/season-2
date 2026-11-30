/** Where the list of NPCs lives. */
export const NPCS_PATH = { to: "/npcs" } as const

/** Where one NPC's editor lives. */
export function npcPath(id: string) {
  return { to: "/npcs/$id", params: { id } } as const
}
