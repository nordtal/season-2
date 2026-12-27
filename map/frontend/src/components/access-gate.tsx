export interface AccessGateProps {
  mode: "signin" | "denied"
  canSignIn: boolean
}

/** Renders the minimal pre-launch access gate without exposing any details about the resource behind it. */
export function AccessGate({ mode, canSignIn }: AccessGateProps) {
  return (
    <main className="map-gate">
      <img className="map-gate-logo" src="/nordtal-logo.png" alt="" width={64} height={64} />
      {mode === "denied" ? (
        <p className="map-gate-text">Du hast keinen Zugriff auf diese Ressource.</p>
      ) : (
        <a className="map-gate-button" href={canSignIn ? "/auth/login" : undefined} aria-disabled={!canSignIn}>
          Mit Discord anmelden
        </a>
      )}
    </main>
  )
}
