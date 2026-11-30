import * as React from "react"

const MOBILE_BREAKPOINT = 640
const RAIL_BREAKPOINT = 1024

export function useIsMobile() {
  /**
   * Answers on the first render, because `undefined` until an effect ran drew the wrong frame for one frame.
   */
  const [isMobile, setIsMobile] = React.useState(() => window.innerWidth < MOBILE_BREAKPOINT)

  React.useEffect(() => {
    const mql = window.matchMedia(`(max-width: ${MOBILE_BREAKPOINT - 1}px)`)
    const onChange = () => {
      setIsMobile(window.innerWidth < MOBILE_BREAKPOINT)
    }
    mql.addEventListener("change", onChange)
    return () => mql.removeEventListener("change", onChange)
  }, [])

  return isMobile
}

/** True below 1024 px, where the desktop sidebar collapses to an icon rail so the workspace keeps its width. */
export function useIsCompactDesktop() {
  const [compact, setCompact] = React.useState(() => window.innerWidth < RAIL_BREAKPOINT)

  React.useEffect(() => {
    const mql = window.matchMedia(`(max-width: ${RAIL_BREAKPOINT - 1}px)`)
    const onChange = () => {
      setCompact(window.innerWidth < RAIL_BREAKPOINT)
    }
    mql.addEventListener("change", onChange)
    return () => mql.removeEventListener("change", onChange)
  }, [])

  return compact
}
