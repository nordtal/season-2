import type { Run } from "@/lib/api"

/** Backups and restores open under Backups, and other runs open under Updates. */
export function runPath(run: Pick<Run, "id" | "kind">) {
  return run.kind === "BACKUP" || run.kind === "RESTORE"
    ? ({ to: "/backups/$id", params: { id: String(run.id) } } as const)
    : ({ to: "/updates/$id", params: { id: String(run.id) } } as const)
}
