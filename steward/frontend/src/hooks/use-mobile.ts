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

/** True below `breakpoint` px (default 1024 px), where the desktop sidebar collapses to an icon rail so the workspace keeps its width. */
export function useIsCompactDesktop(breakpoint = RAIL_BREAKPOINT) {
  const [compact, setCompact] = React.useState(() => window.innerWidth < breakpoint)

  React.useEffect(() => {
    const mql = window.matchMedia(`(max-width: ${breakpoint - 1}px)`)
    const onChange = () => {
      setCompact(window.innerWidth < breakpoint)
    }
    onChange()
    mql.addEventListener("change", onChange)
    return () => mql.removeEventListener("change", onChange)
  }, [breakpoint])

  return compact
}
