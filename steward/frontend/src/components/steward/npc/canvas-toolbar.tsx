import { ArrowCounterClockwiseIcon, LayoutIcon, MinusIcon, PlusIcon } from "@/components/ui/icons"
import { type CoordinateExtent, MarkerType, useReactFlow, useViewport } from "@xyflow/react"
import type { PointerEvent as ReactPointerEvent, RefObject } from "react"

import type { Dialogue, NpcMenu } from "@/lib/api"
import { type Language, LANGUAGES, NODE_WIDTH, type NodeSize, missingCount, sizeOf, stepOf } from "@/lib/npc"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import type { SourcePort, StepFlowEdge, StepFlowNode } from "@/components/steward/npc/step-node"
import { stepOptionLabel } from "@/components/steward/npc/step-panel"
import { ShortcutKeys } from "@/components/steward/kbd"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"

/** Floating single-row toolbar and pointer helpers for the desktop NPC dialogue canvas. */

export const MIN_ZOOM = 0.4
export const MAX_ZOOM = 1

export function prefersReducedMotion(): boolean {
  return typeof window !== "undefined" && window.matchMedia("(prefers-reduced-motion: reduce)").matches
}

export function parseSourcePort(handleId: string | null | undefined): SourcePort {
  if (handleId && handleId.startsWith("answer-")) {
    const index = Number(handleId.slice(7))
    if (Number.isInteger(index) && index >= 0) return index
  }
  return "then"
}

export function parseEdgeId(edgeId: string): { stepId: string; port: SourcePort } | undefined {
  const sep = edgeId.lastIndexOf(":")
  if (sep <= 0) return undefined
  const stepId = edgeId.slice(0, sep)
  const raw = edgeId.slice(sep + 1)
  if (raw === "then") return { stepId, port: "then" }
  const index = Number(raw)
  return Number.isInteger(index) && index >= 0 ? { stepId, port: index } : undefined
}

export function eventPoint(event: MouseEvent | TouchEvent): { x: number; y: number } | null {
  if ("changedTouches" in event) {
    const touch = event.changedTouches[0] ?? event.touches[0]
    return touch ? { x: touch.clientX, y: touch.clientY } : null
  }
  return { x: event.clientX, y: event.clientY }
}

export type CanvasRect = { x: number; y: number; width: number; height: number }

export type FreeArea = { left: number; right: number; top: number; bottom: number }

const FIT_MIN_ZOOM = 0.7
const FIT_PADDING = 16

/** Fits the dialogue or keeps the selected step legible when fitting every step would zoom too far out. */
export function fitDialogueViewport(
  dialogue: Dialogue,
  sizes: Map<string, NodeSize>,
  box: NodeSize,
  toolbarClearance: number,
  selected: string | null,
  fitAll: boolean,
): { x: number; y: number; zoom: number } {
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
  const top = toolbarClearance + FIT_PADDING

  if (rawZoom >= FIT_MIN_ZOOM || fitAll) {
    // Fit view and loaded versions can zoom out past the usual limit to show every step.
    const x = FIT_PADDING + (freeW - contentW * rawZoom) / 2 - minX * rawZoom
    const y = top - boundsMinY * rawZoom
    return { x, y, zoom: rawZoom }
  }
  const zoom = FIT_MIN_ZOOM
  const target = stepOf(dialogue, selected ?? undefined)
  if (target) {
    const size = sizeOf(target, sizes)
    const minOffsetX = FIT_PADDING - target.x * zoom
    const maxOffsetX = box.width - FIT_PADDING - (target.x + size.width) * zoom
    const minOffsetY = top - (target.y - edgeTopAllowance) * zoom
    const maxOffsetY = box.height - FIT_PADDING - (target.y + size.height) * zoom
    // Keep as much of the arranged graph to the left and above the selection as the canvas has room for.
    const x = Math.max(minOffsetX, Math.min(maxOffsetX, FIT_PADDING - minX * zoom))
    const y = Math.max(minOffsetY, Math.min(maxOffsetY, top - boundsMinY * zoom))
    return { x, y, zoom }
  }
  const startStep = stepOf(dialogue, dialogue.start) ?? dialogue.steps[0]
  const x = FIT_PADDING - startStep.x * zoom
  const y = top - (startStep.y - edgeTopAllowance) * zoom
  return { x, y, zoom }
}

/**
 * Clamps a viewport so at least one node intersects the free canvas area by `minOverlap` pixels.
 * Returns `null` when the viewport already keeps a node in view.
 */
export function clampViewportToNodes(
  viewport: { x: number; y: number; zoom: number },
  nodes: readonly CanvasRect[],
  freeArea: FreeArea,
  minOverlap = 48,
): { x: number; y: number; zoom: number } | null {
  if (nodes.length === 0) return null
  const freeW = freeArea.right - freeArea.left
  const freeH = freeArea.bottom - freeArea.top
  if (freeW <= 0 || freeH <= 0) return null
  const { x: vx, y: vy, zoom } = viewport
  let bestX = vx
  let bestY = vy
  let bestDist2 = Infinity
  for (const node of nodes) {
    const kx = Math.min(minOverlap, node.width * zoom, freeW / 2)
    const ky = Math.min(minOverlap, node.height * zoom, freeH / 2)
    const minVx = freeArea.left + kx - (node.x + node.width) * zoom
    const maxVx = freeArea.right - kx - node.x * zoom
    const minVy = freeArea.top + ky - (node.y + node.height) * zoom
    const maxVy = freeArea.bottom - ky - node.y * zoom
    const cx = Math.min(maxVx, Math.max(minVx, vx))
    const cy = Math.min(maxVy, Math.max(minVy, vy))
    const dist2 = (cx - vx) ** 2 + (cy - vy) ** 2
    if (dist2 <= 0.25) return null
    if (dist2 < bestDist2) {
      bestDist2 = dist2
      bestX = cx
      bestY = cy
    }
  }
  return { x: bestX, y: bestY, zoom }
}

/** Builds React Flow edges for every linked Then or answer port in the dialogue. */
export function buildFlowEdges(
  dialogue: Dialogue,
  numbers: Map<string, number>,
  selected: string | null,
  selectedEdge: string | null,
): StepFlowEdge[] {
  const list: StepFlowEdge[] = []
  for (const step of dialogue.steps) {
    const fromNum = numbers.get(step.id) ?? 1
    if (step.answers.length === 0) {
      if (step.next !== undefined && stepOf(dialogue, step.next) !== undefined) {
        const id = `${step.id}:then`
        const highlighted = selectedEdge === id || selected === step.id || selected === step.next
        const toNum = numbers.get(step.next) ?? 1
        list.push({
          id,
          type: "step",
          source: step.id,
          sourceHandle: "then",
          target: step.next,
          selected: selectedEdge === id,
          ariaLabel: t("steward.npcs.edge-label", { from: fromNum, to: toNum }),
          markerEnd: {
            type: MarkerType.ArrowClosed,
            color: highlighted ? "var(--primary)" : "var(--muted-foreground)",
            width: 16,
            height: 16,
          },
          data: { highlighted },
        })
      }
    } else {
      step.answers.forEach((answer, index) => {
        if (answer.next === undefined || stepOf(dialogue, answer.next) === undefined) return
        const id = `${step.id}:${index}`
        const highlighted = selectedEdge === id || selected === step.id || selected === answer.next
        const toNum = numbers.get(answer.next) ?? 1
        list.push({
          id,
          type: "step",
          source: step.id,
          sourceHandle: `answer-${index}`,
          target: answer.next,
          selected: selectedEdge === id,
          ariaLabel: t("steward.npcs.edge-label", { from: fromNum, to: toNum }),
          markerEnd: {
            type: MarkerType.ArrowClosed,
            color: highlighted ? "var(--primary)" : "var(--muted-foreground)",
            width: 16,
            height: 16,
          },
          data: { highlighted },
        })
      })
    }
  }
  return list
}

/** Computes React Flow's bounding box translateExtent around all dialogue steps. */
export function computeTranslateExtent(
  dialogue: Dialogue,
  containerSize: { width: number; height: number },
  toolbarClearance: number,
  zoom: number,
  getNodeSize: (stepId: string, fallbackStep?: Dialogue["steps"][number]) => NodeSize,
): CoordinateExtent | undefined {
  if (dialogue.steps.length === 0 || containerSize.width === 0 || containerSize.height === 0) return undefined
  let minX = Infinity
  let minY = Infinity
  let maxX = -Infinity
  let maxY = -Infinity
  for (const step of dialogue.steps) {
    const size = getNodeSize(step.id, step)
    minX = Math.min(minX, step.x)
    minY = Math.min(minY, step.y)
    maxX = Math.max(maxX, step.x + size.width)
    maxY = Math.max(maxY, step.y + size.height)
  }
  const visibleW = Math.max(160, containerSize.width)
  const visibleH = Math.max(160, containerSize.height - toolbarClearance)
  const keepVisible = 96
  const padLeft = Math.max(80, (visibleW - keepVisible) / zoom)
  const padRight = Math.max(80, (containerSize.width - keepVisible) / zoom)
  const padTop = Math.max(80, (containerSize.height - keepVisible) / zoom)
  const padBottom = Math.max(80, (visibleH - keepVisible) / zoom)
  return [
    [minX - padLeft, minY - padTop],
    [maxX + padRight, maxY + padBottom],
  ]
}

export type CanvasToolbarProps = {
  toolbarRef: RefObject<HTMLDivElement | null>
  language: Language
  canUndo: boolean
  canRedo: boolean
  onAddStep: () => void
  onArrange: () => void
  onUndo: () => void
  onRedo: () => void
  onLanguage: (language: Language) => void
  onFit: () => void
  /** The least zoom Zoom out reaches, below `MIN_ZOOM` after a fit went there. */
  leastZoom: number
}

export function CanvasToolbar({
  toolbarRef,
  language,
  canUndo,
  canRedo,
  onAddStep,
  onArrange,
  onUndo,
  onRedo,
  onLanguage,
  onFit,
  leastZoom,
}: CanvasToolbarProps) {
  const { zoomIn, zoomOut } = useReactFlow()
  const { zoom } = useViewport()
  const duration = prefersReducedMotion() ? 0 : 150
  return (
    <div
      ref={toolbarRef}
      data-canvas-toolbar
      className="absolute top-3 left-3 z-10 flex max-w-[calc(100%-(--spacing(6)))] flex-wrap items-center gap-0.5 rounded-lg border bg-popover p-1 text-popover-foreground shadow-md"
    >
      <div className="flex shrink-0 items-center gap-0.5">
        <Button type="button" variant="ghost" className="gap-1 px-1.5" onClick={onAddStep}>
          <PlusIcon aria-hidden />
          {t("steward.npcs.add-step")}
        </Button>
        <Button type="button" variant="ghost" className="gap-1 px-1.5" onClick={onArrange}>
          <LayoutIcon aria-hidden />
          {t("steward.npcs.arrange")}
        </Button>
      </div>
      <span className="mx-0.5 h-4 w-px shrink-0 bg-border" aria-hidden />
      <div className="flex shrink-0 items-center">
        <Hint
          tip={
            <span className="inline-flex items-center gap-1.5">
              <span>{t("steward.npcs.undo")}</span>
              <ShortcutKeys keys="Mod+Z" />
            </span>
          }
        >
          <Button
            type="button"
            variant="ghost"
            size="icon"
            disabled={!canUndo}
            aria-label={t("steward.npcs.undo")}
            onClick={onUndo}
          >
            <ArrowCounterClockwiseIcon aria-hidden />
          </Button>
        </Hint>
        <Hint
          tip={
            <span className="inline-flex items-center gap-1.5">
              <span>{t("steward.npcs.redo")}</span>
              <ShortcutKeys keys="Mod+Shift+Z" />
              <ShortcutKeys keys="Mod+Y" />
            </span>
          }
        >
          <Button
            type="button"
            variant="ghost"
            size="icon"
            disabled={!canRedo}
            aria-label={t("steward.npcs.redo")}
            onClick={onRedo}
          >
            <ArrowCounterClockwiseIcon aria-hidden className="-scale-x-100" />
          </Button>
        </Hint>
      </div>
      <span className="mx-0.5 h-4 w-px shrink-0 bg-border" aria-hidden />
      <div
        role="group"
        aria-label={t("steward.npcs.canvas-language")}
        className="flex shrink-0 items-center rounded-md border border-border bg-card p-0.5"
      >
        {LANGUAGES.map((code) => (
          <button
            key={code}
            type="button"
            aria-pressed={language === code}
            className={cn(
              "rounded-sm px-2 py-1 pointer-coarse:min-h-control pointer-coarse:min-w-control text-caption font-medium outline-none transition-colors focus-visible:ring-2 focus-visible:ring-ring",
              language === code ? "bg-control text-foreground" : "text-muted-foreground hover:text-foreground",
            )}
            onClick={() => onLanguage(code)}
          >
            {t("steward.npcs.language", { language: code })}
          </button>
        ))}
      </div>
      <span className="mx-0.5 h-4 w-px shrink-0 bg-border" aria-hidden />
      <div className="flex shrink-0 items-center">
        <Hint tip={t("steward.npcs.zoom-out")}>
          <Button
            type="button"
            variant="ghost"
            size="icon"
            disabled={zoom <= leastZoom + 0.01}
            aria-label={t("steward.npcs.zoom-out")}
            onClick={() => void zoomOut({ duration })}
          >
            <MinusIcon aria-hidden />
          </Button>
        </Hint>
        <span className="w-8 text-center text-caption text-muted-foreground tnum">{Math.round(zoom * 100)}%</span>
        <Hint tip={t("steward.npcs.zoom-in")}>
          <Button
            type="button"
            variant="ghost"
            size="icon"
            disabled={zoom >= MAX_ZOOM - 0.01}
            aria-label={t("steward.npcs.zoom-in")}
            onClick={() => void zoomIn({ duration })}
          >
            <PlusIcon aria-hidden />
          </Button>
        </Hint>
        <Button type="button" variant="ghost" className="px-1.5" onClick={onFit}>
          {t("steward.npcs.fit")}
        </Button>
      </div>
    </div>
  )
}

/** Syncs React Flow nodes from dialogue state while reusing unchanged node objects. */
export function syncFlowNodes(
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
