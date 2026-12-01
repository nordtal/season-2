const WEEKDAY_NAMES = ["MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"] as const

/** Returns the canonical weekday names from `days` in week order, matching full and three-letter names. */
export function recognizedWeekdays(days: readonly string[]): string[] {
  const matched = new Set<string>()
  for (const item of days) {
    const word = item.trim().toUpperCase()
    const found = WEEKDAY_NAMES.find((day) => day === word || (word.length === 3 && day.startsWith(word)))
    if (found !== undefined) matched.add(found)
  }
  return WEEKDAY_NAMES.filter((day) => matched.has(day))
}

/** Returns whether `days` contains at least one recognized weekday. */
export function hasRecognizedWeekday(days: readonly string[]): boolean {
  return recognizedWeekdays(days).length > 0
}
