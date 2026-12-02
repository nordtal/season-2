import { recognizedWeekdays } from "@/lib/weekdays"

const DAY = 86_400_000
const WEEKDAYS = ["SUNDAY", "MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY"]

function wallTime(format: Intl.DateTimeFormat, instant: number): number {
  const parts = new Map(format.formatToParts(instant).map((part) => [part.type, Number(part.value)]))
  return Date.UTC(
    parts.get("year") ?? 0,
    (parts.get("month") ?? 1) - 1,
    parts.get("day") ?? 1,
    parts.get("hour") ?? 0,
    parts.get("minute") ?? 0,
    parts.get("second") ?? 0,
  )
}

function resolveTime(format: Intl.DateTimeFormat, wall: number, preferredOffset: number): number {
  const offsets = [wall - DAY, wall + DAY].map((instant) => wallTime(format, instant) - instant)
  const preferred = wall - preferredOffset
  if (wallTime(format, preferred) === wall) return preferred

  const candidates = offsets.map((offset) => wall - offset)
  const valid = candidates.filter((instant) => wallTime(format, instant) === wall)
  // Java keeps a valid offset in an overlap and advances across a gap by the change in offset.
  return valid.length > 0 ? Math.min(...valid) : Math.max(...candidates)
}

/** Returns the next selected wall-clock time in the scheduler's time zone. */
export function nextScheduledRun(at: string, days: readonly string[], zone: string, now: number): Date | null {
  const parts = /^([01]\d|2[0-3]):([0-5]\d)$/.exec(at.trim())
  const weekdays = recognizedWeekdays(days)
  if (!parts || weekdays.length === 0) return null

  const format = new Intl.DateTimeFormat("en", {
    timeZone: zone,
    calendar: "iso8601",
    numberingSystem: "latn",
    year: "numeric",
    month: "numeric",
    day: "numeric",
    hour: "numeric",
    minute: "numeric",
    second: "numeric",
    hourCycle: "h23",
  })
  const nowSeconds = Math.floor(now / 1000) * 1000
  const localNow = wallTime(format, nowSeconds)
  const midnight = Math.floor(localNow / DAY) * DAY
  const time = (Number(parts[1]) * 60 + Number(parts[2])) * 60_000
  let preferredOffset = localNow - nowSeconds
  for (let ahead = 0; ahead <= 7; ahead++) {
    const wall = midnight + ahead * DAY + time
    const instant = resolveTime(format, wall, preferredOffset)
    const resolved = wallTime(format, instant)
    preferredOffset = resolved - instant
    if (instant > now && weekdays.includes(WEEKDAYS[new Date(resolved).getUTCDay()])) return new Date(instant)
  }
  return null
}
