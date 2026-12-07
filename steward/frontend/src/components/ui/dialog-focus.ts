const PRIMARY_FOCUS_SELECTOR = [
  'input:not([type="hidden"]):not(:disabled):not([hidden]):not([aria-hidden="true"]):not([tabindex="-1"])',
  'textarea:not(:disabled):not([hidden]):not([aria-hidden="true"]):not([tabindex="-1"])',
  'select:not(:disabled):not([hidden]):not([aria-hidden="true"]):not([tabindex="-1"])',
  '[role="combobox"]:not([aria-disabled="true"]):not([hidden]):not([aria-hidden="true"]):not([tabindex="-1"])',
  '[contenteditable="true"]:not([hidden]):not([aria-hidden="true"]):not([tabindex="-1"])',
].join(", ")

const NON_PRIMARY_FOCUS_SELECTOR =
  '[data-slot="drawer-close"], [data-slot="dialog-close"], [data-slot="tooltip-trigger"], [data-tip-trigger]'

const TABBABLE_SELECTOR =
  'a[href]:not([hidden]):not([aria-hidden="true"]):not([tabindex="-1"]), button:not(:disabled):not([hidden]):not([aria-hidden="true"]):not([tabindex="-1"]), [tabindex]:not([tabindex="-1"]):not([hidden]):not([aria-hidden="true"])'

function isHiddenFromUser(element: HTMLElement): boolean {
  return element.closest('[hidden], [aria-hidden="true"]') !== null
}

/**
 * Moves initial focus inside a dialog or sheet to its first visible form field, skipping tooltip triggers and corner
 * close buttons so informational overlays and loading forms never trap focus on Close or open stray tooltips.
 */
export function focusDialogContent(
  content: HTMLElement,
  event: Event,
  { blurOutside = false, focusPrimaryTabbable = false }: { blurOutside?: boolean; focusPrimaryTabbable?: boolean } = {},
) {
  if (blurOutside && document.activeElement instanceof HTMLElement && !content.contains(document.activeElement)) {
    document.activeElement.blur()
  }

  for (const candidate of content.querySelectorAll<HTMLElement>(PRIMARY_FOCUS_SELECTOR)) {
    if (isHiddenFromUser(candidate)) continue
    event.preventDefault()
    candidate.focus({ preventScroll: true })
    return
  }

  let firstTabbable: HTMLElement | null = null
  for (const candidate of content.querySelectorAll<HTMLElement>(TABBABLE_SELECTOR)) {
    if (isHiddenFromUser(candidate)) continue
    firstTabbable = candidate
    break
  }

  if (
    firstTabbable === null ||
    firstTabbable.matches(NON_PRIMARY_FOCUS_SELECTOR) ||
    firstTabbable.closest(NON_PRIMARY_FOCUS_SELECTOR) !== null
  ) {
    event.preventDefault()
    content.focus({ preventScroll: true })
    return
  }

  if (focusPrimaryTabbable) {
    event.preventDefault()
    firstTabbable.focus({ preventScroll: true })
  }
}
