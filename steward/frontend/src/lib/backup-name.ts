import type { Backup } from "@/lib/api"
import { t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"

/**
 * Takes apart Steward's backup file names, `<volume>-<stamp>.tar.zst` and `nordtal-<stamp>.dump`. Only the name says whether an archive is a volume or a database dump.
 */
const VOLUME_ARCHIVE = /^(.+)-(\d{8}T\d{6}Z)\.tar\.zst(\.partial)?$/
const DATABASE_DUMP = /^(.+)-(\d{8}T\d{6}Z)\.dump(\.partial)?$/
const VOLUME_PREFIX = /^(?:[a-z0-9-]+_)?(?:mc-)?/i

export type Archived = { kind: "volume" | "database" | "unknown"; subject: string | null }

/** Turns a Docker volume name such as `nordtal-s2_mc-smp` or `s2_mc-smp-plugins` into a human-readable label. */
export function volumeLabel(volume: string): string {
  if (volume === "database" || volume === "nordtal") return t("steward.backups.database")
  const stripped = volume.replace(VOLUME_PREFIX, "")
  if (!stripped) return volume
  if (stripped.endsWith("-plugins")) {
    const base = stripped.slice(0, -"-plugins".length)
    return t("steward.backups.volume-plugins", { service: serviceTitle(base) })
  }
  return serviceTitle(stripped)
}

export function diskArchiveSubject(archive: Backup): string {
  if (archive.volume) return volumeLabel(archive.volume)
  const parsed = archived(archive.name)
  if (parsed.kind === "database") return t("steward.backups.database")
  const raw = parsed.subject ?? archive.restoresInto
  return raw ? volumeLabel(raw) : t("steward.backups.unknown")
}

/** Returns the normalized contents filter key (`database` or service name) for a disk archive. */
export function archiveSubjectKey(archive: Backup): string | null {
  const parsed = archived(archive.name)
  if (parsed.kind === "database") return "database"
  const raw = archive.volume ?? parsed.subject ?? archive.restoresInto
  if (!raw) return null
  if (raw === "database" || raw === "nordtal") return "database"
  const volume = raw.replace(VOLUME_PREFIX, "").replace(/-plugins$/, "")
  if (!volume) return null
  return volume === "nordtal" ? "database" : volume
}

/** Matches the selected archive contents and copy location. */
export function archiveMatches(archive: Backup, subject: string, storage: string): boolean {
  if (storage && archive.offsite !== (storage === "offsite")) return false
  if (!subject) return true
  return archiveSubjectKey(archive) === subject
}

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

/** Maximum gap in milliseconds between consecutive uncatalogued archives belonging to the same run. */
const UNCATALOGUED_GAP_MS = 20 * 60 * 1000

export type BackupGroup = {
  key: string
  runId?: number
  modified: string
  totalBytes: number
  archives: Backup[]
}

/**
 * Groups newest-first disk archives by their catalogued run id when present,
 * or by consecutive 20-minute window when uncatalogued.
 */
export function groupBackupsByRun(backups: readonly Backup[]): BackupGroup[] {
  const groups: BackupGroup[] = []
  const byRunId = new Map<number, BackupGroup>()

  for (const backup of backups) {
    if (backup.runId !== undefined) {
      const existing = byRunId.get(backup.runId)
      if (existing) {
        existing.archives.push(backup)
        existing.totalBytes += backup.bytes
      } else {
        const group: BackupGroup = {
          key: `run-${backup.runId}`,
          runId: backup.runId,
          modified: backup.modified,
          totalBytes: backup.bytes,
          archives: [backup],
        }
        byRunId.set(backup.runId, group)
        groups.push(group)
      }
      continue
    }

    const last = groups.at(-1)
    const canJoin =
      last !== undefined &&
      last.runId === undefined &&
      Math.abs(Date.parse(last.archives.at(-1)?.modified ?? last.modified) - Date.parse(backup.modified)) <=
        UNCATALOGUED_GAP_MS
    if (canJoin) {
      last.archives.push(backup)
      last.totalBytes += backup.bytes
    } else {
      groups.push({
        key: `disk-${backup.modified}-${groups.length}`,
        modified: backup.modified,
        totalBytes: backup.bytes,
        archives: [backup],
      })
    }
  }
  return groups
}
