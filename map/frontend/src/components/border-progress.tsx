import type { BorderInfo, GameIcons, ProgressInfo } from "@/lib/types"

const ICON_CELL = 32
const ICON_SIZE = 16

export interface BorderProgressProps {
  border: BorderInfo
  nextBorder: BorderInfo | null
  progress: ProgressInfo | null
  icons?: GameIcons | null
}

/** Renders the milestone progress tooltip with item icons and concrete German task descriptions. */
export function BorderProgress({ border, nextBorder, progress, icons = null }: BorderProgressProps) {
  const steps = progress?.steps ?? []
  const active = progress?.active ?? null
  const lastStep = steps.length > 0 ? steps[steps.length - 1] : null
  const activeOpensNextBorder = lastStep?.state === "active"
  const showThenRow = nextBorder !== null && !activeOpensNextBorder

  return (
    <div>
      <h2 className="map-tooltip-title">{border.name} Blöcke</h2>

      {steps.length > 0 ? (
        <div className="map-progress-steps" aria-hidden="true">
          {steps.map((step, index) => {
            const share =
              step.state === "done" ? 1 : step.state === "active" ? Math.min(Math.max(step.share ?? 0, 0), 1) : 0
            return (
              <span key={index} className="map-progress-step">
                <span
                  className={step.state === "active" ? "map-progress-step-fill active" : "map-progress-step-fill"}
                  style={{ width: `${Math.round(share * 100)}%` }}
                />
              </span>
            )
          })}
        </div>
      ) : null}

      {active ? (
        <div className="map-progress-goals">
          <span className="map-progress-now">
            <ItemIcon icons={icons} item={active.icon} />
            <span>{active.name}</span>
          </span>
          {active.objectives.map((objective, index) => {
            const share = Math.min(Math.max(objective.share, 0), 1)
            const done = share >= 1
            return (
              <ObjectiveRow
                key={`${objective.name}-${index}`}
                name={objective.name}
                icon={objective.icon}
                icons={icons}
                share={share}
                done={done}
              />
            )
          })}
        </div>
      ) : null}

      {showThenRow ? (
        <div className="map-progress-then">
          <span>Nächste Größe</span>
          <strong>{nextBorder.name} Blöcke</strong>
        </div>
      ) : null}
    </div>
  )
}

function ItemIcon({ icons, item }: { icons: GameIcons | null; item?: string | null }) {
  if (!icons || icons.columns <= 0) {
    return null
  }
  const slot = item ? icons.slots[item] : undefined
  if (slot === undefined) {
    return <span aria-hidden="true" className="map-item-icon" />
  }
  const scale = ICON_SIZE / ICON_CELL
  const offsetX = (slot % icons.columns) * ICON_SIZE
  const offsetY = Math.floor(slot / icons.columns) * ICON_SIZE
  return (
    <span
      aria-hidden="true"
      className="map-item-icon pixelated"
      data-icon={item ?? undefined}
      style={{
        backgroundImage: `url(${icons.url})`,
        backgroundSize: `${icons.columns * ICON_CELL * scale}px auto`,
        backgroundPosition: `${offsetX === 0 ? "0px" : `-${offsetX}px`} ${offsetY === 0 ? "0px" : `-${offsetY}px`}`,
      }}
    />
  )
}

function ObjectiveRow({
  name,
  icon,
  icons,
  share,
  done,
}: {
  name: string
  icon?: string | null
  icons: GameIcons | null
  share: number
  done: boolean
}) {
  return (
    <>
      <span className={done ? "map-progress-goal map-progress-done" : "map-progress-goal"}>
        <ItemIcon icons={icons} item={icon} />
        <span className="map-progress-goal-name">{name}</span>
      </span>
      <span className="map-meter" aria-hidden="true">
        <span
          className={done ? "map-meter-fill full" : "map-meter-fill"}
          style={{ width: `${Math.round(share * 100)}%` }}
        />
      </span>
    </>
  )
}
