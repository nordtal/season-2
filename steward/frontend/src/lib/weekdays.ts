const WEEKDAY_NAMES = ["MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"] as const

const UNICODE_SEPARATOR = /^\p{Z}$/u

function isJavaWhitespace(value: string, index: number): boolean {
  const code = value.charCodeAt(index)
  if ((code >= 0x09 && code <= 0x0d) || (code >= 0x1c && code <= 0x20)) return true
  if (code < 0x80 || code === 0xa0 || code === 0x2007 || code === 0x202f) return false
  return UNICODE_SEPARATOR.test(value[index])
}

function stripJavaWhitespace(value: string): string {
  let start = 0
  let end = value.length
  while (start < end && isJavaWhitespace(value, start)) start++
  while (end > start && isJavaWhitespace(value, end - 1)) end--
  return value.slice(start, end)
}

/** Returns the canonical weekday names from `days` in week order, matching full and three-letter names. */
export function recognizedWeekdays(days: readonly string[]): string[] {
  const matched = new Set<string>()
  for (const item of days) {
    const word = stripJavaWhitespace(item).toUpperCase()
    const found = WEEKDAY_NAMES.find((day) => day === word || (word.length === 3 && day.startsWith(word)))
    if (found !== undefined) matched.add(found)
  }
  return WEEKDAY_NAMES.filter((day) => matched.has(day))
}

/** Returns whether `days` contains at least one recognized weekday. */
export function hasRecognizedWeekday(days: readonly string[]): boolean {
  return recognizedWeekdays(days).length > 0
}
