/**
 * Formats every number this interface prints, in one locale and one base. Bytes are binary, as every server text says them.
 */

/** `en-GB`, for the 24-hour clock and the day-first dates that the logs use. */
export const LOCALE = "en-GB"

const NUMBER = new Intl.NumberFormat(LOCALE)
const ONE_DECIMAL = new Intl.NumberFormat(LOCALE, {
  minimumFractionDigits: 1,
  maximumFractionDigits: 1,
})
const TIME = new Intl.DateTimeFormat(LOCALE, { timeStyle: "medium" })

/** The formats of one locale: the page's own, or the language a message preview is written in. */
type Formats = {
  dateTime: Intl.DateTimeFormat
  date: Intl.DateTimeFormat
  time: Intl.DateTimeFormat
  relative: Intl.RelativeTimeFormat
  relativeShort: Intl.RelativeTimeFormat
}

const FORMATS = new Map<string, Formats>()

function formatsOf(locale: string): Formats {
  let formats = FORMATS.get(locale)
  if (formats === undefined) {
    formats = {
      dateTime: new Intl.DateTimeFormat(locale, { dateStyle: "medium", timeStyle: "short" }),
      date: new Intl.DateTimeFormat(locale, { dateStyle: "medium" }),
      time: new Intl.DateTimeFormat(locale, { timeStyle: "short" }),
      relative: new Intl.RelativeTimeFormat(locale, { numeric: "auto" }),
      relativeShort: new Intl.RelativeTimeFormat(locale, { numeric: "auto", style: "short" }),
    }
    FORMATS.set(locale, formats)
  }
  return formats
}

/** What every place that has no value shows. */
export const NO_VALUE = "\u2013"

const UNITS = ["B", "KiB", "MiB", "GiB", "TiB", "PiB"] as const

export function bytes(value: number | null | undefined): string {
  if (value == null || !Number.isFinite(value)) return NO_VALUE
  if (value < 1024) return `${NUMBER.format(Math.round(value))} B`
  let scaled = value
  let unit = 0
  while (scaled >= 1024 && unit < UNITS.length - 1) {
    scaled /= 1024
    unit += 1
  }
  /** The carry is checked on the rounded value, so 1 048 575 prints as "1.0 MiB". */
  if (Math.round(scaled * 10) >= 10_240 && unit < UNITS.length - 1) {
    scaled /= 1024
    unit += 1
  }
  return `${ONE_DECIMAL.format(scaled)} ${UNITS[unit]}`
}

export function percent(value: number | null | undefined, decimals = 1): string {
  if (value == null || !Number.isFinite(value)) return NO_VALUE
  return `${percentFormat(decimals).format(value)} %`
}

/** Cached because constructing it is costly. */
const PERCENT_FORMATS = new Map<number, Intl.NumberFormat>()

function percentFormat(decimals: number): Intl.NumberFormat {
  /** Intl throws outside 0..20. */
  const wanted = Math.min(Math.max(Math.trunc(decimals) || 0, 0), 20)
  let format = PERCENT_FORMATS.get(wanted)
  if (!format) {
    format = new Intl.NumberFormat(LOCALE, {
      minimumFractionDigits: wanted,
      maximumFractionDigits: wanted,
    })
    PERCENT_FORMATS.set(wanted, format)
  }
  return format
}

export function count(value: number | null | undefined): string {
  return value == null || !Number.isFinite(value) ? NO_VALUE : NUMBER.format(value)
}

export function load(value: number | null | undefined): string {
  if (value == null || !Number.isFinite(value)) return NO_VALUE
  return new Intl.NumberFormat(LOCALE, {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  }).format(value)
}

export function euros(cents: number | null | undefined): string {
  if (cents == null || !Number.isFinite(cents)) return NO_VALUE
  return money(cents, "EUR")
}

export function money(minor: number, currency: string, locale = LOCALE): string {
  const format = new Intl.NumberFormat(locale, { style: "currency", currency })
  return format.format(minor / 10 ** (format.resolvedOptions().maximumFractionDigits ?? 2))
}

export function parseInstant(value: string | null | undefined): Date | null {
  if (value == null || value === "") return null
  const parsed = new Date(value)
  return Number.isNaN(parsed.getTime()) ? null : parsed
}

export function dateTime(value: string | Date | null | undefined, locale = LOCALE): string {
  const parsed = value instanceof Date ? value : parseInstant(value)
  return parsed == null ? NO_VALUE : formatsOf(locale).dateTime.format(parsed)
}

/** The access badge on a phone shows the day only, and a period always ends at midnight. */
export function date(value: string | Date | null | undefined, locale = LOCALE): string {
  const parsed = value instanceof Date ? value : parseInstant(value)
  return parsed == null ? NO_VALUE : formatsOf(locale).date.format(parsed)
}

export function time(value: string | Date | null | undefined, locale = LOCALE): string {
  const parsed = value instanceof Date ? value : parseInstant(value)
  return parsed == null ? NO_VALUE : formatsOf(locale).time.format(parsed)
}

export function clock(value: string | Date | null | undefined): string {
  const parsed = value instanceof Date ? value : parseInstant(value)
  return parsed == null ? NO_VALUE : TIME.format(parsed)
}

const STEPS: Array<[Intl.RelativeTimeFormatUnit, number]> = [
  ["second", 60],
  ["minute", 60],
  ["hour", 24],
  ["day", 7],
  ["week", 4.348],
  ["month", 12],
  ["year", Number.POSITIVE_INFINITY],
]

function formatRelative(
  value: string | Date | null | undefined,
  now: number,
  locale: string,
  style: "long" | "short",
): string {
  const parsed = value instanceof Date ? value : parseInstant(value)
  if (parsed == null) return NO_VALUE
  const formats = formatsOf(locale)
  const formatter = style === "short" ? formats.relativeShort : formats.relative
  let delta = (parsed.getTime() - now) / 1000
  for (const [unit, size] of STEPS) {
    if (Math.abs(delta) < size) {
      return formatter.format(Math.round(delta), unit)
    }
    delta /= size
  }
  return formats.dateTime.format(parsed)
}

export function relative(value: string | Date | null | undefined, now = Date.now(), locale = LOCALE): string {
  return formatRelative(value, now, locale, "long")
}

/** Compact relative age ("23 hr ago", "12 min ago") for tight figure slots such as phone stat cards. */
export function relativeShort(value: string | Date | null | undefined, now = Date.now(), locale = LOCALE): string {
  return formatRelative(value, now, locale, "short")
}

export function splitPlaytime(seconds: number | null | undefined): {
  days: number
  hours: number
  minutes: number
} {
  if (seconds == null || !Number.isFinite(seconds) || seconds < 0) {
    return { days: 0, hours: 0, minutes: 0 }
  }
  const whole = Math.floor(seconds / 60)
  return {
    days: Math.floor(whole / (24 * 60)),
    hours: Math.floor(whole / 60) % 24,
    minutes: whole % 60,
  }
}

const REGION_NAMES = new Intl.DisplayNames([LOCALE], { type: "region" })

/** Formats an ISO 3166-1 alpha-2 region code such as `AT` or `DE` into a readable English name. */
export function regionName(code: string | null | undefined): string {
  if (!code) return NO_VALUE
  try {
    return REGION_NAMES.of(code.toUpperCase()) ?? code
  } catch {
    return code
  }
}
