import { ArrowDownIcon, ArrowUpIcon, CheckIcon, TrashIcon, XIcon } from "@/components/ui/icons"
import { useId, useState } from "react"
import { Link } from "@tanstack/react-router"

import { AskThenAct } from "@/components/steward/ask-then-act"
import { Field } from "@/components/steward/field"
import type { Ask } from "@/components/steward/game-actions"
import { GameIcon } from "@/components/steward/game-icon"
import { SelectSetting, SwitchSetting, TextSetting, type RecordPath } from "@/components/steward/settings-kit/fields"
import {
  budgetSums,
  ObjectivesEditor,
  type MilestoneRow,
} from "@/components/steward/settings-topics/milestone-objectives"
import { Hint, StatusBadge } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { Progress } from "@/components/ui/progress"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import type { AppliedMilestone, GameIcons, MilestoneResolvedName, SmpMilestone, SmpObjective } from "@/lib/api"
import { date } from "@/lib/format"
import { fieldId } from "@/lib/setting-groups"
import type { SettingGroupState } from "@/lib/use-setting-group"
import { choice, t } from "@/lib/texts"

function isMilestoneUnlock(value: string): value is MilestoneRow["unlocks"] {
  return value === "NOTHING" || value === "BORDER" || value === "NETHER" || value === "END"
}

/** Editable inspector for one saved or draft milestone and its objectives. */
export function MilestoneInspector({
  inspectorId,
  headingId,
  milestones,
  milestoneIndex,
  milestoneClientId,
  objectiveClientIds,
  rows,
  overworldName,
  polygonNames,
  liveAvailable,
  liveMilestone,
  resetGeneration,
  savedMilestoneKeys,
  storedMilestoneKeys,
  storedObjectivesByMilestone,
  resolvedMilestoneName,
  resolvedObjectiveNames,
  onMove,
  onRemove,
  onAddObjective,
  onRemoveObjective,
  onAsk,
}: {
  inspectorId: string
  headingId: string
  milestones: SettingGroupState<"smp/milestones">
  milestoneIndex: number
  milestoneClientId: string
  objectiveClientIds: readonly string[]
  rows: readonly MilestoneRow[]
  overworldName: string
  polygonNames: readonly string[]
  liveAvailable: boolean
  liveMilestone: SmpMilestone | undefined
  resetGeneration: number
  savedMilestoneKeys: ReadonlySet<string>
  storedMilestoneKeys: ReadonlySet<string>
  storedObjectivesByMilestone: ReadonlyMap<string, ReadonlyMap<string, SmpObjective>>
  resolvedMilestoneName: MilestoneResolvedName | undefined
  resolvedObjectiveNames: ReadonlyMap<string, MilestoneResolvedName>
  onMove: (index: number, delta: -1 | 1) => void
  onRemove: (index: number) => void
  onAddObjective: (milestoneIndex: number) => void
  onRemoveObjective: (milestoneIndex: number, objectiveIndex: number) => void
  onAsk: (ask: Ask) => void
}) {
  const current = rows[milestoneIndex]
  const removeReasonId = useId()
  const [pendingRemoval, setPendingRemoval] = useState(false)
  if (current === undefined) return null

  const disabled = !milestones.writable || milestones.environmentOverridden("milestones")
  const at = (key: string): RecordPath => `milestones.${milestoneIndex}.${key}`
  const currentEn = (current.name ?? "").trim()
  const currentDe = (current["name-de"] ?? "").trim()
  const displayName =
    currentEn ||
    resolvedMilestoneName?.en ||
    current.key ||
    t("steward.settings-kit.milestones-numbered", { index: milestoneIndex + 1 })
  const dePlaceholder =
    currentEn !== ""
      ? resolvedMilestoneName?.deFromLegacy
        ? resolvedMilestoneName.de
        : currentEn
      : (resolvedMilestoneName?.de ?? displayName)
  const hasLegacyFallback =
    (currentEn === "" && resolvedMilestoneName?.enFromLegacy === true) ||
    (currentDe === "" && resolvedMilestoneName?.deFromLegacy === true)

  const isStoredLive = current.key !== "" && storedMilestoneKeys.has(current.key)
  const isSavedUnknownLive = !liveAvailable && current.key !== "" && savedMilestoneKeys.has(current.key)
  const removeDisabled = disabled || isStoredLive || isSavedUnknownLive
  const removeReason = isStoredLive
    ? t("steward.game.milestones-remove-stored-reason")
    : isSavedUnknownLive
      ? t("steward.game.milestones-remove-live-unread-reason")
      : undefined
  const budgets = budgetSums(current.objectives)
  const isActiveLive = liveAvailable && liveMilestone?.state === "ACTIVE"

  return (
    <div id={inspectorId} className="flex flex-col gap-4">
      <div className="flex flex-wrap items-start justify-between gap-2 border-b border-border pb-3">
        <div className="min-w-0 flex-1">
          <h3 id={headingId} tabIndex={-1} className="truncate font-heading text-heading font-semibold outline-none">
            {displayName}
          </h3>
          <div className="mt-1 flex flex-wrap items-center gap-2 text-caption text-muted-foreground tnum">
            {liveMilestone ? (
              <Badge variant="outline" className="font-normal text-muted-foreground">
                {liveMilestone.state === "UNLOCKED"
                  ? t("steward.game.unlocked", { at: date(liveMilestone.unlocked) })
                  : liveMilestone.state === "ACTIVE"
                    ? t("steward.game.active")
                    : t("steward.game.locked")}
              </Badge>
            ) : liveAvailable ? (
              <Badge variant="outline" className="font-normal text-muted-foreground">
                {t("steward.game.milestones-pending-reload")}
              </Badge>
            ) : null}
            <span className="inline-flex items-center gap-1">
              <TERM_ICON.aura className="size-3.5" aria-hidden />
              {t("steward.game.aura-awarded", { total: budgets.aura })}
            </span>
            <span className="inline-flex items-center gap-1">
              <TERM_ICON.spins className="size-3.5" aria-hidden />
              {t("steward.game.spins-awarded", { total: budgets.spins })}
            </span>
          </div>
        </div>
        <div className="flex flex-wrap items-center gap-1">
          {isActiveLive && liveMilestone ? (
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() =>
                onAsk({
                  path: "/api/smp/milestone",
                  body: { key: liveMilestone.key, resetGeneration },
                  title: t("steward.game.unlock-ask", { name: displayName }),
                  description: t("steward.game.no-way-back"),
                  confirm: t("steward.game.unlock"),
                })
              }
            >
              {t("steward.game.unlock")}
            </Button>
          ) : null}
          <Hint tip={t("steward.game.move-up", { name: displayName })}>
            <Button
              id={`${inspectorId}-move-up`}
              type="button"
              variant="ghost"
              size="icon-sm"
              disabled={disabled || milestoneIndex <= 0}
              aria-label={t("steward.game.move-up", { name: displayName })}
              onClick={() => onMove(milestoneIndex, -1)}
            >
              <ArrowUpIcon aria-hidden />
            </Button>
          </Hint>
          <Hint tip={t("steward.game.move-down", { name: displayName })}>
            <Button
              id={`${inspectorId}-move-down`}
              type="button"
              variant="ghost"
              size="icon-sm"
              disabled={disabled || milestoneIndex >= rows.length - 1}
              aria-label={t("steward.game.move-down", { name: displayName })}
              onClick={() => onMove(milestoneIndex, 1)}
            >
              <ArrowDownIcon aria-hidden />
            </Button>
          </Hint>
          <Button
            type="button"
            variant="ghost"
            size="icon-sm"
            disabled={removeDisabled}
            aria-label={t("steward.form.remove-named", { name: displayName })}
            aria-describedby={removeReason ? removeReasonId : undefined}
            onClick={() => setPendingRemoval(true)}
          >
            <TrashIcon aria-hidden />
          </Button>
        </div>
      </div>

      {removeReason ? (
        <p id={removeReasonId} className="text-caption text-muted-foreground">
          {removeReason}
        </p>
      ) : null}

      <div className="grid grid-cols-1 gap-x-4 gap-y-3 sm:grid-cols-2">
        <TextSetting
          group={milestones}
          path={at("name")}
          label={t("steward.game.milestones-name-en")}
          placeholder={resolvedMilestoneName?.enFromLegacy ? resolvedMilestoneName.en : undefined}
          width="full"
        />
        <TextSetting
          group={milestones}
          path={at("name-de")}
          label={t("steward.game.milestones-name-de")}
          placeholder={dePlaceholder}
          width="full"
        />
        <SelectSetting
          group={milestones}
          path={at("unlocks")}
          width="full"
          onWrite={(nextUnlocks) => {
            if (!isMilestoneUnlock(nextUnlocks)) return
            const updated: MilestoneRow = {
              ...current,
              unlocks: nextUnlocks,
              "border-regions": nextUnlocks === "BORDER" ? current["border-regions"] : [],
            }
            milestones.write(
              "milestones",
              rows.map((row, idx) => (idx === milestoneIndex ? updated : row)),
            )
          }}
        />
        <SwitchSetting group={milestones} path={at("admin-unlocked")} />
      </div>

      <div className="flex flex-wrap items-center justify-between gap-2 text-caption text-muted-foreground">
        <span>
          {t("steward.game.milestones-technical-key")}:{" "}
          <span className="font-mono text-foreground">
            {current.key || t("steward.game.milestones-technical-key-auto")}
          </span>
        </span>
        {hasLegacyFallback ? (
          <span className="flex flex-wrap items-center gap-2">
            <span>{t("steward.game.milestones-legacy-name-note")}</span>
            <Link to="/translations" className="text-foreground underline underline-offset-4 hover:text-primary">
              {t("steward.game.milestones-open-translations")}
            </Link>
          </span>
        ) : null}
      </div>

      {current.unlocks === "BORDER" ? (
        <BorderRegionsPicker
          milestones={milestones}
          milestoneIndex={milestoneIndex}
          regions={current["border-regions"]}
          overworldName={overworldName}
          polygonNames={polygonNames}
          disabled={disabled}
        />
      ) : null}

      <ObjectivesEditor
        milestones={milestones}
        milestoneIndex={milestoneIndex}
        milestoneKey={current.key}
        milestoneClientId={milestoneClientId}
        objectiveClientIds={objectiveClientIds}
        objectives={current.objectives}
        liveAvailable={liveAvailable}
        liveMilestone={liveMilestone}
        resetGeneration={resetGeneration}
        storedObjectives={storedObjectivesByMilestone.get(current.key)}
        resolvedObjectiveNames={resolvedObjectiveNames}
        disabled={disabled}
        onAddObjective={() => onAddObjective(milestoneIndex)}
        onRemoveObjective={(oIdx) => onRemoveObjective(milestoneIndex, oIdx)}
        onAsk={onAsk}
      />

      <AskThenAct
        open={pendingRemoval}
        onOpenChange={(open) => {
          if (!open) setPendingRemoval(false)
        }}
        title={t("steward.game.remove-ask", { name: displayName })}
        action={t("steward.game.remove-it")}
        destructive
        act={() => {
          setPendingRemoval(false)
          onRemove(milestoneIndex)
          return Promise.resolve()
        }}
      />
    </div>
  )
}

/** Read-only inspector for a live milestone row absent from the current saved draft. */
export function UnmatchedMilestoneInspector({
  inspectorId,
  headingId,
  liveMilestone,
  appliedSnapshot,
  resetGeneration,
  atlas,
  unlockIcons,
  typeIcons,
  onAsk,
}: {
  inspectorId: string
  headingId: string
  liveMilestone: SmpMilestone
  appliedSnapshot: AppliedMilestone | undefined
  resetGeneration: number
  atlas: GameIcons | undefined
  unlockIcons: Record<string, string> | undefined
  typeIcons: Record<string, string> | undefined
  onAsk: (ask: Ask) => void
}) {
  const displayName = appliedSnapshot?.name || liveMilestone.name || liveMilestone.key
  const active = liveMilestone.state === "ACTIVE"
  const unlock = appliedSnapshot?.unlock ?? "NOTHING"
  const unlockIcon = unlockIcons?.[unlock]
  return (
    <div id={inspectorId} className="flex flex-col gap-4">
      <div className="flex flex-wrap items-start justify-between gap-2 border-b border-border pb-3">
        <div className="min-w-0 flex-1">
          <h3 id={headingId} tabIndex={-1} className="truncate font-heading text-heading font-semibold outline-none">
            {displayName}
          </h3>
          <div className="mt-1 flex flex-wrap items-center gap-2 text-caption text-muted-foreground">
            <Badge variant="outline" className="font-normal text-muted-foreground">
              {liveMilestone.state === "UNLOCKED"
                ? t("steward.game.unlocked", { at: date(liveMilestone.unlocked) })
                : liveMilestone.state === "ACTIVE"
                  ? t("steward.game.active")
                  : t("steward.game.locked")}
            </Badge>
            <span className="inline-flex items-center gap-1.5">
              {unlockIcon ? <GameIcon icons={atlas} item={unlockIcon} size={16} /> : null}
              <span>{choice(unlock)}</span>
            </span>
          </div>
        </div>
        {active ? (
          <Button
            type="button"
            variant="outline"
            size="sm"
            onClick={() =>
              onAsk({
                path: "/api/smp/milestone",
                body: { key: liveMilestone.key, resetGeneration },
                title: t("steward.game.unlock-ask", { name: displayName }),
                description: t("steward.game.no-way-back"),
                confirm: t("steward.game.unlock"),
              })
            }
          >
            {t("steward.game.unlock")}
          </Button>
        ) : null}
      </div>

      <p className="text-caption text-muted-foreground">{t("steward.game.milestones-read-only-notice")}</p>

      <div className="flex flex-col divide-y divide-border border-t border-border">
        {liveMilestone.objectives.length === 0 ? (
          <p className="pt-3 text-caption text-muted-foreground">{t("steward.game.milestones-no-objectives")}</p>
        ) : (
          liveMilestone.objectives.map((objective) => {
            const pct = objective.completed
              ? 100
              : objective.target > 0
                ? Math.min(100, Math.floor((objective.amount * 100) / objective.target))
                : 0
            const typeIcon = typeIcons?.[objective.type]
            const canComplete = active && !objective.completed
            return (
              <div key={objective.key} className="flex flex-col gap-2 py-3 last:pb-0">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="inline-flex min-w-0 items-center gap-2 text-label font-medium">
                    {typeIcon ? <GameIcon icons={atlas} item={typeIcon} size={16} /> : null}
                    <span className="truncate">{objective.name || objective.key}</span>
                  </span>
                  {canComplete ? (
                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      onClick={() =>
                        onAsk({
                          path: "/api/smp/objective",
                          body: { milestoneKey: liveMilestone.key, key: objective.key, resetGeneration },
                          title: t("steward.game.complete-ask", { name: objective.name || objective.key }),
                          description: t("steward.game.complete-note", {
                            amount: objective.amount,
                            target: objective.target,
                          }),
                          confirm: t("steward.game.complete"),
                        })
                      }
                    >
                      {t("steward.game.complete")}
                    </Button>
                  ) : objective.completed ? (
                    <span className="inline-flex items-center gap-1 text-caption text-muted-foreground">
                      <CheckIcon className="size-3.5" aria-hidden />
                      {t("steward.game.milestones-completed")}
                    </span>
                  ) : null}
                </div>
                <Progress variant="neutral" value={pct} className="h-0.5" aria-hidden />
                <span className="text-caption text-muted-foreground tnum">
                  {t("steward.game.milestones-objective-progress", {
                    amount: objective.amount,
                    target: objective.target,
                  })}
                </span>
              </div>
            )
          })
        )}
      </div>
    </div>
  )
}

function BorderRegionsPicker({
  milestones,
  milestoneIndex,
  regions,
  overworldName,
  polygonNames,
  disabled,
}: {
  milestones: SettingGroupState<"smp/milestones">
  milestoneIndex: number
  regions: readonly string[]
  overworldName: string
  polygonNames: readonly string[]
  disabled: boolean
}) {
  const path = `milestones.${milestoneIndex}.border-regions`
  const node = milestones.node("milestones.border-regions")
  const known = new Set(polygonNames)
  const available = polygonNames.filter((name) => !regions.includes(name))
  return (
    <Field
      id={fieldId(milestones.id, path)}
      label={node.label}
      help={node.help || undefined}
      changed={milestones.differs(path)}
      error={milestones.errorAt(path)}
    >
      <div className="flex flex-col gap-2">
        <div className="flex flex-wrap items-center gap-1.5">
          {regions.map((region) => {
            const missing = polygonNames.length > 0 && !known.has(region)
            return (
              <span
                key={region}
                className="inline-flex items-center gap-1.5 rounded-md border border-border bg-control py-0.5 pr-1 pl-2 text-xs"
              >
                <span>{region}</span>
                <span className="text-caption text-muted-foreground">{overworldName}</span>
                {missing ? (
                  <StatusBadge tone="warn">
                    {t("steward.settings-kit.milestones-missing-border", { world: overworldName })}
                  </StatusBadge>
                ) : null}
                <button
                  type="button"
                  disabled={disabled}
                  aria-label={t("steward.form.remove-named", { name: region })}
                  className="rounded-sm p-0.5 text-muted-foreground hover:bg-control-hover hover:text-foreground disabled:pointer-events-none"
                  onClick={() =>
                    milestones.write(
                      path,
                      regions.filter((item) => item !== region),
                    )
                  }
                >
                  <XIcon aria-hidden className="size-3.5" />
                </button>
              </span>
            )
          })}
        </div>
        {available.length > 0 ? (
          <Select
            value=""
            disabled={disabled}
            onValueChange={(picked) => {
              if (picked && !regions.includes(picked)) milestones.write(path, [...regions, picked])
            }}
          >
            <SelectTrigger id={fieldId(milestones.id, path)} className="w-field-md">
              <SelectValue
                placeholder={t("steward.settings-kit.milestones-add-border-region", { world: overworldName })}
              />
            </SelectTrigger>
            <SelectContent>
              {available.map((name) => (
                <SelectItem key={name} value={name}>
                  <span className="flex items-center gap-2">
                    <span>{name}</span>
                    <span className="text-caption text-muted-foreground">{overworldName}</span>
                  </span>
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        ) : (
          <p className="text-caption text-muted-foreground">
            {polygonNames.length === 0
              ? t("steward.settings-kit.milestones-no-border-polygons", { world: overworldName })
              : t("steward.settings-kit.milestones-all-border-polygons", { world: overworldName })}
          </p>
        )}
      </div>
    </Field>
  )
}
