import type { Point2 } from "@/lib/types"

export interface MapControlsProps {
  canZoomIn: boolean
  canZoomOut: boolean
  pointerCoords: Point2 | null
  onZoomIn: () => void
  onZoomOut: () => void
  onResetSpawn: () => void
}

/** Renders the bottom-right zoom column and the fine-pointer coordinate readout. */
export function MapControls({
  canZoomIn,
  canZoomOut,
  pointerCoords,
  onZoomIn,
  onZoomOut,
  onResetSpawn,
}: MapControlsProps) {
  return (
    <>
      <div
        className={pointerCoords ? "map-coords tnum show" : "map-coords tnum"}
        data-testid="map-coords"
        aria-live="off"
      >
        <span className="map-coords-axis">
          <span className="map-coords-label">X</span>
          <span className="map-coords-val">{pointerCoords ? pointerCoords.x : 0}</span>
        </span>
        <span className="map-coords-axis">
          <span className="map-coords-label">Z</span>
          <span className="map-coords-val">{pointerCoords ? pointerCoords.z : 0}</span>
        </span>
      </div>

      <div className="map-zoom">
        <button type="button" aria-label="Vergrößern" disabled={!canZoomIn} onClick={onZoomIn}>
          <svg width="12" height="12" shapeRendering="crispEdges" aria-hidden="true">
            <path d="M5 1h2v4h4v2H7v4H5V7H1V5h4z" fill="currentColor" />
          </svg>
        </button>
        <button type="button" aria-label="Verkleinern" disabled={!canZoomOut} onClick={onZoomOut}>
          <svg width="12" height="12" shapeRendering="crispEdges" aria-hidden="true">
            <path d="M1 5h10v2H1z" fill="currentColor" />
          </svg>
        </button>
        <button type="button" aria-label="Zum Spawn" onClick={onResetSpawn}>
          <svg width="12" height="12" shapeRendering="crispEdges" aria-hidden="true">
            <path d="M5 0h2v2h3v3h2v2h-2v3H7v2H5v-2H2V7H0V5h2V2h3zM4 4v4h4V4z" fill="currentColor" fillRule="evenodd" />
          </svg>
        </button>
      </div>
    </>
  )
}
