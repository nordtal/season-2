const WEEKDAY_NAMES = ["MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"] as const

function trimAscii(value: string): string {
  let start = 0
  let end = value.length
  while (start < end && value.charCodeAt(start) <= 0x20) start++
  while (end > start && value.charCodeAt(end - 1) <= 0x20) end--
  return value.slice(start, end)
}

/** Returns the canonical weekday names from `days` in week order, matching full and three-letter names. */
export function recognizedWeekdays(days: readonly string[]): string[] {
  const matched = new Set<string>()
  for (const item of days) {
    const word = trimAscii(item).toUpperCase()
    const found = WEEKDAY_NAMES.find((day) => day === word || (word.length === 3 && day.startsWith(word)))
    if (found !== undefined) matched.add(found)
  }
  return WEEKDAY_NAMES.filter((day) => matched.has(day))
}

/** Returns whether `days` contains at least one recognized weekday. */
export function hasRecognizedWeekday(days: readonly string[]): boolean {
  return recognizedWeekdays(days).length > 0
}
