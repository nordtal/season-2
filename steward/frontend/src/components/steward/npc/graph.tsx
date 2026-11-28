import {
  Background,
  BackgroundVariant,
  type Connection,
  NodeChangeset,
  ReactFlow,
  ReactFlowProvider,
  useNodesStore,
  useReactFlow,
  useReactFlowStoreApi,
  useViewport,
} from "@xyflow/react"
import {
  type KeyboardEvent as ReactKeyboardEvent,
  type MouseEvent as ReactMouseEvent,
  type PointerEvent as ReactPointerEvent,
  useCallback,
  useEffect,
  useEffectEvent,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
} from "react"

import type { Dialogue, NpcMenu } from "@/lib/api"
import {
  type Language,
  NODE_WIDTH,
  type NodeSize,
  missingCount,
  nodeHeight,
  ordered,
  sizeOf,
  stepNumbers,
  stepOf,
} from "@/lib/npc"
import { t } from "@/lib/texts"
import {
  CanvasToolbar,
  MAX_ZOOM,
  MIN_ZOOM,
  buildFlowEdges,
  clampViewportToNodes,
  computeTranslateExtent,
  eventPoint,
  parseEdgeId,
  parseSourcePort,
  prefersReducedMotion,
} from "@/components/steward/npc/canvas-toolbar"
import {
  CanvasInteractionContext,
  type SourcePort,
  StepEdge,
  type StepFlowNode,
  StepNode,
} from "@/components/steward/npc/step-node"
import { stepOptionLabel } from "@/components/steward/npc/step-panel"
import { TERM_ICON } from "@/components/steward/term-icons"

/**
 * The dialogue steps on a pan/zoom React Flow canvas on desktop (`xl` and up) and as an indented list below `xl`.
 */

// The first fit shows the start step at this zoom when the whole dialogue would be smaller, so its text stays legible.
const FIT_MIN_ZOOM = 0.7
const FIT_PADDING = 16
const DEFAULT_TOOLBAR_CLEARANCE = 56
const FREE_MARGIN = 16
const MIN_PORT_DRAG_PX = 8

export type TooLong = Set<string>
export { parseEdgeId }
export type { SourcePort }

const NODE_TYPES = { step: StepNode }
const EDGE_TYPES = { step: StepEdge }

export type StepCanvasProps = {
  dialogue: Dialogue
  menus: NpcMenu[]
  selected: string | null
  selectedEdge: string | null
  tooLong: TooLong
  language: Language
  canUndo: boolean
  canRedo: boolean
  fitSignal: number
  panSignal: number
  /** The measured size of each step's card, which the canvas keeps up to date for the editor's placement. */
  sizes: Map<string, NodeSize>
  onSelect: (id: string | null) => void
  onSelectEdge: (edgeId: string | null) => void
  onFocusSelectedText: (stepId: string) => void
  onPlace: (id: string, x: number, y: number) => void
  onLink: (sourceId: string, port: SourcePort, targetId: string) => void
  onCreateFromPort: (sourceId: string, port: SourcePort, x: number, y: number) => void
  onAddLinked: (sourceId: string, port: SourcePort) => void
  onCreateAt: (x: number, y: number) => void
  onMoveStart: (targetId: string) => void
  onAddStep: () => void
  onArrange: () => void
  onUndo: () => void
  onRedo: () => void
  onLanguage: (language: Language) => void
}

function syncFlowNodes(
  prev: StepFlowNode[],
  dialogue: Dialogue,
  numbers: Map<string, number>,
  linkedMap: Map<string, boolean>,
  tooLong: Set<string>,
  selected: string | null,
  language: Language,
  menus: NpcMenu[],
  onAddLinked: (stepId: string, port: SourcePort) => void,
  onStartDrag: (stepId: string, event: ReactPointerEvent<HTMLDivElement>) => void,
): StepFlowNode[] {
  const byId = new Map(prev.map((node) => [node.id, node]))
  let changed = prev.length !== dialogue.steps.length
  const next: StepFlowNode[] = []
  for (let index = 0; index < dialogue.steps.length; index++) {
    const step = dialogue.steps[index]
    const existing = byId.get(step.id)
    const number = numbers.get(step.id) ?? 1
    const isSelected = selected === step.id
    const ariaLabel = stepOptionLabel(step, number)
    const nextData = {
      step,
      number,
      isStart: dialogue.start === step.id,
      linked: linkedMap.get(step.id) ?? false,
      missing: missingCount(step),
      tooLong: tooLong.has(step.id),
      language,
      menus,
      thenTargetNumber: step.next !== undefined ? numbers.get(step.next) : undefined,
      onAddLinked,
      onStartDrag,
    }
    if (existing) {
      const samePos = existing.dragging || (existing.position.x === step.x && existing.position.y === step.y)
      const prevData = existing.data
      const sameData =
        prevData.step === nextData.step &&
        prevData.number === nextData.number &&
        prevData.isStart === nextData.isStart &&
        prevData.linked === nextData.linked &&
        prevData.missing === nextData.missing &&
        prevData.tooLong === nextData.tooLong &&
        prevData.language === nextData.language &&
        prevData.menus === nextData.menus &&
        prevData.thenTargetNumber === nextData.thenTargetNumber &&
        prevData.onAddLinked === nextData.onAddLinked &&
        prevData.onStartDrag === nextData.onStartDrag
      if (samePos && sameData && existing.selected === isSelected && existing.ariaLabel === ariaLabel) {
        if (prev[index] !== existing) changed = true
        next.push(existing)
        continue
      }
      changed = true
      next.push({
        ...existing,
        position: existing.dragging ? existing.position : { x: step.x, y: step.y },
        selected: isSelected,
        ariaLabel,
        data: sameData ? prevData : nextData,
      })
      continue
    }
    changed = true
    next.push({
      id: step.id,
      type: "step",
      position: { x: step.x, y: step.y },
      selected: isSelected,
      ariaLabel,
      data: nextData,
    })
  }
  return changed ? next : prev
}

function StepCanvasInner({
  dialogue,
  menus,
  selected,
  selectedEdge,
  tooLong,
  language,
  canUndo,
  canRedo,
  fitSignal,
  panSignal,
  sizes,
  onSelect,
  onSelectEdge,
  onFocusSelectedText,
  onPlace,
  onLink,
  onCreateFromPort,
  onAddLinked,
  onCreateAt,
  onMoveStart,
  onAddStep,
  onArrange,
  onUndo,
  onRedo,
  onLanguage,
}: StepCanvasProps) {
  const containerRef = useRef<HTMLDivElement>(null)
  const toolbarRef = useRef<HTMLDivElement>(null)
  const { setViewport, getViewport, screenToFlowPosition } = useReactFlow()
  const store = useReactFlowStoreApi()
  const { x: viewportX, y: viewportY, zoom } = useViewport()

  const [toolbarClearance, setToolbarClearance] = useState(DEFAULT_TOOLBAR_CLEARANCE)
  const [containerSize, setContainerSize] = useState({ width: 0, height: 0 })
  const [leastZoom, setLeastZoom] = useState(MIN_ZOOM)
  const [hoverTarget, setHoverTarget] = useState<string | null>(null)
  const [connectingFrom, setConnectingFrom] = useState<string | null>(null)
  const [startGhost, setStartGhost] = useState<{ x: number; y: number } | null>(null)

  const hoverTargetRef = useRef<string | null>(null)
  const connectingRef = useRef<{
    nodeId: string
    handleId: string | null
    startX: number
    startY: number
    cancelled: boolean
    cleanup: () => void
  } | null>(null)
  const didConnectRef = useRef(false)
  const fittedOnceRef = useRef(false)

  const setHover = useCallback((id: string | null) => {
    hoverTargetRef.current = id
    setHoverTarget((prev) => (prev === id ? prev : id))
  }, [])

  const numbers = useMemo(() => stepNumbers(dialogue), [dialogue])
  const linkedMap = useMemo(() => new Map(ordered(dialogue).map((entry) => [entry.step.id, entry.linked])), [dialogue])

  useEffect(() => {
    const updateSizes = () => {
      const container = containerRef.current
      if (container) {
        const rect = container.getBoundingClientRect()
        setContainerSize((prev) =>
          prev.width === rect.width && prev.height === rect.height ? prev : { width: rect.width, height: rect.height },
        )
      }
      const toolbar = toolbarRef.current
      if (toolbar && container) {
        const cRect = container.getBoundingClientRect()
        const tRect = toolbar.getBoundingClientRect()
        const clearance = Math.ceil(tRect.bottom - cRect.top)
        if (clearance > 0) setToolbarClearance((prev) => (prev === clearance ? prev : clearance))
      }
    }
    updateSizes()
    const observer = new ResizeObserver(updateSizes)
    if (containerRef.current) observer.observe(containerRef.current)
    if (toolbarRef.current) observer.observe(toolbarRef.current)
    return () => observer.disconnect()
  }, [])

  const findStepAtPoint = useCallback((clientX: number, clientY: number): string | null => {
    const element = document.elementFromPoint(clientX, clientY)
    const card = element?.closest<HTMLElement>("[data-step]")
    return card?.dataset.step ?? null
  }, [])

  const isInsideFreeCanvas = useCallback((clientX: number, clientY: number): boolean => {
    const box = containerRef.current?.getBoundingClientRect()
    if (!box) return false
    if (clientX < box.left || clientX > box.right || clientY < box.top || clientY > box.bottom) return false
    const toolbarBox = toolbarRef.current?.getBoundingClientRect()
    if (
      toolbarBox &&
      clientX >= toolbarBox.left &&
      clientX <= toolbarBox.right &&
      clientY >= toolbarBox.top &&
      clientY <= toolbarBox.bottom
    ) {
      return false
    }
    const element = document.elementFromPoint(clientX, clientY)
    if (element?.closest("[data-canvas-toolbar], aside")) return false
    return true
  }, [])

  const onStartDrag = useCallback(
    (stepId: string, event: ReactPointerEvent<HTMLDivElement>) => {
      if (event.button !== 0) return
      event.stopPropagation()
      event.preventDefault()
      const container = event.currentTarget.closest<HTMLElement>(".npc-flow")
      const previousCursor = document.body.style.cursor
      document.body.style.cursor = "grabbing"
      const toLocal = (clientX: number, clientY: number) => {
        const rect = container?.getBoundingClientRect()
        return rect ? { x: clientX - rect.left, y: clientY - rect.top } : { x: clientX, y: clientY }
      }
      setStartGhost(toLocal(event.clientX, event.clientY))

      let cancelled = false
      let hovered: string | null = null
      const stop = () => {
        window.removeEventListener("pointermove", onMove)
        window.removeEventListener("pointerup", onUp)
        window.removeEventListener("pointercancel", onCancel)
        window.removeEventListener("keydown", onKeyDown, true)
        document.body.style.cursor = previousCursor
        setStartGhost(null)
        setHoverTarget(null)
      }
      const onMove = (moveEvent: PointerEvent) => {
        setStartGhost(toLocal(moveEvent.clientX, moveEvent.clientY))
        const over = findStepAtPoint(moveEvent.clientX, moveEvent.clientY)
        hovered = over && over !== stepId ? over : null
        setHoverTarget((prev) => (prev === hovered ? prev : hovered))
      }
      const onKeyDown = (keyEvent: KeyboardEvent) => {
        if (keyEvent.key !== "Escape") return
        keyEvent.preventDefault()
        keyEvent.stopPropagation()
        cancelled = true
        stop()
      }
      const onCancel = () => {
        cancelled = true
        stop()
      }
      const onUp = (upEvent: PointerEvent) => {
        const target = hovered ?? findStepAtPoint(upEvent.clientX, upEvent.clientY)
        stop()
        if (!cancelled && target && target !== stepId) onMoveStart(target)
      }
      window.addEventListener("pointermove", onMove)
      window.addEventListener("pointerup", onUp)
      window.addEventListener("pointercancel", onCancel)
      window.addEventListener("keydown", onKeyDown, true)
    },
    [findStepAtPoint, onMoveStart],
  )

  const [flowNodes, setFlowNodes] = useState<StepFlowNode[]>(() =>
    syncFlowNodes([], dialogue, numbers, linkedMap, tooLong, selected, language, menus, onAddLinked, onStartDrag),
  )

  // Keep React Flow node identity and `measured` state intact across edits, selection and hover.
  const syncedFlowNodes = syncFlowNodes(
    flowNodes,
    dialogue,
    numbers,
    linkedMap,
    tooLong,
    selected,
    language,
    menus,
    onAddLinked,
    onStartDrag,
  )
  if (syncedFlowNodes !== flowNodes) setFlowNodes(syncedFlowNodes)

  // A card measured here may grow while the narrow list shows instead, so no measurement outlives the canvas.
  useEffect(() => () => sizes.clear(), [sizes])

  const handleNodesChange = useCallback(
    (changes: NodeChangeset<StepFlowNode>) => {
      for (const change of changes.getByType("dimensions")) {
        if (change.dimensions) {
          sizes.set(change.id, {
            width: change.dimensions.width,
            height: change.dimensions.height,
          })
        }
      }
      const allowed = changes.toArray().filter((change) => change.type !== "remove")
      if (allowed.length === 0) return
      setFlowNodes((prev) => new NodeChangeset(allowed).applyTo(prev))
    },
    [sizes],
  )

  const edges = useMemo(
    () => buildFlowEdges(dialogue, numbers, selected, selectedEdge),
    [dialogue, numbers, selected, selectedEdge],
  )

  const sourceHandleSignature = useNodesStore((state) => {
    const parts: string[] = []
    for (const [id, node] of state.nodeLookup) {
      const source = node.internals.handleBounds?.source
      if (source) parts.push(`${id}:${source.map((handle) => handle.id ?? "").join(",")}`)
    }
    return parts.join("|")
  })

  // Withhold an edge only while its node's measured handle set has not yet refreshed after a Then/Answers switch.
  const readyEdges = useMemo(() => {
    if (sourceHandleSignature === "") return edges
    const handlesBySource = new Map<string, Set<string>>()
    for (const entry of sourceHandleSignature.split("|")) {
      const colon = entry.indexOf(":")
      if (colon === -1) continue
      const list = entry.slice(colon + 1)
      if (list === "") continue
      handlesBySource.set(entry.slice(0, colon), new Set(list.split(",")))
    }
    return edges.filter((edge) => {
      const handles = handlesBySource.get(edge.source)
      if (!handles || handles.size === 0) return true
      return handles.has(edge.sourceHandle ?? "")
    })
  }, [edges, sourceHandleSignature])

  const fitFreeArea = useCallback(
    (animate = true, fitAll = false) => {
      const box = containerRef.current?.getBoundingClientRect()
      if (!box || box.width === 0 || box.height === 0 || dialogue.steps.length === 0) return
      let minX = Infinity
      let minY = Infinity
      let maxX = -Infinity
      let maxY = -Infinity
      for (const step of dialogue.steps) {
        const size = sizeOf(step, sizes)
        minX = Math.min(minX, step.x)
        minY = Math.min(minY, step.y)
        maxX = Math.max(maxX, step.x + size.width)
        maxY = Math.max(maxY, step.y + size.height)
      }
      // Reserve 28px above the highest node so compact back-link and self-link lanes stay below the toolbar.
      const edgeTopAllowance = 28
      const boundsMinY = minY - edgeTopAllowance
      const freeW = Math.max(240, box.width - FIT_PADDING * 2)
      const freeH = Math.max(200, box.height - toolbarClearance - FIT_PADDING * 2)
      const contentW = Math.max(NODE_WIDTH, maxX - minX)
      const contentH = Math.max(120, maxY - boundsMinY)
      const rawZoom = Math.min(MAX_ZOOM, Math.min(freeW / contentW, freeH / contentH))
      const duration = animate && !prefersReducedMotion() ? 200 : 0
      const top = toolbarClearance + FIT_PADDING

      if (rawZoom >= FIT_MIN_ZOOM || fitAll) {
        // A fit asked for goes below the zoom buttons' least, so Arrange shows every step of a wide dialogue.
        setLeastZoom(Math.min(MIN_ZOOM, rawZoom))
        const x = FIT_PADDING + (freeW - contentW * rawZoom) / 2 - minX * rawZoom
        const y = top - boundsMinY * rawZoom
        void setViewport({ x, y, zoom: rawZoom }, { duration })
        return
      }
      const startStep = stepOf(dialogue, dialogue.start) ?? dialogue.steps[0]
      const x = FIT_PADDING - startStep.x * FIT_MIN_ZOOM
      const y = top - (startStep.y - edgeTopAllowance) * FIT_MIN_ZOOM
      void setViewport({ x, y, zoom: FIT_MIN_ZOOM }, { duration })
    },
    [dialogue, setViewport, sizes, toolbarClearance],
  )

  const lastFitSignalRef = useRef(-1)
  const runFit = useEffectEvent((signal: number) => {
    if (fittedOnceRef.current && signal === lastFitSignalRef.current) return
    lastFitSignalRef.current = signal
    // The first fit keeps text legible; a fit asked for later, by Arrange or a loaded version, shows every step.
    fitFreeArea(fittedOnceRef.current, fittedOnceRef.current)
    fittedOnceRef.current = true
  })

  const hasContainer = containerSize.width > 0 && containerSize.height > 0
  useEffect(() => {
    if (!hasContainer) return undefined
    const id = requestAnimationFrame(() => runFit(fitSignal))
    return () => cancelAnimationFrame(id)
  }, [fitSignal, hasContainer])

  const runPan = useEffectEvent(() => {
    if (!selected) return
    const target = stepOf(dialogue, selected)
    const box = containerRef.current?.getBoundingClientRect()
    if (!target || !box || box.width === 0 || box.height === 0) return
    const size = sizeOf(target, sizes)
    const vp = getViewport()
    const left = target.x * vp.zoom + vp.x
    const top = target.y * vp.zoom + vp.y
    const right = (target.x + size.width) * vp.zoom + vp.x
    const bottom = (target.y + size.height) * vp.zoom + vp.y
    const freeLeft = FREE_MARGIN
    const freeRight = Math.max(freeLeft + 160, box.width - FREE_MARGIN)
    const freeTop = toolbarClearance + FREE_MARGIN
    const freeBottom = box.height - FREE_MARGIN
    if (left >= freeLeft && right <= freeRight && top >= freeTop && bottom <= freeBottom) return
    let dx = 0
    if (right - left <= freeRight - freeLeft) {
      if (left < freeLeft) dx = freeLeft - left
      else if (right > freeRight) dx = freeRight - right
    } else if (left < freeLeft) {
      dx = freeLeft - left
    }
    let dy = 0
    if (bottom - top <= freeBottom - freeTop) {
      if (top < freeTop) dy = freeTop - top
      else if (bottom > freeBottom) dy = freeBottom - bottom
    } else if (top < freeTop) {
      dy = freeTop - top
    }
    if (dx === 0 && dy === 0) return
    void setViewport({ x: vp.x + dx, y: vp.y + dy, zoom: vp.zoom }, { duration: prefersReducedMotion() ? 0 : 200 })
  })

  useEffect(() => {
    if (panSignal === 0) return
    runPan()
  }, [panSignal])

  const translateExtent = useMemo(() => {
    const measuredById = new Map<string, NodeSize>()
    for (const node of syncedFlowNodes) {
      const width = node.measured?.width
      const height = node.measured?.height
      if (width !== undefined && width > 0 && height !== undefined && height > 0) {
        measuredById.set(node.id, { width, height })
      }
    }
    const sizeFor = (stepId: string, fallbackStep?: Dialogue["steps"][number]): NodeSize =>
      measuredById.get(stepId) ?? { width: NODE_WIDTH, height: fallbackStep ? nodeHeight(fallbackStep) : 124 }
    return computeTranslateExtent(dialogue, containerSize, toolbarClearance, zoom, sizeFor)
  }, [containerSize, dialogue, syncedFlowNodes, toolbarClearance, zoom])

  const handleConnect = useCallback(
    (connection: Connection) => {
      if (connectingRef.current?.cancelled) return
      if (!connection.source || !connection.target || connection.source === connection.target) return
      const hasSource = dialogue.steps.some((step) => step.id === connection.source)
      const hasTarget = dialogue.steps.some((step) => step.id === connection.target)
      if (!hasSource || !hasTarget) return
      didConnectRef.current = true
      onLink(connection.source, parseSourcePort(connection.sourceHandle), connection.target)
    },
    [dialogue.steps, onLink],
  )

  const handleConnectStart = useCallback(
    (event: MouseEvent | TouchEvent, params: { nodeId: string | null; handleId: string | null }) => {
      if (!params.nodeId) return
      const start = eventPoint(event) ?? { x: 0, y: 0 }
      didConnectRef.current = false
      setConnectingFrom(params.nodeId)

      const onPointerMove = (moveEvent: PointerEvent) => {
        const over = findStepAtPoint(moveEvent.clientX, moveEvent.clientY)
        setHover(over && over !== params.nodeId ? over : null)
      }
      const onKeyDown = (keyEvent: KeyboardEvent) => {
        if (keyEvent.key !== "Escape") return
        keyEvent.preventDefault()
        keyEvent.stopPropagation()
        if (connectingRef.current) {
          connectingRef.current.cancelled = true
          connectingRef.current.cleanup()
        }
        setConnectingFrom(null)
        setHover(null)
        store.optionsStore.getState().cancelConnection()
      }
      const cleanup = () => {
        window.removeEventListener("pointermove", onPointerMove)
        window.removeEventListener("keydown", onKeyDown, true)
      }
      connectingRef.current = {
        nodeId: params.nodeId,
        handleId: params.handleId,
        startX: start.x,
        startY: start.y,
        cancelled: false,
        cleanup,
      }
      window.addEventListener("pointermove", onPointerMove)
      window.addEventListener("keydown", onKeyDown, true)
    },
    [findStepAtPoint, setHover, store],
  )

  const handleConnectEnd = useCallback(
    (event: MouseEvent | TouchEvent) => {
      const started = connectingRef.current
      connectingRef.current = null
      started?.cleanup()
      const trackedHover = hoverTargetRef.current
      setHover(null)
      setConnectingFrom(null)
      if (!started || started.cancelled || didConnectRef.current) return
      const client = eventPoint(event)
      if (!client) return
      if (Math.hypot(client.x - started.startX, client.y - started.startY) < MIN_PORT_DRAG_PX) return
      if (!isInsideFreeCanvas(client.x, client.y)) return
      const directStep = findStepAtPoint(client.x, client.y)
      if (directStep === started.nodeId) return
      const pos = screenToFlowPosition({ x: client.x, y: client.y })
      const sourceStep = stepOf(dialogue, started.nodeId)
      if (sourceStep) {
        const sourceSize = sizeOf(sourceStep, sizes)
        if (
          pos.x >= sourceStep.x &&
          pos.x <= sourceStep.x + sourceSize.width &&
          pos.y >= sourceStep.y &&
          pos.y <= sourceStep.y + sourceSize.height
        ) {
          return
        }
      }
      const targetStep = directStep ?? trackedHover
      const port = parseSourcePort(started.handleId)
      if (targetStep && targetStep !== started.nodeId) {
        onLink(started.nodeId, port, targetStep)
        return
      }
      onCreateFromPort(started.nodeId, port, pos.x, pos.y)
    },
    [dialogue, findStepAtPoint, isInsideFreeCanvas, onCreateFromPort, onLink, screenToFlowPosition, setHover, sizes],
  )

  const handlePaneClick = useCallback(
    (event: ReactMouseEvent) => {
      if (event.detail === 2) {
        const pos = screenToFlowPosition({ x: event.clientX, y: event.clientY })
        onCreateAt(pos.x, pos.y)
        return
      }
      onSelect(null)
      onSelectEdge(null)
    },
    [onCreateAt, onSelect, onSelectEdge, screenToFlowPosition],
  )

  useLayoutEffect(() => {
    if (dialogue.steps.length === 0 || containerSize.width === 0 || containerSize.height === 0) return
    const rects = dialogue.steps.map((step) => {
      const size = sizeOf(step, sizes)
      return { x: step.x, y: step.y, width: size.width, height: size.height }
    })
    const clamped = clampViewportToNodes({ x: viewportX, y: viewportY, zoom }, rects, {
      left: 0,
      right: Math.max(160, containerSize.width),
      top: toolbarClearance,
      bottom: Math.max(toolbarClearance + 120, containerSize.height),
    })
    if (clamped) void setViewport(clamped, { duration: 0 })
  }, [
    containerSize.height,
    containerSize.width,
    dialogue.steps,
    setViewport,
    sizes,
    toolbarClearance,
    viewportX,
    viewportY,
    zoom,
  ])

  const handleCanvasKeyDownCapture = useCallback((event: ReactKeyboardEvent<HTMLDivElement>) => {
    if (
      event.key !== "ArrowUp" &&
      event.key !== "ArrowDown" &&
      event.key !== "ArrowLeft" &&
      event.key !== "ArrowRight"
    ) {
      return
    }
    const target = event.target
    if (!(target instanceof HTMLElement)) return
    if (target.closest("button, a[href], input, textarea, select, [role='button']")) return
    if (!target.closest(".react-flow__node")) return
    event.preventDefault()
    event.stopPropagation()
  }, [])

  const handleCanvasKeyDown = useCallback(
    (event: ReactKeyboardEvent<HTMLDivElement>) => {
      const target = event.target
      if (!(target instanceof HTMLElement)) return
      if (target.closest("button, a[href], input, textarea, select, [role='button']")) return
      const nodeEl = target.closest<HTMLElement>(".react-flow__node")
      const nodeId = nodeEl?.dataset.id
      if (!nodeId) return
      if (event.key !== "Enter" && event.key !== " ") return
      event.preventDefault()
      event.stopPropagation()
      if (selected !== nodeId) {
        onSelectEdge(null)
        onSelect(nodeId)
      } else if (event.key === "Enter") {
        onFocusSelectedText(nodeId)
      }
    },
    [onFocusSelectedText, onSelect, onSelectEdge, selected],
  )

  const interactionValue = useMemo(() => ({ hoverTarget, connectingFrom }), [connectingFrom, hoverTarget])
  const ariaLabelConfig = useMemo(
    () => ({
      "node.a11yDescription.default": t("steward.npcs.node-hint"),
      "node.a11yDescription.keyboardDisabled": t("steward.npcs.node-hint"),
    }),
    [],
  )

  return (
    <CanvasInteractionContext.Provider value={interactionValue}>
      <div
        ref={containerRef}
        tabIndex={-1}
        className="npc-flow relative size-full outline-none"
        role="group"
        aria-label={t("steward.npcs.graph")}
        onKeyDownCapture={handleCanvasKeyDownCapture}
        onKeyDown={handleCanvasKeyDown}
      >
        <CanvasToolbar
          toolbarRef={toolbarRef}
          language={language}
          canUndo={canUndo}
          canRedo={canRedo}
          onAddStep={onAddStep}
          onArrange={onArrange}
          onUndo={onUndo}
          onRedo={onRedo}
          onLanguage={onLanguage}
          onFit={() => fitFreeArea(true, true)}
          leastZoom={leastZoom}
        />
        <ReactFlow
          nodes={syncedFlowNodes}
          edges={readyEdges}
          nodeTypes={NODE_TYPES}
          edgeTypes={EDGE_TYPES}
          minZoom={leastZoom}
          maxZoom={MAX_ZOOM}
          translateExtent={translateExtent}
          autoPanOnConnect={false}
          panOnDrag
          panOnScroll
          zoomOnScroll={false}
          zoomOnPinch
          zoomOnDoubleClick={false}
          nodesDraggable
          nodesConnectable
          elementsSelectable
          edgesFocusable={false}
          ariaLabelConfig={ariaLabelConfig}
          deleteKeyCode={null}
          connectionLineStyle={{ stroke: "var(--primary)", strokeWidth: 2 }}
          proOptions={{ hideAttribution: true }}
          onNodesChange={handleNodesChange}
          onNodeClick={(_event, node) => {
            onSelectEdge(null)
            onSelect(node.id)
          }}
          onNodeDragStop={(_event, node) => {
            onPlace(node.id, node.position.x, node.position.y)
            onSelectEdge(null)
            onSelect(node.id)
          }}
          onEdgeClick={(_event, edge) => {
            onSelect(null)
            onSelectEdge(edge.id)
          }}
          onConnect={handleConnect}
          onConnectStart={handleConnectStart}
          onConnectEnd={handleConnectEnd}
          onPaneClick={handlePaneClick}
        >
          <Background variant={BackgroundVariant.Dots} gap={24} size={1} />
        </ReactFlow>
        {startGhost ? (
          <div
            data-start-ghost
            aria-hidden="true"
            className="pointer-events-none absolute z-20 inline-flex -translate-x-1/2 -translate-y-1/2 items-center gap-1 rounded-sm border border-primary bg-popover px-2 py-1 text-xs font-medium text-popover-foreground shadow-md"
            style={{ left: startGhost.x, top: startGhost.y }}
          >
            <TERM_ICON.start aria-hidden className="size-3 shrink-0 text-primary" />
            {t("steward.npcs.start")}
          </div>
        ) : null}
      </div>
    </CanvasInteractionContext.Provider>
  )
}

export function StepCanvas(props: StepCanvasProps) {
  return (
    <ReactFlowProvider>
      <StepCanvasInner {...props} />
    </ReactFlowProvider>
  )
}
