import type { Backup } from "@/lib/api"

/**
 * Takes apart Steward's backup file names, `<volume>-<stamp>.tar.zst` and `nordtal-<stamp>.dump`. Only the name says whether an archive is a volume or a database dump.
 */
const VOLUME_ARCHIVE = /^(.+)-(\d{8}T\d{6}Z)\.tar\.zst(\.partial)?$/
const DATABASE_DUMP = /^(.+)-(\d{8}T\d{6}Z)\.dump(\.partial)?$/

export type Archived = { kind: "volume" | "database" | "unknown"; subject: string | null }

export function archived(name: string): Archived {
  const dump = DATABASE_DUMP.exec(name)
  /** The dump is named after the database, not after `DatabaseDump.NAME`. */
  if (dump) return { kind: "database", subject: "database" }
  const volume = VOLUME_ARCHIVE.exec(name)
  if (volume) return { kind: "volume", subject: volume[1] }
  return { kind: "unknown", subject: null }
}

/**
 * Returns the newest completed archive using the same tie-breaker as the agent: modified time descending,
 * then byte size descending, then filename ascending, so Overview and Backups always pick the same archive.
 */
export function latestBackup(backups: readonly Backup[] | undefined): Backup | undefined {
  if (!backups) return undefined
  let best: Backup | undefined
  for (const backup of backups) {
    if (backup.partial) continue
    if (!best || compareBackup(backup, best) < 0) best = backup
  }
  return best
}

function compareBackup(a: Backup, b: Backup): number {
  const aTime = Date.parse(a.modified)
  const bTime = Date.parse(b.modified)
  if (Number.isFinite(aTime) && Number.isFinite(bTime) && aTime !== bTime) return bTime - aTime
  if (a.bytes !== b.bytes) return b.bytes - a.bytes
  return a.name < b.name ? -1 : a.name > b.name ? 1 : 0
}
