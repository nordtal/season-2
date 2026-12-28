import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from "react"
import { FADE_WORLD_BLOCKS } from "@/lib/border-fade"
import { interpolateMarkerLayout, scaleMarkerLayout } from "@/lib/layout-zoom"
import type { Rect } from "@/lib/place-tooltip"
import type { TooltipSelection } from "@/lib/resolve-tooltip"
import { resolveTooltipTarget } from "@/lib/resolve-tooltip"
import type { MarkerLayout } from "@/lib/separate"
import { clearPlayerPillWidthCache, layoutMarkers } from "@/lib/separate"
import type { Point2, TerrainBounds, Viewport } from "@/lib/types"
import { useMapGestures } from "@/lib/use-map-gestures"
import { useMapState } from "@/lib/use-map-state"
import { useViewportAnimation } from "@/lib/use-viewport-animation"
import {
  SCALE_STEPS,
  clampViewport,
  defaultViewport,
  fadePanBounds,
  polygonBounds,
  screenToWorld,
  stepScale,
  zoomAtPoint,
} from "@/lib/viewport"
import { MapControls } from "./map-controls"
import { MapLines } from "./map-lines"
import type { MarkerEventPayload } from "./map-markers"
import { MapMarkers } from "./map-markers"
import type { SearchResultItem } from "./map-search"
import { MapSearch } from "./map-search"
import { MapTooltip } from "./map-tooltip"
import { TerrainCanvas } from "./terrain-canvas"

const DEFAULT_BOUNDS: TerrainBounds = { minX: 0, minZ: 0, maxX: 9984, maxZ: 9984 }
const EMPTY_LAYOUT: MarkerLayout = {
  offsets: new Map(),
  compactPlayers: new Set(),
  clusters: [],
  clusteredPlayerIds: new Set(),
  rects: new Map(),
}

export interface MapViewProps {
  onUnauthorized?: () => void
}

function queryCoarsePointer(): boolean {
  return typeof window !== "undefined" && typeof window.matchMedia === "function"
    ? window.matchMedia("(pointer: coarse)").matches
    : false
}

function selectionFromPayload(payload: MarkerEventPayload): TooltipSelection {
  if (payload.kind === "spawn") {
    return { kind: "spawn", triggerId: payload.triggerId }
  }
  if (payload.kind === "cluster") {
    return {
      kind: "cluster",
      id: payload.id ?? payload.triggerId,
      memberIds: payload.memberIds,
      triggerId: payload.triggerId,
    }
  }
  return { kind: payload.kind, id: payload.id ?? "", triggerId: payload.triggerId }
}

/** Full-screen 2D interactive Nordtal world map, dynamically loaded only after access is granted. */
export default function MapView({ onUnauthorized }: MapViewProps = {}) {
  const { status, world, players, reload } = useMapState({ onUnauthorized })
  const [dpr, setDpr] = useState(() => (typeof window === "undefined" ? 1 : window.devicePixelRatio || 1))
  const [isCoarse, setIsCoarse] = useState(queryCoarsePointer)
  const [fontsVersion, setFontsVersion] = useState(0)
  const [windowSize, setWindowSize] = useState(() => ({
    width: typeof window === "undefined" ? 1440 : window.innerWidth,
    height: typeof window === "undefined" ? 900 : window.innerHeight,
  }))
  const [customViewport, setCustomViewport] = useState<Viewport | null>(null)
  const [selection, setSelection] = useState<TooltipSelection | null>(null)
  const [pinnedTooltip, setPinnedTooltip] = useState(false)
  const [tooltipRect, setTooltipRect] = useState<Rect | null>(null)
  const [loadingSlow, setLoadingSlow] = useState(false)

  const [layoutCache, setLayoutCache] = useState<{
    world: typeof world
    players: typeof players
    scale: number
    coarse: boolean
    fontsVersion: number
    layout: MarkerLayout
  } | null>(null)

  const terrainBounds = world?.terrain.bounds ?? DEFAULT_BOUNDS
  const bounds = useMemo<TerrainBounds>(
    () => (world ? fadePanBounds(terrainBounds, world.border, world.nextBorder, FADE_WORLD_BLOCKS) : terrainBounds),
    [world, terrainBounds],
  )
  const viewport = useMemo<Viewport>(() => {
    if (customViewport) {
      return clampViewport({ ...customViewport, width: windowSize.width, height: windowSize.height }, bounds, dpr)
    }
    if (world) {
      return defaultViewport(windowSize.width, windowSize.height, world.border, world.spawn, bounds, dpr)
    }
    return { x: 3979, z: 2188, scale: 1, width: windowSize.width, height: windowSize.height }
  }, [customViewport, windowSize.width, windowSize.height, world, bounds, dpr])

  const viewportRef = useRef(viewport)
  const markerLayoutRef = useRef<MarkerLayout>(EMPTY_LAYOUT)
  const setViewport = useCallback((next: Viewport) => {
    viewportRef.current = next
    setCustomViewport(next)
  }, [])

  const { zoomTransition, pinchFreeze, animTargetRef, cancelAnimation, animateTo, handlePinchStart, handlePinchEnd } =
    useViewportAnimation({
      viewportRef,
      markerLayoutRef,
      bounds,
      dpr,
      setViewport,
    })

  const layoutTargetScale = zoomTransition
    ? zoomTransition.targetScale
    : pinchFreeze
      ? pinchFreeze.startScale
      : viewport.scale
  let baseMarkerLayout = EMPTY_LAYOUT
  if (world) {
    const cacheHit =
      layoutCache !== null &&
      layoutCache.world === world &&
      layoutCache.players === players &&
      layoutCache.coarse === isCoarse &&
      layoutCache.fontsVersion === fontsVersion &&
      Math.abs(layoutCache.scale - layoutTargetScale) < 1e-6
    if (cacheHit) {
      baseMarkerLayout = layoutCache.layout
    } else {
      const reusable = layoutCache !== null && layoutCache.coarse === isCoarse ? layoutCache.layout : null
      baseMarkerLayout = layoutMarkers({
        spawn: world.spawn,
        stations: world.stations,
        npcs: world.npcs,
        players,
        scale: layoutTargetScale,
        coarse: isCoarse,
        border: world.border,
        previousLayout: reusable,
      })
      setLayoutCache({
        world,
        players,
        scale: layoutTargetScale,
        coarse: isCoarse,
        fontsVersion,
        layout: baseMarkerLayout,
      })
    }
  }

  const pinchScale = pinchFreeze ? viewport.scale : 0
  const markerLayout = useMemo(() => {
    if (pinchFreeze) {
      return scaleMarkerLayout(
        pinchFreeze.startLayout,
        pinchFreeze.startScale,
        pinchScale,
        world ? { spawn: world.spawn, stations: world.stations, npcs: world.npcs, players } : undefined,
      )
    }
    if (world && zoomTransition) {
      return interpolateMarkerLayout({
        startLayout: zoomTransition.startLayout,
        targetLayout: baseMarkerLayout,
        startScale: zoomTransition.startScale,
        targetScale: zoomTransition.targetScale,
        progress: zoomTransition.progress,
        spawn: world.spawn,
        players,
      })
    }
    return baseMarkerLayout
  }, [world, zoomTransition, pinchFreeze, pinchScale, baseMarkerLayout, players])

  const [pendingFocusPlayerId, setPendingFocusPlayerId] = useState<string | null>(null)
  const stageRef = useRef<HTMLDivElement | null>(null)
  const pinsRef = useRef<HTMLDivElement | null>(null)
  const searchInputRef = useRef<HTMLInputElement | null>(null)
  const suppressClickRef = useRef(false)
  const lastInputPointerRef = useRef(false)
  const focusedSelectionRef = useRef<TooltipSelection | null>(null)
  const selectionRef = useRef<TooltipSelection | null>(null)
  const resolvedTriggerIdRef = useRef<string | null>(null)
  const clusterOpenOnPointerDownRef = useRef<string | null>(null)

  useLayoutEffect(() => {
    markerLayoutRef.current = markerLayout
  }, [markerLayout])

  useEffect(() => {
    selectionRef.current = selection
  }, [selection])

  useEffect(() => {
    viewportRef.current = viewport
  }, [viewport])

  const showSpinner = status === "loading" && loadingSlow

  useEffect(() => {
    const previous = document.title
    document.title = "Nordtal Karte"
    return () => {
      document.title = previous
    }
  }, [])

  useEffect(() => {
    if (status !== "loading") {
      return undefined
    }
    const timer = window.setTimeout(() => setLoadingSlow(true), 400)
    return () => window.clearTimeout(timer)
  }, [status])

  useEffect(() => {
    const root = document.documentElement
    const vv = window.visualViewport
    const updateKeyboardInset = () => {
      const inset =
        vv && Math.abs((vv.scale || 1) - 1) < 0.05
          ? Math.max(0, Math.round(window.innerHeight - vv.height - vv.offsetTop))
          : 0
      root.style.setProperty("--map-kb-inset", `${inset}px`)
    }
    updateKeyboardInset()
    vv?.addEventListener("resize", updateKeyboardInset)
    vv?.addEventListener("scroll", updateKeyboardInset)
    window.addEventListener("resize", updateKeyboardInset)
    return () => {
      vv?.removeEventListener("resize", updateKeyboardInset)
      vv?.removeEventListener("scroll", updateKeyboardInset)
      window.removeEventListener("resize", updateKeyboardInset)
      root.style.removeProperty("--map-kb-inset")
    }
  }, [])

  useEffect(() => {
    const onResize = () => {
      setDpr(window.devicePixelRatio || 1)
      setWindowSize({ width: window.innerWidth, height: window.innerHeight })
    }
    const onPointerInput = () => {
      lastInputPointerRef.current = true
    }
    const onKeyInput = () => {
      lastInputPointerRef.current = false
    }
    window.addEventListener("resize", onResize)
    window.addEventListener("pointerdown", onPointerInput, true)
    window.addEventListener("mousedown", onPointerInput, true)
    window.addEventListener("touchstart", onPointerInput, true)
    window.addEventListener("keydown", onKeyInput, true)
    const mq = typeof window.matchMedia === "function" ? window.matchMedia("(pointer: coarse)") : null
    const onCoarseChange = (event: MediaQueryListEvent) => setIsCoarse(event.matches)
    mq?.addEventListener("change", onCoarseChange)
    let active = true
    if (typeof document !== "undefined" && document.fonts?.ready) {
      void document.fonts.ready.then(() => {
        if (!active) return
        clearPlayerPillWidthCache()
        setFontsVersion((v) => v + 1)
      })
    }
    return () => {
      active = false
      window.removeEventListener("resize", onResize)
      window.removeEventListener("pointerdown", onPointerInput, true)
      window.removeEventListener("mousedown", onPointerInput, true)
      window.removeEventListener("touchstart", onPointerInput, true)
      window.removeEventListener("keydown", onKeyInput, true)
      mq?.removeEventListener("change", onCoarseChange)
    }
  }, [])

  const closeTooltip = useCallback(() => {
    focusedSelectionRef.current = null
    setSelection(null)
    setPinnedTooltip(false)
  }, [])

  const handleSearchOpen = useCallback(() => {
    closeTooltip()
    cancelAnimation({ settle: true })
  }, [closeTooltip, cancelAnimation])

  const restoreHoverAtPoint = useCallback((clientX: number, clientY: number) => {
    if (typeof document.elementFromPoint !== "function") return
    const under = document.elementFromPoint(clientX, clientY)
    if (!(under instanceof Element)) return
    const pin = under.closest<HTMLElement>(".map-pin")
    if (pin?.dataset.id && pin.dataset.kind) {
      const id = pin.dataset.id
      const kind = pin.dataset.kind
      if (kind === "spawn") {
        setPinnedTooltip(false)
        setSelection({ kind: "spawn", triggerId: id })
      } else if (kind === "cluster") {
        setPinnedTooltip(false)
        setSelection({ kind: "cluster", id, triggerId: id })
      } else if (kind === "npc" || kind === "station" || kind === "player") {
        const rawId = id.slice(kind.length + 1)
        setPinnedTooltip(false)
        setSelection({ kind, id: rawId, triggerId: id })
      }
      return
    }
    const tag = under.closest<HTMLElement>(".map-tag[data-id='border-tag']")
    if (tag) {
      setPinnedTooltip(false)
      setSelection({ kind: "border-tag", triggerId: "border-tag" })
      return
    }
    if (under.closest("[data-hit='active-border']")) {
      const [wx, wz] = screenToWorld(clientX, clientY, viewportRef.current)
      setPinnedTooltip(false)
      setSelection({ kind: "border", worldX: wx, worldZ: wz, gap: 16, triggerId: "active-border" })
    }
  }, [])

  const { dragging, pointerScreen, clearPointerScreen, handlePointerDown, handlePointerMove, handlePointerEnd } =
    useMapGestures({
      stageRef,
      searchInputRef,
      viewportRef,
      animTargetRef,
      suppressClickRef,
      bounds,
      dpr,
      cancelAnimation,
      animateTo,
      onPinchStart: handlePinchStart,
      onPinchEnd: handlePinchEnd,
      setViewport,
      closeTooltip,
      restoreHoverAtPoint,
    })

  const handleZoomIn = useCallback(() => {
    closeTooltip()
    const base = animTargetRef.current ?? viewportRef.current
    const nextScale = stepScale(base.scale, 1, dpr)
    animateTo(zoomAtPoint(base, nextScale, base.width / 2, base.height / 2, bounds, dpr))
  }, [bounds, dpr, animateTo, animTargetRef, closeTooltip])

  const handleZoomOut = useCallback(() => {
    closeTooltip()
    const base = animTargetRef.current ?? viewportRef.current
    const nextScale = stepScale(base.scale, -1, dpr)
    animateTo(zoomAtPoint(base, nextScale, base.width / 2, base.height / 2, bounds, dpr))
  }, [bounds, dpr, animateTo, animTargetRef, closeTooltip])

  const handleResetSpawn = useCallback(() => {
    if (!world) return
    closeTooltip()
    const current = viewportRef.current
    const next = defaultViewport(current.width, current.height, world.border, world.spawn, bounds, dpr)
    animateTo({ ...next, x: world.spawn.x, z: world.spawn.z })
  }, [world, bounds, dpr, animateTo, closeTooltip])

  const handleSelectSearch = useCallback(
    (item: SearchResultItem) => {
      const current = animTargetRef.current ?? viewportRef.current
      const middleScale = Math.max(current.scale, 2)
      let targetScale = middleScale
      if (item.kind === "player" && world) {
        const maxCssScale = SCALE_STEPS[SCALE_STEPS.length - 1] / Math.max(dpr, 1)
        let candidateScale = middleScale
        let freed = false
        for (let guard = 0; guard < SCALE_STEPS.length + 2; guard++) {
          const check = layoutMarkers({
            spawn: world.spawn,
            stations: world.stations,
            npcs: world.npcs,
            players,
            scale: candidateScale,
            coarse: isCoarse,
            border: world.border,
          })
          if (!check.clusteredPlayerIds.has(item.player.id)) {
            targetScale = candidateScale
            freed = true
            break
          }
          if (candidateScale >= maxCssScale - 1e-4) break
          const next = stepScale(candidateScale, 1, dpr)
          if (next <= candidateScale + 1e-6) break
          candidateScale = next
        }
        if (!freed) {
          targetScale = middleScale
        }
      }
      const targetView = clampViewport({ ...current, x: item.x, z: item.z, scale: targetScale }, bounds, dpr)
      animateTo(targetView, () => {
        setPinnedTooltip(true)
        if (item.kind === "spawn") {
          setSelection({ kind: "spawn", triggerId: "spawn" })
        } else if (item.kind === "npc") {
          setSelection({ kind: "npc", id: item.npc.id, triggerId: `npc:${item.npc.id}` })
        } else if (item.kind === "station") {
          setSelection({ kind: "station", id: item.station.id, triggerId: `station:${item.station.id}` })
        } else {
          setSelection({ kind: "player", id: item.player.id, triggerId: `player:${item.player.id}` })
        }
      })
    },
    [world, players, isCoarse, bounds, dpr, animateTo, animTargetRef],
  )

  const handleMarkerEnter = useCallback((payload: MarkerEventPayload) => {
    setPinnedTooltip(false)
    setSelection(selectionFromPayload(payload))
  }, [])

  const handleMarkerFocus = useCallback(
    (payload: MarkerEventPayload) => {
      const next = selectionFromPayload(payload)
      focusedSelectionRef.current = next
      setPinnedTooltip(false)
      setSelection(next)
      if (lastInputPointerRef.current) {
        return
      }
      const current = viewportRef.current
      const topSafe = current.width < 768 ? 48 : 68
      const bottomSafe = current.width < 768 ? 84 : 48
      const offscreen =
        payload.screenX < 48 ||
        payload.screenX > current.width - 48 ||
        payload.screenY < topSafe ||
        payload.screenY > current.height - bottomSafe
      if (offscreen) {
        cancelAnimation({ settle: true })
        const settled = viewportRef.current
        setViewport(clampViewport({ ...settled, x: payload.worldX, z: payload.worldZ }, bounds, dpr))
      }
    },
    [bounds, dpr, cancelAnimation, setViewport],
  )

  const handleMarkerLeave = useCallback(
    (triggerId: string) => {
      setSelection((current) => {
        if (pinnedTooltip) return current
        if (!current || current.triggerId !== triggerId) return current
        return focusedSelectionRef.current
      })
    },
    [pinnedTooltip],
  )

  const handleMarkerBlur = useCallback(
    (triggerId: string) => {
      if (focusedSelectionRef.current?.triggerId === triggerId) {
        focusedSelectionRef.current = null
      }
      setSelection((current) => {
        if (pinnedTooltip) return current
        if (!current || current.triggerId !== triggerId) return current
        return null
      })
    },
    [pinnedTooltip],
  )

  const handleMarkerPointerDown = useCallback((payload: MarkerEventPayload) => {
    setPendingFocusPlayerId(null)
    if (payload.kind === "cluster") {
      const open =
        resolvedTriggerIdRef.current === payload.triggerId ||
        (selectionRef.current?.kind === "cluster" && selectionRef.current.triggerId === payload.triggerId)
      clusterOpenOnPointerDownRef.current = open ? payload.triggerId : null
    } else {
      clusterOpenOnPointerDownRef.current = null
    }
  }, [])

  const handleMarkerClick = useCallback(
    (payload: MarkerEventPayload) => {
      if (suppressClickRef.current) {
        suppressClickRef.current = false
        clusterOpenOnPointerDownRef.current = null
        return
      }
      const current = animTargetRef.current ?? viewportRef.current
      if (payload.kind === "cluster") {
        const keyboardTriggered = !lastInputPointerRef.current
        const wasOpenBeforeTap = keyboardTriggered
          ? resolvedTriggerIdRef.current === payload.triggerId
          : clusterOpenOnPointerDownRef.current === payload.triggerId
        clusterOpenOnPointerDownRef.current = null

        if (!isCoarse || wasOpenBeforeTap) {
          const nextScale = stepScale(stepScale(current.scale, 1, dpr), 1, dpr)
          if (nextScale <= current.scale + 1e-6) {
            setPinnedTooltip(true)
            setSelection(selectionFromPayload(payload))
            return
          }
          const firstMemberId = payload.memberIds?.[0] ?? null
          closeTooltip()
          animateTo(
            clampViewport({ ...current, x: payload.worldX, z: payload.worldZ, scale: nextScale }, bounds, dpr),
            () => {
              if (keyboardTriggered && firstMemberId) {
                setPendingFocusPlayerId(firstMemberId)
              }
            },
          )
          return
        }
        setPinnedTooltip(true)
        setSelection(selectionFromPayload(payload))
        return
      }
      clusterOpenOnPointerDownRef.current = null
      const targetView = clampViewport({ ...current, x: payload.worldX, z: payload.worldZ }, bounds, dpr)
      animateTo(targetView, () => {
        setPinnedTooltip(true)
        setSelection(selectionFromPayload(payload))
      })
    },
    [isCoarse, bounds, dpr, animateTo, animTargetRef, closeTooltip],
  )

  const handleBorderHover = useCallback(
    (clientX: number, clientY: number) => {
      if (!world?.border) return
      const [wx, wz] = screenToWorld(clientX, clientY, viewportRef.current)
      setPinnedTooltip(false)
      setSelection({
        kind: "border",
        worldX: wx,
        worldZ: wz,
        gap: 16,
        triggerId: "active-border",
      })
    },
    [world],
  )

  const handleBorderLeave = useCallback(() => {
    handleMarkerLeave("active-border")
  }, [handleMarkerLeave])

  const handleBorderTagEnter = useCallback(() => {
    setPinnedTooltip(false)
    setSelection({ kind: "border-tag", triggerId: "border-tag" })
  }, [])

  const handleBorderTagFocus = useCallback(
    (pos: [number, number]) => {
      const next: TooltipSelection = { kind: "border-tag", triggerId: "border-tag" }
      focusedSelectionRef.current = next
      setPinnedTooltip(false)
      setSelection(next)
      if (lastInputPointerRef.current) {
        return
      }
      const current = viewportRef.current
      const topSafe = current.width < 768 ? 48 : 68
      const bottomSafe = current.width < 768 ? 84 : 48
      const offscreen =
        pos[0] < 48 || pos[0] > current.width - 48 || pos[1] < topSafe || pos[1] > current.height - bottomSafe
      if (offscreen && world?.border) {
        const box = polygonBounds(world.border.points)
        if (box) {
          cancelAnimation({ settle: true })
          const settled = viewportRef.current
          setViewport(
            clampViewport({ ...settled, x: (box.minX + box.maxX) / 2, z: (box.minZ + box.maxZ) / 2 }, bounds, dpr),
          )
        }
      }
    },
    [world, bounds, dpr, cancelAnimation, setViewport],
  )

  const handleBorderTagLeave = useCallback(() => {
    handleMarkerLeave("border-tag")
  }, [handleMarkerLeave])

  const handleBorderTagBlur = useCallback(() => {
    handleMarkerBlur("border-tag")
  }, [handleMarkerBlur])

  const handleBorderTagClick = useCallback(() => {
    if (suppressClickRef.current) {
      suppressClickRef.current = false
      return
    }
    setPinnedTooltip(true)
    setSelection({ kind: "border-tag", triggerId: "border-tag" })
  }, [])

  const pointerCoords = useMemo<Point2 | null>(() => {
    if (!pointerScreen) return null
    const [wx, wz] = screenToWorld(pointerScreen.x, pointerScreen.y, viewport)
    const bx = Math.floor(wx)
    const bz = Math.floor(wz)
    if (bx < terrainBounds.minX || bx >= terrainBounds.maxX || bz < terrainBounds.minZ || bz >= terrainBounds.maxZ) {
      return null
    }
    return { x: bx, z: bz }
  }, [pointerScreen, viewport, terrainBounds])

  const resolvedTooltip = useMemo(
    () => resolveTooltipTarget(selection, world, players, viewport, markerLayout, isCoarse),
    [selection, world, players, viewport, markerLayout, isCoarse],
  )

  const staleSelection = Boolean(world && selection && resolvedTooltip === null)
  if (staleSelection) {
    setSelection(null)
    setPinnedTooltip(false)
  }

  useLayoutEffect(() => {
    resolvedTriggerIdRef.current = resolvedTooltip?.triggerId ?? null
    if (staleSelection) {
      focusedSelectionRef.current = null
    }
  }, [resolvedTooltip, staleSelection])

  useEffect(() => {
    if (!pendingFocusPlayerId || !pinsRef.current) return
    let targetId = `player:${pendingFocusPlayerId}`
    if (markerLayout.clusteredPlayerIds.has(pendingFocusPlayerId)) {
      const containerCluster = markerLayout.clusters.find((c) =>
        c.players.some((member) => member.id === pendingFocusPlayerId),
      )
      if (containerCluster) {
        targetId = containerCluster.id
      }
    }
    const buttons = pinsRef.current.querySelectorAll<HTMLButtonElement>("button.map-pin")
    for (const button of buttons) {
      if (button.dataset.id === targetId) {
        button.focus()
        break
      }
    }
    setPendingFocusPlayerId(null)
  }, [pendingFocusPlayerId, markerLayout])

  const effectiveScale = zoomTransition ? zoomTransition.targetScale : viewport.scale
  const deviceScale = effectiveScale * Math.max(dpr, 1)
  const canZoomIn = deviceScale < SCALE_STEPS[SCALE_STEPS.length - 1] * 0.99
  const canZoomOut = deviceScale > SCALE_STEPS[0] * 1.01
  const previewOn = resolvedTooltip?.kind === "border"

  if (status === "error") {
    return (
      <main className="map-gate">
        <p className="map-gate-text">Karte konnte nicht geladen werden</p>
        <button
          type="button"
          className="map-gate-button"
          onClick={() => {
            setLoadingSlow(false)
            reload()
          }}
        >
          Erneut versuchen
        </button>
      </main>
    )
  }

  return (
    <div
      ref={stageRef}
      className={`map-stage${dragging ? " dragging" : ""}${previewOn ? " map-preview-on" : ""}`}
      onPointerDown={handlePointerDown}
      onPointerMove={handlePointerMove}
      onPointerUp={handlePointerEnd}
      onPointerCancel={handlePointerEnd}
      onPointerLeave={clearPointerScreen}
      onContextMenu={(event) => event.preventDefault()}
    >
      {world ? (
        <>
          <TerrainCanvas
            terrain={world.terrain}
            border={world.border}
            viewport={viewport}
            dpr={dpr}
            onGenerationGone={reload}
            onUnauthorized={onUnauthorized}
          />
          <MapLines
            viewport={viewport}
            border={world.border}
            nextBorder={world.nextBorder}
            rails={world.rails}
            stations={world.stations}
            offsets={markerLayout.offsets}
            onBorderHover={handleBorderHover}
            onBorderLeave={handleBorderLeave}
          />
          <MapMarkers
            pinsRef={pinsRef}
            viewport={viewport}
            coarse={isCoarse}
            spawn={world.spawn}
            border={world.border}
            nextBorder={world.nextBorder}
            npcs={world.npcs}
            stations={world.stations}
            players={players}
            clusters={markerLayout.clusters}
            clusteredPlayerIds={markerLayout.clusteredPlayerIds}
            offsets={markerLayout.offsets}
            compactPlayers={markerLayout.compactPlayers}
            compactNpcs={markerLayout.compactNpcs}
            markerRects={markerLayout.rects}
            markerVisualRects={markerLayout.visualRects}
            activeTooltipId={resolvedTooltip?.triggerId ?? null}
            tooltipRect={previewOn ? tooltipRect : null}
            onMarkerEnter={handleMarkerEnter}
            onMarkerFocus={handleMarkerFocus}
            onMarkerLeave={handleMarkerLeave}
            onMarkerBlur={handleMarkerBlur}
            onMarkerPointerDown={handleMarkerPointerDown}
            onMarkerClick={handleMarkerClick}
            onBorderTagEnter={handleBorderTagEnter}
            onBorderTagFocus={handleBorderTagFocus}
            onBorderTagLeave={handleBorderTagLeave}
            onBorderTagBlur={handleBorderTagBlur}
            onBorderTagClick={handleBorderTagClick}
          />
          <MapTooltip
            target={resolvedTooltip}
            viewport={viewport}
            spawn={world.spawn}
            border={world.border}
            nextBorder={world.nextBorder}
            progress={world.progress}
            icons={world.icons ?? null}
            pinsRef={pinsRef}
            onPlacedRect={setTooltipRect}
          />
          <MapControls
            canZoomIn={canZoomIn}
            canZoomOut={canZoomOut}
            pointerCoords={pointerCoords}
            onZoomIn={handleZoomIn}
            onZoomOut={handleZoomOut}
            onResetSpawn={handleResetSpawn}
          />
        </>
      ) : showSpinner ? (
        <div className="map-gate" aria-live="polite">
          <div className="h-5 w-5 animate-spin rounded-full border-2 border-border border-t-foreground" />
        </div>
      ) : null}

      <MapSearch
        inputRef={searchInputRef}
        spawn={world?.spawn ?? null}
        npcs={world?.npcs ?? []}
        stations={world?.stations ?? []}
        players={players}
        onOpen={handleSearchOpen}
        onSelect={handleSelectSearch}
      />
    </div>
  )
}
