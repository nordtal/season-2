import type { ReactNode } from "react"
import { Component, Suspense, lazy, useCallback, useEffect, useRef, useState } from "react"
import { AccessGate } from "./components/access-gate"
import type { AuthStatus } from "./lib/types"
import { isAuthStatus } from "./lib/types"

const MapView = lazy(() => import("./components/map-view"))

function gateQueryParam(): "signin" | "denied" | null {
  if (typeof window === "undefined") return null
  const value = new URLSearchParams(window.location.search).get("gate")
  if (value === "signin" || value === "denied") {
    return value
  }
  return null
}

interface MapErrorBoundaryProps {
  children: ReactNode
}

interface MapErrorBoundaryState {
  failed: boolean
}

class MapErrorBoundary extends Component<MapErrorBoundaryProps, MapErrorBoundaryState> {
  override state: MapErrorBoundaryState = { failed: false }

  static getDerivedStateFromError(): MapErrorBoundaryState {
    return { failed: true }
  }

  override render() {
    if (this.state.failed) {
      return (
        <main className="map-gate">
          <p className="map-gate-text">Seite konnte nicht geladen werden</p>
          <button type="button" className="map-gate-button" onClick={() => window.location.reload()}>
            Erneut versuchen
          </button>
        </main>
      )
    }
    return this.props.children
  }
}

/** Checks access before dynamically loading the main interface bundle. */
export function App() {
  const [auth, setAuth] = useState<AuthStatus | null>(null)
  const [failed, setFailed] = useState(false)
  const controllerRef = useRef<AbortController | null>(null)

  const checkAuth = useCallback(() => {
    controllerRef.current?.abort()
    const controller = new AbortController()
    controllerRef.current = controller
    void fetch("/api/map/me", { cache: "no-store", signal: controller.signal })
      .then(async (response) => {
        if (!response.ok) {
          throw new Error(`HTTP ${response.status}`)
        }
        const raw: unknown = await response.json()
        if (!isAuthStatus(raw)) {
          throw new Error("Invalid auth payload")
        }
        return raw
      })
      .then((status) => {
        if (controller.signal.aborted) return
        setFailed(false)
        setAuth(status)
      })
      .catch(() => {
        if (controller.signal.aborted) return
        setFailed(true)
      })
  }, [])

  const recheckAuth = useCallback(() => {
    controllerRef.current?.abort()
    const controller = new AbortController()
    controllerRef.current = controller
    void fetch("/api/map/me", { cache: "no-store", signal: controller.signal })
      .then(async (response) => {
        if (!response.ok) return null
        const raw: unknown = await response.json()
        return isAuthStatus(raw) ? raw : null
      })
      .then((status) => {
        if (controller.signal.aborted || status === null) return
        if (!status.granted) {
          setAuth(status)
        }
      })
      .catch(() => {
        // Keep the open view when a transient network error interrupts the check.
      })
  }, [])

  useEffect(() => {
    checkAuth()
    return () => {
      controllerRef.current?.abort()
    }
  }, [checkAuth])

  if (failed) {
    return (
      <main className="map-gate">
        <p className="map-gate-text">Seite konnte nicht geladen werden</p>
        <button
          type="button"
          className="map-gate-button"
          onClick={() => {
            setFailed(false)
            checkAuth()
          }}
        >
          Erneut versuchen
        </button>
      </main>
    )
  }

  if (auth === null) {
    return <main className="map-gate" />
  }

  const forcedGate = auth.demoControls ? gateQueryParam() : null
  if (forcedGate !== null) {
    return <AccessGate mode={forcedGate} canSignIn={auth.canSignIn} />
  }

  if (!auth.granted) {
    return <AccessGate mode={auth.denied ? "denied" : "signin"} canSignIn={auth.canSignIn} />
  }

  return (
    <MapErrorBoundary>
      <Suspense fallback={<main className="map-gate" />}>
        <MapView onUnauthorized={recheckAuth} />
      </Suspense>
    </MapErrorBoundary>
  )
}
