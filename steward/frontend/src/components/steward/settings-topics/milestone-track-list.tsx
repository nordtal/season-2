import { CheckIcon } from "@/components/ui/icons"
import { useRef, useState, type KeyboardEvent } from "react"

import { AskThenAct } from "@/components/steward/ask-then-act"
import { GameIcon } from "@/components/steward/game-icon"
import { useScrollFade } from "@/components/steward/scroll-fade"
import { objectiveHeadingId, type MilestoneRow } from "@/components/steward/settings-topics/milestone-objectives"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
import { Progress } from "@/components/ui/progress"
import type { AppliedMilestone, GameIcons, MilestoneResolvedName, SmpMilestone, SmpObjective } from "@/lib/api"
import { date } from "@/lib/format"
import { useResetTrack } from "@/lib/queries"
import { choice, t } from "@/lib/texts"
import { cn } from "@/lib/utils"

export type TrackSelection = { kind: "editable"; clientId: string } | { kind: "unmatched"; key: string }

/** Interactive milestone track rail with sibling milestone and objective buttons and unmatched live rows. */
export function MilestonesTrackList({
  listId,
  inspectorId,
  isPhone,
  rows,
  milestoneClientIds,
  objectiveClientIds,
  unmatchedLive,
  liveAvailable,
  liveByKey,
  appliedByKey,
  storedObjectivesByMilestone,
  resolvedMilestoneNames,
  resolvedObjectiveNames,
  effectiveSelection,
  activeRovingId,
  atlas,
  unlockLabels,
  unlockIcons,
  typeIcons,
  onRegisterTrigger,
  onFocusRoving,
  onSelectEditable,
  onSelectUnmatched,
  onTrackKeyDown,
}: {
  listId: string
  inspectorId: string
  isPhone: boolean
  rows: readonly MilestoneRow[]
  milestoneClientIds: readonly string[]
  objectiveClientIds: Readonly<Record<string, readonly string[]>>
  unmatchedLive: readonly SmpMilestone[]
  liveAvailable: boolean
  liveByKey: ReadonlyMap<string, SmpMilestone>
  appliedByKey: ReadonlyMap<string, AppliedMilestone>
  storedObjectivesByMilestone: ReadonlyMap<string, ReadonlyMap<string, SmpObjective>>
  resolvedMilestoneNames: ReadonlyMap<string, MilestoneResolvedName>
  resolvedObjectiveNames: ReadonlyMap<string, MilestoneResolvedName>
  effectiveSelection: TrackSelection | null
  activeRovingId: string | null
  atlas: GameIcons | undefined
  unlockLabels: Record<string, string> | undefined
  unlockIcons: Record<string, string> | undefined
  typeIcons: Record<string, string> | undefined
  onRegisterTrigger: (id: string, el: HTMLButtonElement | null) => void
  onFocusRoving: (id: string) => void
  onSelectEditable: (clientId: string, objHeading?: string) => void
  onSelectUnmatched: (key: string) => void
  onTrackKeyDown: (event: KeyboardEvent<HTMLElement>) => void
}) {
  const mainStripRef = useRef<HTMLOListElement>(null)
  const unmatchedStripRef = useRef<HTMLOListElement>(null)
  const mainFade = useScrollFade(mainStripRef, "horizontal", !isPhone && rows.length > 0)
  const unmatchedFade = useScrollFade(unmatchedStripRef, "horizontal", !isPhone && unmatchedLive.length > 0)

  return (
    <div onKeyDown={onTrackKeyDown} className="flex flex-col gap-4">
      {rows.length === 0 && unmatchedLive.length === 0 ? (
        <p className="text-caption text-muted-foreground">{t("steward.settings-kit.milestones-empty")}</p>
      ) : (
        <div className="relative min-w-0">
          <ol
            ref={mainStripRef}
            id={listId}
            onScroll={mainFade.onScroll}
            aria-label={t("steward.game.milestones-track-list")}
            className={cn(isPhone ? "flex flex-col gap-3" : "flex flex-row gap-3 overflow-x-auto pb-2")}
          >
            {rows.map((row, mIdx) => {
              const mClientId = milestoneClientIds[mIdx] ?? `m-${mIdx}`
              const msRoving = `ms:${mClientId}`
              const live = liveByKey.get(row.key)
              const resolved = resolvedMilestoneNames.get(row.key)
              const displayName =
                (row.name ?? "").trim() ||
                resolved?.en ||
                row.key ||
                t("steward.settings-kit.milestones-numbered", { index: mIdx + 1 })
              const isSelected = effectiveSelection?.kind === "editable" && effectiveSelection.clientId === mClientId
              const isActiveStep = live?.state === "ACTIVE"
              const unlockLabel = unlockLabels?.[row.unlocks] ?? choice(row.unlocks)
              const unlockIcon = unlockIcons?.[row.unlocks]
              const objIds = objectiveClientIds[mClientId] ?? []
              const storedObjs = storedObjectivesByMilestone.get(row.key)

              return (
                <li
                  key={mClientId}
                  className={cn(
                    "flex flex-col gap-2 rounded-lg border bg-card p-3 transition-colors",
                    !isPhone && "w-64 shrink-0",
                    isSelected ? "border-primary bg-control ring-1 ring-primary" : "border-border",
                  )}
                >
                  <button
                    ref={(el) => onRegisterTrigger(msRoving, el)}
                    type="button"
                    tabIndex={activeRovingId === msRoving ? 0 : -1}
                    aria-pressed={isSelected}
                    aria-controls={inspectorId}
                    aria-current={isActiveStep ? "step" : undefined}
                    onFocus={() => onFocusRoving(msRoving)}
                    onClick={() => onSelectEditable(mClientId)}
                    className={cn(
                      "-mx-1.5 -my-1 flex min-w-0 flex-col items-start gap-1 rounded-md px-1.5 py-1 text-left outline-none transition-colors pointer-coarse:min-h-control active:bg-control-hover focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset",
                      isSelected ? "hover:bg-control-hover" : "hover:bg-control/60",
                    )}
                  >
                    <span className="w-full truncate text-body font-semibold text-foreground">{displayName}</span>
                    <span className="text-caption text-muted-foreground">
                      {live
                        ? live.state === "UNLOCKED"
                          ? t("steward.game.unlocked", { at: date(live.unlocked) })
                          : live.state === "ACTIVE"
                            ? t("steward.game.active")
                            : t("steward.game.locked")
                        : liveAvailable
                          ? t("steward.game.milestones-pending-reload")
                          : ""}
                    </span>
                    <span className="inline-flex max-w-full items-center gap-1.5 text-caption text-muted-foreground">
                      {unlockIcon ? <GameIcon icons={atlas} item={unlockIcon} size={16} /> : null}
                      <span className="truncate">{unlockLabel}</span>
                    </span>
                  </button>

                  {row.objectives.length > 0 ? (
                    <ul className="flex flex-col divide-y divide-border border-t border-border pt-1">
                      {row.objectives.map((objective, oIdx) => {
                        const oClientId = objIds[oIdx] ?? `o-${oIdx}`
                        const oRoving = `obj:${mClientId}:${oClientId}`
                        const liveObj = objective.key !== "" ? storedObjs?.get(objective.key) : undefined
                        const resolvedObj =
                          row.key !== "" && objective.key !== ""
                            ? resolvedObjectiveNames.get(`${row.key}:${objective.key}`)
                            : undefined
                        const objDisplay =
                          (objective.name ?? "").trim() ||
                          resolvedObj?.en ||
                          objective.key ||
                          t("steward.settings-kit.milestones-objective-numbered", { index: oIdx + 1 })
                        const typeIcon = typeIcons?.[objective.type]
                        const pct = liveObj
                          ? liveObj.completed
                            ? 100
                            : liveObj.target > 0
                              ? Math.min(100, Math.floor((liveObj.amount * 100) / liveObj.target))
                              : 0
                          : 0

                        return (
                          <li key={oClientId}>
                            <button
                              ref={(el) => onRegisterTrigger(oRoving, el)}
                              type="button"
                              tabIndex={activeRovingId === oRoving ? 0 : -1}
                              onFocus={() => onFocusRoving(oRoving)}
                              onClick={() => onSelectEditable(mClientId, objectiveHeadingId(mClientId, oClientId))}
                              className={cn(
                                "flex min-h-row w-full min-w-0 flex-col justify-center gap-1 rounded-md px-2 py-1.5 text-left text-caption outline-none transition-colors pointer-coarse:min-h-control active:bg-control-hover focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset",
                                isSelected ? "hover:bg-control-hover" : "hover:bg-control/60",
                              )}
                            >
                              <span className="flex min-w-0 items-center justify-between gap-1.5">
                                <span className="inline-flex min-w-0 items-center gap-1.5">
                                  {typeIcon ? <GameIcon icons={atlas} item={typeIcon} size={16} /> : null}
                                  <span className="truncate text-foreground">{objDisplay}</span>
                                </span>
                                {liveObj?.completed ? (
                                  <span className="inline-flex shrink-0 items-center gap-0.5 text-muted-foreground">
                                    <CheckIcon className="size-3" aria-hidden />
                                    <span className="sr-only">{t("steward.game.milestones-completed")}</span>
                                  </span>
                                ) : null}
                              </span>
                              {liveObj ? (
                                <>
                                  <Progress variant="neutral" value={pct} className="h-0.5" aria-hidden />
                                  <span className="text-caption text-muted-foreground tnum">
                                    {t("steward.game.milestones-objective-progress", {
                                      amount: liveObj.amount,
                                      target: liveObj.target,
                                    })}
                                  </span>
                                </>
                              ) : liveAvailable ? (
                                <span className="text-caption text-muted-foreground">
                                  {t("steward.game.milestones-pending-reload")}
                                </span>
                              ) : null}
                            </button>
                          </li>
                        )
                      })}
                    </ul>
                  ) : (
                    <p className="border-t border-border pt-2 text-caption text-muted-foreground">
                      {t("steward.game.milestones-no-objectives")}
                    </p>
                  )}
                </li>
              )
            })}
          </ol>
          {!isPhone && mainFade.fade.start ? (
            <div
              aria-hidden
              data-slot="strip-fade-left"
              className="pointer-events-none absolute inset-y-0 left-0 w-6 bg-gradient-to-r from-background to-transparent"
            />
          ) : null}
          {!isPhone && mainFade.fade.end ? (
            <div
              aria-hidden
              data-slot="strip-fade-right"
              className="pointer-events-none absolute inset-y-0 right-0 w-6 bg-gradient-to-l from-background to-transparent"
            />
          ) : null}
        </div>
      )}

      {unmatchedLive.length > 0 ? (
        <div className="flex flex-col gap-2 border-t border-border pt-3">
          <div>
            <h3 className="text-subhead text-foreground">{t("steward.game.milestones-unmatched-section")}</h3>
            <p className="text-caption text-muted-foreground">{t("steward.game.milestones-unmatched-note")}</p>
          </div>
          <div className="relative min-w-0">
            <ol
              ref={unmatchedStripRef}
              onScroll={unmatchedFade.onScroll}
              aria-label={t("steward.game.milestones-unmatched-section")}
              className={cn(isPhone ? "flex flex-col gap-3" : "flex flex-row gap-3 overflow-x-auto pb-2")}
            >
              {unmatchedLive.map((live) => {
                const umRoving = `um:${live.key}`
                const applied = appliedByKey.get(live.key)
                const displayName = applied?.name || live.name || live.key
                const isSelected = effectiveSelection?.kind === "unmatched" && effectiveSelection.key === live.key
                const isActiveStep = live.state === "ACTIVE"
                return (
                  <li
                    key={live.key}
                    className={cn(
                      "flex flex-col gap-2 rounded-lg border bg-card p-3",
                      !isPhone && "w-64 shrink-0",
                      isSelected ? "border-primary bg-control ring-1 ring-primary" : "border-border",
                    )}
                  >
                    <button
                      ref={(el) => onRegisterTrigger(umRoving, el)}
                      type="button"
                      tabIndex={activeRovingId === umRoving ? 0 : -1}
                      aria-pressed={isSelected}
                      aria-controls={inspectorId}
                      aria-current={isActiveStep ? "step" : undefined}
                      onFocus={() => onFocusRoving(umRoving)}
                      onClick={() => onSelectUnmatched(live.key)}
                      className={cn(
                        "-mx-1.5 -my-1 flex min-w-0 flex-col items-start gap-1 rounded-md px-1.5 py-1 text-left outline-none transition-colors pointer-coarse:min-h-control active:bg-control-hover focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset",
                        isSelected ? "hover:bg-control-hover" : "hover:bg-control/60",
                      )}
                    >
                      <span className="w-full truncate text-body font-semibold text-foreground">{displayName}</span>
                      <span className="text-caption text-muted-foreground">
                        {live.state === "UNLOCKED"
                          ? t("steward.game.unlocked", { at: date(live.unlocked) })
                          : live.state === "ACTIVE"
                            ? t("steward.game.active")
                            : t("steward.game.locked")}
                      </span>
                    </button>
                  </li>
                )
              })}
            </ol>
            {!isPhone && unmatchedFade.fade.start ? (
              <div
                aria-hidden
                data-slot="strip-fade-left"
                className="pointer-events-none absolute inset-y-0 left-0 w-6 bg-gradient-to-r from-background to-transparent"
              />
            ) : null}
            {!isPhone && unmatchedFade.fade.end ? (
              <div
                aria-hidden
                data-slot="strip-fade-right"
                className="pointer-events-none absolute inset-y-0 right-0 w-6 bg-gradient-to-l from-background to-transparent"
              />
            ) : null}
          </div>
        </div>
      ) : null}
    </div>
  )
}

/** Confirmation dialog trigger that resets live milestone progress on SMP. */
export function ResetTrackButton({ disabled = false }: { disabled?: boolean }) {
  const [open, setOpen] = useState(false)
  const [reason, setReason] = useState("")
  const reset = useResetTrack()

  return (
    <>
      <Button type="button" variant="outline" disabled={disabled} onClick={() => setOpen(true)}>
        {t("steward.game.reset-track")}
      </Button>
      <AskThenAct
        open={open}
        onOpenChange={(next) => {
          setOpen(next)
          if (!next) setReason("")
        }}
        title={t("steward.game.reset-ask")}
        description={t("steward.game.reset-note")}
        action={t("steward.game.reset-track")}
        acting={t("steward.form.waiting")}
        destructive
        act={() => reset.mutateAsync(reason)}
      >
        <div className="flex flex-col gap-2">
          <Label htmlFor="milestones-reset-reason">{t("steward.game.reason")}</Label>
          <Input
            id="milestones-reset-reason"
            value={reason}
            placeholder={t("steward.game.reason-placeholder")}
            onChange={(event) => setReason(event.target.value)}
          />
        </div>
      </AskThenAct>
    </>
  )
}
