import { CheckIcon, PlusIcon, TrashIcon } from "@/components/ui/icons"
import { use, useId, useState } from "react"
import { Link } from "@tanstack/react-router"

import { AskThenAct } from "@/components/steward/ask-then-act"
import { Field } from "@/components/steward/field"
import type { Ask } from "@/components/steward/game-actions"
import { SettingsVersion } from "@/components/steward/reference-picker"
import {
  NumberBox,
  ReferenceSetting,
  SelectSetting,
  TextSetting,
  type RecordPath,
} from "@/components/steward/settings-kit/fields"
import { Button } from "@/components/ui/button"
import type { MilestoneResolvedName, SmpMilestone, SmpObjective } from "@/lib/api"
import { useGameData } from "@/lib/queries"
import { namesNothing, registryOf } from "@/lib/references"
import { fieldId } from "@/lib/setting-groups"
import type { SettingGroupState } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

export type MilestoneRow = SettingGroupState<"smp/milestones">["values"]["milestones"][number] & {
  name?: string
  "name-de"?: string
}

export type ObjectiveRow = MilestoneRow["objectives"][number] & {
  name?: string
  "name-de"?: string
}

export function budgetSums(objectives: readonly ObjectiveRow[]) {
  let aura = 0
  let spins = 0
  for (const objective of objectives) {
    aura += Math.max(0, objective["aura-budget"] || 0)
    spins += Math.max(0, objective["spin-budget"] || 0)
  }
  return { aura, spins }
}

export function objectiveHeadingId(milestoneClientId: string, objectiveClientId: string): string {
  return `milestone-obj-heading-${milestoneClientId}-${objectiveClientId}`
}

/** Numeric setting whose unfinished text persists by stable client row key across selection and drawer transitions. */
function PersistedNumberField({
  group,
  path,
  draftKey,
  unit,
  disabled,
}: {
  group: SettingGroupState<"smp/milestones">
  path: RecordPath
  draftKey: string
  unit?: string
  disabled: boolean
}) {
  const node = group.node(path)
  const locked = group.environmentOverridden(path)
  const effectiveDisabled = !group.writable || locked || disabled
  const storedValue = group.read(path)
  const numericValue = typeof storedValue === "number" ? storedValue : 0
  const savedUnread = group.unreadDraft(draftKey)
  const error = group.errorAt(path)
  return (
    <Field
      id={fieldId(group.id, path)}
      label={node.label}
      help={node.help || undefined}
      explanation={node.explanation || undefined}
      unit={unit}
      width="full"
      changed={group.fieldState(path).changed}
      changeLabel={t("steward.settings-kit.unsaved-change")}
      error={error}
    >
      <NumberBox
        value={numericValue}
        draftText={savedUnread?.text}
        whole={node.type === "INTEGER"}
        disabled={effectiveDisabled}
        onChange={(next) => {
          group.setUnreadDraft(draftKey, null)
          group.write(path, next)
        }}
        onDraftText={(text, problem) => {
          if (text === null || problem === null) group.setUnreadDraft(draftKey, null)
          else group.setUnreadDraft(draftKey, { text, problem, path })
        }}
      />
    </Field>
  )
}

/** Editable list of objectives inside one milestone inspector, paired with live progress and guarded completion. */
export function ObjectivesEditor({
  milestones,
  milestoneIndex,
  milestoneKey,
  milestoneClientId,
  objectiveClientIds,
  objectives,
  liveAvailable,
  liveMilestone,
  resetGeneration,
  storedObjectives,
  resolvedObjectiveNames,
  disabled,
  onAddObjective,
  onRemoveObjective,
  onAsk,
}: {
  milestones: SettingGroupState<"smp/milestones">
  milestoneIndex: number
  milestoneKey: string
  milestoneClientId: string
  objectiveClientIds: readonly string[]
  objectives: readonly ObjectiveRow[]
  liveAvailable: boolean
  liveMilestone: SmpMilestone | undefined
  resetGeneration: number
  storedObjectives: ReadonlyMap<string, SmpObjective> | undefined
  resolvedObjectiveNames: ReadonlyMap<string, MilestoneResolvedName>
  disabled: boolean
  onAddObjective: () => void
  onRemoveObjective: (objectiveIndex: number) => void
  onAsk: (ask: Ask) => void
}) {
  const game = useGameData()
  const expectedVersion = use(SettingsVersion)
  const [pendingRemoval, setPendingRemoval] = useState<number | null>(null)
  const removeReasonId = useId()
  const base = `milestones.${milestoneIndex}.objectives` as const
  const subjectsRef = milestones.node("milestones.objectives.subjects").refers
  const groupError = milestones.errorAt(base)

  const replaceObjective = (index: number, next: Omit<ObjectiveRow, "type"> & { type: string }) => {
    milestones.write(
      base,
      objectives.map((item, atIdx) => (atIdx === index ? next : item)),
    )
  }

  const hasStoredObjectives =
    objectives.some((obj) => obj.key !== "" && storedObjectives?.has(obj.key)) ||
    (!liveAvailable && objectives.some((obj) => obj.key !== ""))
  const sharedRemoveReason = !liveAvailable
    ? t("steward.game.milestones-remove-live-unread-reason")
    : t("steward.game.milestones-remove-stored-reason")

  const removeTarget = pendingRemoval !== null ? objectives[pendingRemoval] : undefined
  const removeTargetName =
    (removeTarget?.name ?? "").trim() ||
    removeTarget?.key ||
    (pendingRemoval !== null ? String(pendingRemoval + 1) : "")

  return (
    <div id={fieldId(milestones.id, base)} tabIndex={-1} className="flex flex-col gap-3 border-t border-border pt-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="text-label font-medium">{milestones.node("milestones.objectives").label}</span>
        <Button type="button" variant="outline" size="sm" disabled={disabled} onClick={onAddObjective}>
          <PlusIcon aria-hidden />
          {t("steward.game.milestones-add-objective")}
        </Button>
      </div>
      {groupError ? (
        <p role="alert" className="text-caption text-destructive">
          {groupError}
        </p>
      ) : null}
      {hasStoredObjectives ? (
        <p id={removeReasonId} className="text-caption text-muted-foreground">
          {sharedRemoveReason}
        </p>
      ) : null}
      {objectives.length === 0 ? (
        <p className="text-caption text-muted-foreground">{t("steward.game.milestones-no-objectives")}</p>
      ) : null}
      {objectives.map((objective, idx) => {
        const objClientId = objectiveClientIds[idx] ?? `o-${idx}`
        const prefix = `${base}.${idx}` as const
        const reward = objective["reward-item"][0]
        const hideSubjects =
          subjectsRef !== undefined && namesNothing(subjectsRef, game.data, objective.statistic, "smp", expectedVersion)
        const subjectRegistry =
          subjectsRef !== undefined
            ? registryOf(subjectsRef, game.data, objective.statistic, "smp", expectedVersion)
            : null
        const subjectsLabel =
          subjectRegistry === "block"
            ? t("steward.game.milestones-subjects-blocks")
            : subjectRegistry === "item"
              ? t("steward.game.milestones-subjects-items")
              : subjectRegistry === "entity_type"
                ? t("steward.game.milestones-subjects-entities")
                : undefined
        const liveObj = objective.key !== "" ? storedObjectives?.get(objective.key) : undefined
        const resolvedObj =
          milestoneKey !== "" && objective.key !== ""
            ? resolvedObjectiveNames.get(`${milestoneKey}:${objective.key}`)
            : undefined
        const objEn = (objective.name ?? "").trim()
        const objDe = (objective["name-de"] ?? "").trim()
        const objDisplay =
          objEn ||
          resolvedObj?.en ||
          objective.key ||
          t("steward.settings-kit.milestones-objective-numbered", { index: idx + 1 })
        const objDePlaceholder =
          objEn !== "" ? (resolvedObj?.deFromLegacy ? resolvedObj.de : objEn) : (resolvedObj?.de ?? objDisplay)
        const objLegacy =
          (objEn === "" && resolvedObj?.enFromLegacy === true) || (objDe === "" && resolvedObj?.deFromLegacy === true)
        const openLive = liveAvailable && liveObj !== undefined && !liveObj.completed
        const completedLive = liveAvailable && liveObj !== undefined && liveObj.completed
        const canComplete = openLive && liveMilestone?.state === "ACTIVE"
        const removeLocked = disabled || liveObj !== undefined || (!liveAvailable && objective.key !== "")
        return (
          <div key={objClientId} className="flex flex-col gap-3 rounded-md border border-border p-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="min-w-0 flex-1">
                <h4
                  id={objectiveHeadingId(milestoneClientId, objClientId)}
                  tabIndex={-1}
                  className="truncate text-label font-medium outline-none"
                >
                  {objDisplay}
                </h4>
                <div className="mt-0.5 flex flex-wrap items-center gap-2 text-caption text-muted-foreground tnum">
                  {liveObj ? (
                    <>
                      <span>
                        {t("steward.game.milestones-objective-progress", {
                          amount: liveObj.amount,
                          target: liveObj.target,
                        })}
                      </span>
                      {completedLive ? (
                        <span className="inline-flex items-center gap-1">
                          <CheckIcon className="size-3" aria-hidden />
                          {t("steward.game.milestones-completed")}
                        </span>
                      ) : null}
                    </>
                  ) : liveAvailable ? (
                    <span>{t("steward.game.milestones-pending-reload")}</span>
                  ) : null}
                </div>
              </div>
              <div className="flex items-center gap-1">
                {canComplete && liveMilestone && liveObj ? (
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    onClick={() =>
                      onAsk({
                        path: "/api/smp/objective",
                        body: { milestoneKey: liveMilestone.key, key: liveObj.key, resetGeneration },
                        title: t("steward.game.complete-ask", { name: objDisplay }),
                        description: t("steward.game.complete-note", {
                          amount: liveObj.amount,
                          target: liveObj.target,
                        }),
                        confirm: t("steward.game.complete"),
                      })
                    }
                  >
                    {t("steward.game.complete")}
                  </Button>
                ) : null}
                <Button
                  type="button"
                  variant="ghost"
                  size="icon-sm"
                  disabled={removeLocked}
                  aria-label={t("steward.form.remove-named", { name: objDisplay })}
                  aria-describedby={removeLocked && hasStoredObjectives ? removeReasonId : undefined}
                  onClick={() => setPendingRemoval(idx)}
                >
                  <TrashIcon aria-hidden />
                </Button>
              </div>
            </div>

            {completedLive ? (
              <p className="text-caption text-muted-foreground">
                {t("steward.game.milestones-completed-editable-note")}
              </p>
            ) : null}

            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <TextSetting
                group={milestones}
                path={`${prefix}.name`}
                label={t("steward.game.milestones-name-en")}
                placeholder={resolvedObj?.enFromLegacy ? resolvedObj.en : undefined}
                width="full"
              />
              <TextSetting
                group={milestones}
                path={`${prefix}.name-de`}
                label={t("steward.game.milestones-name-de")}
                placeholder={objDePlaceholder}
                width="full"
              />
              <div className="flex flex-col gap-1">
                <SelectSetting
                  group={milestones}
                  path={`${prefix}.type`}
                  width="full"
                  disabled={openLive}
                  onWrite={(nextType) => {
                    replaceObjective(idx, {
                      ...objective,
                      type: nextType,
                      items: nextType === "HAND_IN" ? objective.items : [],
                      statistic: nextType === "STATISTIC" ? objective.statistic : "",
                      subjects: nextType === "STATISTIC" ? objective.subjects : [],
                      advancement: nextType === "ADVANCEMENT" ? objective.advancement : "",
                    })
                  }}
                />
                {openLive ? (
                  <p className="text-caption text-muted-foreground">{t("steward.game.milestones-open-type-frozen")}</p>
                ) : null}
              </div>
              <PersistedNumberField
                group={milestones}
                path={`${prefix}.target`}
                draftKey={`${milestoneClientId}:${objClientId}:target`}
                disabled={disabled}
              />
              <PersistedNumberField
                group={milestones}
                path={`${prefix}.aura-budget`}
                draftKey={`${milestoneClientId}:${objClientId}:aura-budget`}
                unit={t("steward.settings-kit.unit-aura")}
                disabled={disabled}
              />
              <PersistedNumberField
                group={milestones}
                path={`${prefix}.spin-budget`}
                draftKey={`${milestoneClientId}:${objClientId}:spin-budget`}
                disabled={disabled}
              />
              {objective.type === "HAND_IN" ? (
                <ReferenceSetting group={milestones} path={`${prefix}.items`} className="sm:col-span-2" />
              ) : null}
              {objective.type === "STATISTIC" ? (
                <>
                  <ReferenceSetting
                    group={milestones}
                    path={`${prefix}.statistic`}
                    width="full"
                    className="sm:col-span-2"
                    onWrite={(nextStatistic) => {
                      const stat = typeof nextStatistic === "string" ? nextStatistic : (nextStatistic[0] ?? "")
                      replaceObjective(idx, {
                        ...objective,
                        statistic: stat,
                        subjects: stat === objective.statistic ? objective.subjects : [],
                      })
                    }}
                  />
                  {!hideSubjects ? (
                    <ReferenceSetting
                      group={milestones}
                      path={`${prefix}.subjects`}
                      label={subjectsLabel}
                      sibling={objective.statistic}
                      className="sm:col-span-2"
                    />
                  ) : null}
                </>
              ) : null}
              {objective.type === "ADVANCEMENT" ? (
                <ReferenceSetting
                  group={milestones}
                  path={`${prefix}.advancement`}
                  width="full"
                  className="sm:col-span-2"
                />
              ) : null}
            </div>

            <div className="flex flex-wrap items-center justify-between gap-2 text-caption text-muted-foreground">
              <span>
                {t("steward.game.milestones-technical-key")}:{" "}
                <span className="font-mono text-foreground">
                  {objective.key || t("steward.game.milestones-technical-key-auto")}
                </span>
              </span>
              {objLegacy ? (
                <span className="flex flex-wrap items-center gap-2">
                  <span>{t("steward.game.milestones-legacy-name-note")}</span>
                  <Link to="/translations" className="text-foreground underline underline-offset-4 hover:text-primary">
                    {t("steward.game.milestones-open-translations")}
                  </Link>
                </span>
              ) : null}
            </div>

            <div className="flex flex-col gap-2 border-t border-border pt-2">
              <div className="flex items-center justify-between gap-2">
                <span className="text-caption font-medium text-muted-foreground">
                  {milestones.node("milestones.objectives.reward-item").label}
                </span>
                {reward === undefined ? (
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    disabled={disabled}
                    onClick={() =>
                      milestones.write(`${prefix}.reward-item`, [{ item: "", amount: 1, data: "", structure: "" }])
                    }
                  >
                    <PlusIcon aria-hidden />
                    {t("steward.settings.add")}
                  </Button>
                ) : (
                  <Button
                    type="button"
                    variant="ghost"
                    size="sm"
                    disabled={disabled}
                    onClick={() => milestones.write(`${prefix}.reward-item`, [])}
                  >
                    <TrashIcon aria-hidden />
                    {t("steward.settings-kit.milestones-remove-reward")}
                  </Button>
                )}
              </div>
              {reward !== undefined ? (
                <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                  <ReferenceSetting group={milestones} path={`${prefix}.reward-item.0.item`} width="full" />
                  <PersistedNumberField
                    group={milestones}
                    path={`${prefix}.reward-item.0.amount`}
                    draftKey={`${milestoneClientId}:${objClientId}:reward-amount`}
                    disabled={disabled}
                  />
                  <TextSetting group={milestones} path={`${prefix}.reward-item.0.structure`} mono width="full" />
                  <TextSetting group={milestones} path={`${prefix}.reward-item.0.data`} mono width="full" />
                </div>
              ) : null}
            </div>
          </div>
        )
      })}
      <AskThenAct
        open={pendingRemoval !== null}
        onOpenChange={(open) => {
          if (!open) setPendingRemoval(null)
        }}
        title={t("steward.game.remove-ask", { name: removeTargetName })}
        action={t("steward.game.remove-it")}
        destructive
        act={() => {
          if (pendingRemoval !== null) onRemoveObjective(pendingRemoval)
          setPendingRemoval(null)
          return Promise.resolve()
        }}
      />
    </div>
  )
}
