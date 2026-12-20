import { configure } from "@testing-library/react"

/** The one-second default fails on a busy host and not on the code. */
configure({ asyncUtilTimeout: 5_000 })

/**
 * jsdom's `matchMedia` does not follow test writes to `innerWidth`, so tests override it to answer width queries
 * against `innerWidth` and start as a wide desktop.
 */
if (typeof window !== "undefined") {
  window.innerWidth = 1920
  window.matchMedia = (query: string): MediaQueryList =>
    ({
      matches: widthMatches(query, window.innerWidth),
      media: query,
      onchange: null,
      addEventListener: () => undefined,
      removeEventListener: () => undefined,
      addListener: () => undefined,
      removeListener: () => undefined,
      dispatchEvent: () => false,
    }) as MediaQueryList
}

function widthMatches(query: string, width: number): boolean {
  const max = /^\(max-width:\s*(\d+)px\)$/.exec(query)
  if (max) return width <= Number(max[1])
  const min = /^\(min-width:\s*(\d+)px\)$/.exec(query)
  if (min) return width >= Number(min[1])
  return false
}

/** cmdk needs one, and there is no layout. */
if (typeof globalThis.ResizeObserver === "undefined") {
  globalThis.ResizeObserver = class {
    observe() {}
    unobserve() {}
    disconnect() {}
  }
}

/** cmdk calls it as its selection moves. */
if (typeof Element !== "undefined" && !Element.prototype.scrollIntoView) {
  Element.prototype.scrollIntoView = () => undefined
}

/** jsdom throws NotFoundError on pointer capture for synthetic PointerEvents. */
if (typeof Element !== "undefined") {
  Element.prototype.setPointerCapture = () => undefined
  Element.prototype.releasePointerCapture = () => undefined
}
