import { useParams } from "@tanstack/react-router"

import { NpcEditor } from "@/components/steward/npc/editor"

/** One NPC's editor route (`/npcs/$id`), split from the list so `/npcs` loads no canvas code. */
export function NpcDetailPage() {
  const { id } = useParams({ from: "/npcs/$id" })
  return <NpcEditor key={id} id={id} />
}
