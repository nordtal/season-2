const FIELD =
  '[data-document-text-field="true"] [contenteditable="true"], [data-document-text-field="true"] textarea:not(:disabled), [contenteditable="true"], textarea:not(:disabled), input:not(:disabled):not([type="color"])'

/**
 * Focuses the first field inside `box`, preferring one of `language`. Focusing a field makes its language the shown
 * one, so a link that names a language lands in that language.
 */
export function focusLinkedField(box: HTMLElement | null, language: string) {
  const fields = [...(box?.querySelectorAll<HTMLElement>(FIELD) ?? [])]
  const own = fields.find((field) => field.closest("[data-language]")?.getAttribute("data-language") === language)
  const target = own ?? fields[0]
  target?.focus()
  return target !== undefined
}
