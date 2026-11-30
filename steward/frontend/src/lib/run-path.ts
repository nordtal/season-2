import type { Run } from "@/lib/api"

/** A backup's page is under Backups, every other kind's under Updates, DOWN and START included. */
export function runPath(run: Pick<Run, "id" | "kind">) {
  return run.kind === "BACKUP"
    ? ({ to: "/backups/$id", params: { id: String(run.id) } } as const)
    : ({ to: "/updates/$id", params: { id: String(run.id) } } as const)
}
