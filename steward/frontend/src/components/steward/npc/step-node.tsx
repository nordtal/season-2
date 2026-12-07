import { ArrowRightIcon, ArrowSquareOutIcon, PlusIcon, SquareIcon } from "@/components/ui/icons"
import {
  BaseEdge,
  type Edge,
  type EdgeProps,
  Handle,
  type Node,
  type NodeProps,
  Position,
  getBezierPath,
  useUpdateNodeInternals,
} from "@xyflow/react"
import {
  createContext,
  memo,
  useContext,
  useLayoutEffect,
  useRef,
  useState,
  type PointerEvent as ReactPointerEvent,
} from "react"

import type { NpcMenu, NpcStep } from "@/lib/api"
import type { Language } from "@/lib/npc"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import { menuName } from "@/components/steward/npc/step-panel"
import { Hint, StatusBadge } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Badge } from "@/components/ui/badge"

/** The custom React Flow node card, output ports, status badge, and edge path for dialogue steps. */

export type SourcePort = "then" | number

export type CanvasInteraction = {
  hoverTarget: string | null
  connectingFrom: string | null
}

/** Transient drag state kept outside React Flow's `nodes` array so hovering never rebuilds nodes. */
export const CanvasInteractionContext = createContext<CanvasInteraction>({
  hoverTarget: null,
  connectingFrom: null,
})

export type ObstacleRect = { id: string; x: number; y: number; width: number; height: number }

/** Measured node rectangles used by `StepEdge` for obstacle-aware routing so edges never cross step cards or titles. */
export const CanvasObstaclesContext = createContext<readonly ObstacleRect[]>([])

export type StepNodeData = {
  step: NpcStep
  number: number
  isStart: boolean
  linked: boolean
  missing: number
  tooLong: boolean
  language: Language
  menus: NpcMenu[]
  thenTargetNumber?: number
  onAddLinked: (stepId: string, port: SourcePort) => void
  onStartDrag: (stepId: string, event: ReactPointerEvent<HTMLDivElement>) => void
}

export type StepFlowNode = Node<StepNodeData, "step">

export type StepEdgeData = {
  highlighted: boolean
}

export type StepFlowEdge = Edge<StepEdgeData, "step">

/** Worst-state status badge: missing texts first, then too long, then not linked. At most one badge renders. */
export function StepBadge({ missing, tooLong, linked }: { missing: number; tooLong: boolean; linked: boolean }) {
  if (missing > 0) {
    return (
      <StatusBadge tone="down" className="shrink-0 whitespace-nowrap text-body">
        {t("steward.npcs.missing-count", { count: missing })}
      </StatusBadge>
    )
  }
  if (tooLong) {
    return (
      <StatusBadge tone="warn" className="shrink-0 whitespace-nowrap text-body">
        {t("steward.npcs.too-long-short")}
      </StatusBadge>
    )
  }
  if (!linked) {
    return (
      <StatusBadge tone="idle" className="shrink-0 whitespace-nowrap text-body">
        {t("steward.npcs.unlinked")}
      </StatusBadge>
    )
  }
  return null
}

/**
 * A 12px port dot inside a 32px hit area on the right edge of a row, filled only while it leads to another step, plus a
 * 32px add button when `onAdd` is given.
 */
function OutputPort({ id, open, onAdd }: { id: string; open: boolean; onAdd?: () => void }) {
  return (
    <div className="nodrag relative flex shrink-0 items-center">
      {open && onAdd ? (
        <Hint tip={t("steward.npcs.add-linked-step")}>
          <button
            type="button"
            aria-label={t("steward.npcs.add-linked-step")}
            className="flex size-6 items-center justify-center rounded-sm text-muted-foreground outline-none hover:bg-accent hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring"
            onClick={(event) => {
              event.stopPropagation()
              onAdd()
            }}
          >
            <PlusIcon aria-hidden className="size-3" />
          </button>
        </Hint>
      ) : null}
      <div className="relative -mr-5 flex size-8 items-center justify-center">
        <Handle
          id={id}
          type="source"
          position={Position.Right}
          className={cn(
            "!static !size-3 !transform-none !rounded-full !border-2 transition-colors after:absolute after:top-1/2 after:left-1/2 after:size-8 after:-translate-x-1/2 after:-translate-y-1/2 after:content-['']",
            open ? "!border-muted-foreground !bg-card" : "!border-primary !bg-primary",
          )}
        />
      </div>
    </div>
  )
}

/** A label of one line, or two with `wrap`, that shows its full text in a tooltip only when it is cut. */
function TruncatedLabel({
  text,
  tip,
  lang,
  wrap = false,
  className,
}: {
  text: string
  tip?: string
  lang?: Language
  wrap?: boolean
  className?: string
}) {
  const ref = useRef<HTMLSpanElement>(null)
  const [truncated, setTruncated] = useState(false)
  const check = () => {
    const el = ref.current
    const over = el !== null && (el.scrollWidth > el.clientWidth || el.scrollHeight > el.clientHeight)
    setTruncated((prev) => (prev === over ? prev : over))
  }
  return (
    <Hint tip={truncated && tip ? tip : undefined}>
      <span
        ref={ref}
        lang={lang}
        className={cn("min-w-0 flex-1", wrap ? "line-clamp-2" : "truncate", className)}
        onPointerEnter={check}
        onFocus={check}
      >
        {text}
      </span>
    </Hint>
  )
}

export const StepNode = memo(function StepNode({ data, selected }: NodeProps<StepFlowNode>) {
  const {
    step,
    number,
    isStart,
    linked,
    missing,
    tooLong,
    language,
    menus,
    thenTargetNumber,
    onAddLinked,
    onStartDrag,
  } = data
  const updateNodeInternals = useUpdateNodeInternals()
  const { hoverTarget, connectingFrom } = useContext(CanvasInteractionContext)
  const dropTarget = hoverTarget === step.id
  const showTargetHandle = connectingFrom !== null && connectingFrom !== step.id
  const body = step.pages[0]?.[language]?.trim() ?? ""
  const hasAnswers = step.answers.length > 0
  const thenOpen = !hasAnswers && step.next === undefined && step.menu === undefined
  const thenLabel =
    step.menu !== undefined
      ? menuName(menus, step.menu, language)
      : step.next !== undefined
        ? t("steward.npcs.step-number", { number: thenTargetNumber ?? 1 })
        : t("steward.npcs.end")

  // A wrapped answer moves the ports below it without resizing the card, so React Flow must measure them again.
  const rowsShown = step.answers.map((answer) => answer.text[language]).join("\n")
  const shownRef = useRef(rowsShown)
  useLayoutEffect(() => {
    if (shownRef.current === rowsShown) return
    shownRef.current = rowsShown
    updateNodeInternals(step.id)
  }, [rowsShown, step.id, updateNodeInternals])

  return (
    <div
      data-step={step.id}
      className={cn(
        "relative flex w-npc-node flex-col rounded-lg border bg-card text-left text-card-foreground shadow-sm transition-shadow",
        selected && "border-primary bg-accent/30 shadow-md",
        dropTarget && "border-primary ring-2 ring-primary",
      )}
    >
      <Handle
        type="target"
        position={Position.Left}
        className={cn(
          "!top-5 !size-3 !rounded-full !border-2 !border-primary !bg-card transition-opacity",
          showTargetHandle ? "opacity-100" : "pointer-events-none opacity-0",
        )}
      />
      <div className="flex flex-wrap items-center gap-x-1.5 gap-y-1 px-3 pt-3 pb-1.5">
        <span className="shrink-0 text-npc-body font-medium text-muted-foreground tnum">
          {t("steward.npcs.step-number", { number })}
        </span>
        {isStart ? (
          <Hint tip={t("steward.npcs.drag-start")}>
            <div
              aria-hidden="true"
              data-start-flag={step.id}
              onPointerDown={(event) => onStartDrag(step.id, event)}
              className="nodrag -mx-1 -my-2 inline-flex min-h-8 min-w-8 cursor-grab items-center justify-center px-1 py-2 active:cursor-grabbing"
            >
              <span className="inline-flex items-center gap-1 rounded-sm bg-secondary px-1.5 py-0.5 text-body font-medium text-secondary-foreground">
                <TERM_ICON.start aria-hidden className="size-3 shrink-0 text-primary" />
                {t("steward.npcs.start")}
              </span>
            </div>
          </Hint>
        ) : null}
        {step.pages.length > 1 ? (
          <Badge variant="outline" className="shrink-0 px-1.5 text-body tnum">
            {t("steward.npcs.page-count", { count: step.pages.length })}
          </Badge>
        ) : null}
        <span className="ml-auto flex shrink-0 justify-end">
          <StepBadge missing={missing} tooLong={tooLong} linked={linked} />
        </span>
      </div>

      <div className="px-3 pb-2.5">
        <p
          lang={language}
          className={cn("line-clamp-3 text-npc-title leading-snug", body === "" && "text-muted-foreground")}
        >
          {body || t("steward.npcs.no-text")}
        </p>
      </div>

      <div className="flex flex-col gap-1 border-t border-border/60 px-3 py-2">
        {hasAnswers ? (
          step.answers.map((answer, index) => {
            const text = answer.text[language].trim()
            const hasMenu = answer.menu !== undefined
            const open = !hasMenu && answer.next === undefined
            return (
              <div
                key={index}
                data-row-kind={hasMenu ? "action" : "answer"}
                className="flex min-h-8 items-center justify-between gap-1.5 rounded-md bg-secondary py-1 pr-1 pl-2 text-npc-body leading-snug text-secondary-foreground"
              >
                <span className="flex size-5 shrink-0 items-center justify-center rounded-sm border border-input bg-control text-body font-medium text-muted-foreground tnum">
                  {index + 1}
                </span>
                <TruncatedLabel
                  text={text || t("steward.npcs.no-text")}
                  tip={text || undefined}
                  lang={language}
                  wrap
                  className={cn(text === "" && "text-muted-foreground")}
                />
                {hasMenu ? (
                  <span className="inline-flex max-w-28 shrink-0 items-center gap-1 rounded-sm bg-control px-1.5 py-0.5 text-caption font-medium text-foreground">
                    <ArrowSquareOutIcon aria-hidden className="size-3 shrink-0 text-muted-foreground" />
                    <span className="truncate">{menuName(menus, answer.menu!, language)}</span>
                  </span>
                ) : open ? (
                  <>
                    <span className="sr-only">, </span>
                    <span className="shrink-0 text-body text-muted-foreground">{t("steward.npcs.end")}</span>
                  </>
                ) : null}
                <OutputPort
                  id={`answer-${index}`}
                  open={open || hasMenu}
                  onAdd={hasMenu ? undefined : () => onAddLinked(step.id, index)}
                />
              </div>
            )
          })
        ) : step.menu !== undefined ? (
          <div
            data-row-kind="action"
            className="flex min-h-8 items-center justify-between gap-2 rounded-md bg-accent pr-1 pl-2 text-npc-body font-medium text-accent-foreground"
          >
            <ArrowSquareOutIcon aria-hidden className="size-3 shrink-0 text-muted-foreground" />
            <TruncatedLabel text={thenLabel} tip={thenLabel} />
            <OutputPort id="then" open />
          </div>
        ) : (
          <div
            data-row-kind={thenOpen ? "end" : "continue"}
            className="flex min-h-8 items-center justify-between gap-2 pr-1 pl-1 text-npc-body text-muted-foreground"
          >
            {thenOpen ? (
              <SquareIcon aria-hidden className="size-3 shrink-0 text-muted-foreground/70" />
            ) : (
              <ArrowRightIcon aria-hidden className="size-3 shrink-0 text-muted-foreground" />
            )}
            <TruncatedLabel text={thenLabel} tip={thenLabel} className="tnum" />
            <OutputPort id="then" open={thenOpen} onAdd={() => onAddLinked(step.id, "then")} />
          </div>
        )}
      </div>
    </div>
  )
})

/** Orthogonal SVG path with quadratic rounded corners so back-links and self-links never overshoot their lane. */
function roundedPath(points: ReadonlyArray<readonly [number, number]>, radius = 10): string {
  if (points.length < 2) return ""
  const parts: string[] = [`M ${points[0][0]} ${points[0][1]}`]
  for (let index = 1; index < points.length - 1; index++) {
    const [px, py] = points[index - 1]
    const [cx, cy] = points[index]
    const [nx, ny] = points[index + 1]
    const d1 = Math.hypot(cx - px, cy - py)
    const d2 = Math.hypot(nx - cx, ny - cy)
    const r = Math.min(radius, d1 / 2, d2 / 2)
    const bx = cx - ((cx - px) / d1) * r
    const by = cy - ((cy - py) / d1) * r
    const ax = cx + ((nx - cx) / d2) * r
    const ay = cy + ((ny - cy) / d2) * r
    parts.push(`L ${bx} ${by}`, `Q ${cx} ${cy} ${ax} ${ay}`)
  }
  const last = points[points.length - 1]
  parts.push(`L ${last[0]} ${last[1]}`)
  return parts.join(" ")
}

const OBSTACLE_PAD = 14
const LANE_CLEARANCE = 22

function horizontalHitsObstacle(minX: number, maxX: number, minY: number, maxY: number, rect: ObstacleRect): boolean {
  return (
    rect.x - OBSTACLE_PAD < maxX &&
    rect.x + rect.width + OBSTACLE_PAD > minX &&
    rect.y - OBSTACLE_PAD < maxY &&
    rect.y + rect.height + OBSTACLE_PAD > minY
  )
}

function clearLaneY(
  obstacles: readonly ObstacleRect[],
  minX: number,
  maxX: number,
  preferredY: number,
  preferTop: boolean,
): number {
  const spanning = obstacles.filter((rect) => rect.x - OBSTACLE_PAD < maxX && rect.x + rect.width + OBSTACLE_PAD > minX)
  if (spanning.length === 0) return preferredY
  const minTop = Math.min(...spanning.map((rect) => rect.y)) - LANE_CLEARANCE
  const maxBottom = Math.max(...spanning.map((rect) => rect.y + rect.height)) + LANE_CLEARANCE
  if (preferTop) return Math.min(preferredY, minTop)
  return Math.abs(preferredY - minTop) <= Math.abs(maxBottom - preferredY) ? minTop : maxBottom
}

/** Smooth bezier forward edge when clear, or an obstacle-aware orthogonal path avoiding every step card and title. */
export function StepEdge(props: EdgeProps<StepFlowEdge>) {
  const {
    id,
    source,
    target,
    sourceX,
    sourceY,
    targetX,
    targetY,
    sourcePosition,
    targetPosition,
    selected,
    data,
    markerEnd,
  } = props
  const obstacles = useContext(CanvasObstaclesContext)
  const highlighted = selected || data?.highlighted === true
  let edgePath: string
  if (source === target) {
    const stub = 24
    const laneY = clearLaneY(obstacles, targetX - stub, sourceX + stub, targetY - 34, true)
    edgePath = roundedPath([
      [sourceX, sourceY],
      [sourceX + stub, sourceY],
      [sourceX + stub, laneY],
      [targetX - stub, laneY],
      [targetX - stub, targetY],
      [targetX, targetY],
    ])
  } else if (targetX <= sourceX + 24) {
    const stub = 24
    const minX = Math.min(sourceX, targetX) - stub
    const maxX = Math.max(sourceX, targetX) + stub
    const laneY = clearLaneY(obstacles, minX, maxX, Math.min(sourceY, targetY) - 40, true)
    edgePath = roundedPath([
      [sourceX, sourceY],
      [sourceX + stub, sourceY],
      [sourceX + stub, laneY],
      [targetX - stub, laneY],
      [targetX - stub, targetY],
      [targetX, targetY],
    ])
  } else {
    const intermediate = obstacles.filter(
      (rect) =>
        rect.id !== source &&
        rect.id !== target &&
        horizontalHitsObstacle(sourceX + 8, targetX - 8, Math.min(sourceY, targetY), Math.max(sourceY, targetY), rect),
    )
    if (intermediate.length > 0) {
      const stub = 24
      const laneY = clearLaneY(obstacles, sourceX + stub, targetX - stub, (sourceY + targetY) / 2, false)
      edgePath = roundedPath([
        [sourceX, sourceY],
        [sourceX + stub, sourceY],
        [sourceX + stub, laneY],
        [targetX - stub, laneY],
        [targetX - stub, targetY],
        [targetX, targetY],
      ])
    } else {
      ;[edgePath] = getBezierPath({ sourceX, sourceY, targetX, targetY, sourcePosition, targetPosition })
    }
  }
  return (
    <BaseEdge
      id={id}
      path={edgePath}
      markerEnd={markerEnd}
      style={{
        stroke: highlighted ? "var(--primary)" : "var(--muted-foreground)",
        strokeWidth: highlighted ? 2 : 1.5,
      }}
    />
  )
}
