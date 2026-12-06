import { ArrowDownIcon, ArrowUpIcon, PlusIcon, TrashIcon, XIcon } from "@/components/ui/icons"
import { use, useMemo, useState } from "react"

import { AskThenAct } from "@/components/steward/ask-then-act"
import { Field } from "@/components/steward/field"
import { FormSection } from "@/components/steward/form-section"
import { SmpActions } from "@/components/steward/milestone-track"
import { SettingsVersion } from "@/components/steward/reference-picker"
import {
  NumberSetting,
  ReferenceSetting,
  SelectSetting,
  SwitchSetting,
  TextSetting,
  type RecordPath,
} from "@/components/steward/settings-kit/fields"
import { useSelectedRecordAtFocus } from "@/components/steward/settings-kit/record-focus"
import { ListInspector } from "@/components/steward/settings-kit/list-inspector"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { Hint, StatusBadge } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Button } from "@/components/ui/button"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { useGameData } from "@/lib/queries"
import { namesNothing } from "@/lib/references"
import { fieldId, isJsonObject } from "@/lib/setting-groups"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { choice, t } from "@/lib/texts"

type MilestoneRow = SettingGroupState<"smp/milestones">["values"]["milestones"][number]
type ObjectiveRow = MilestoneRow["objectives"][number]

/**
 * Shows the ID of a milestone or objective, fixed once the stored track holds it, since progress and names hang on it.
 * The field the admin types in stays editable until they leave it, so a new ID that passes through a stored one does
 * not lock mid-word.
 */
function IdSetting({
  milestones,
  path,
  stored,
}: {
  milestones: SettingGroupState<"smp/milestones">
  path: RecordPath
  stored: boolean
}) {
  const [typing, setTyping] = useState(false)
  return (
    <div className="contents" onFocus={() => setTyping(true)} onBlur={() => setTyping(false)}>
      <TextSetting group={milestones} path={path} mono width="full" disabled={stored && !typing} />
    </div>
  )
}

function budgetSums(objectives: ObjectiveRow[]) {
  let aura = 0
  let spins = 0
  for (const objective of objectives) {
    aura += Math.max(0, objective["aura-budget"] || 0)
    spins += Math.max(0, objective["spin-budget"] || 0)
  }
  return { aura, spins }
}

/** Live milestone track progress and Reset track, plus the sticky list inspector track editor linked to custom-border polygons. */
export function MilestonesSettings({ title, focus }: TopicViewProps) {
  const milestones = useSettingGroup("smp/milestones")
  const border = useSettingGroup("smp/custom-border")
  const polygonNames = useMemo(() => {
    const names = new Set<string>()
    for (const world of border.values.worlds) {
      for (const poly of world.polygons) {
        const trimmed = poly.name.trim()
        if (trimmed !== "") names.add(trimmed)
      }
    }
    return [...names].toSorted((a, b) => a.localeCompare(b))
  }, [border.values.worlds])

  const seasonBudgets = useMemo(() => {
    let aura = 0
    let spins = 0
    for (const milestone of milestones.get("milestones")) {
      const sums = budgetSums(milestone.objectives)
      aura += sums.aura
      spins += sums.spins
    }
    return { aura, spins }
  }, [milestones])

  return (
    <SettingsWorkspace title={title} groups={[milestones]} focus={focus}>
      <SmpActions hasDefinition />
      <FormSection
        title={milestones.node("milestones").label}
        columns={1}
        actions={
          <div className="flex flex-wrap items-center gap-3 text-caption text-muted-foreground tnum">
            <span>{t("steward.game.season-sum")}</span>
            <span className="inline-flex items-center gap-1">
              <TERM_ICON.aura className="size-3.5" aria-hidden />
              {t("steward.game.aura-awarded", { total: seasonBudgets.aura })}
            </span>
            <span className="inline-flex items-center gap-1">
              <TERM_ICON.spins className="size-3.5" aria-hidden />
              {t("steward.game.spins-awarded", { total: seasonBudgets.spins })}
            </span>
          </div>
        }
      >
        <MilestonesList milestones={milestones} polygonNames={polygonNames} />
      </FormSection>
    </SettingsWorkspace>
  )
}

function MilestonesList({
  milestones,
  polygonNames,
}: {
  milestones: SettingGroupState<"smp/milestones">
  polygonNames: string[]
}) {
  const rows = milestones.get("milestones")
  const [chosen, choose] = useState<number | null>(null)
  useSelectedRecordAtFocus(milestones.id, "milestones", choose)
  const [pendingRemoval, setPendingRemoval] = useState<number | null>(null)
  const selected = chosen !== null && chosen < rows.length ? chosen : rows.length > 0 ? 0 : null
  const disabled = !milestones.writable || milestones.environmentOverridden("milestones")
  const current = selected === null ? undefined : rows[selected]
  const at = (key: string): `${string}.${number}.${string}` => `milestones.${selected ?? 0}.${key}`

  const { storedMilestoneKeys, storedObjectiveKeys } = useMemo(() => {
    const mKeys = new Set<string>()
    const oKeys = new Set<string>()
    const raw = milestones.document?.values?.milestones
    if (Array.isArray(raw)) {
      for (const entry of raw) {
        if (isJsonObject(entry)) {
          const m = entry
          if (typeof m.key === "string" && m.key.trim() !== "") mKeys.add(m.key)
          if (Array.isArray(m.objectives)) {
            for (const obj of m.objectives) {
              if (isJsonObject(obj)) {
                const o = obj
                if (typeof o.key === "string" && o.key.trim() !== "") oKeys.add(o.key)
              }
            }
          }
        }
      }
    }
    return { storedMilestoneKeys: mKeys, storedObjectiveKeys: oKeys }
  }, [milestones.document])

  const addMilestone = () => {
    milestones.write("milestones", [
      ...rows,
      { key: "", unlocks: "NOTHING", "border-regions": [], "admin-unlocked": false, objectives: [] },
    ])
    choose(rows.length)
  }

  const moveMilestone = (index: number, delta: -1 | 1) => {
    const target = index + delta
    if (target < 0 || target >= rows.length) return
    const next = [...rows]
    const [moved] = next.splice(index, 1)
    next.splice(target, 0, moved)
    milestones.write("milestones", next)
    choose(target)
  }

  const currentBudgets = current ? budgetSums(current.objectives) : null
  const currentName = current?.key || (selected !== null ? String(selected + 1) : "")
  const removeTarget = pendingRemoval !== null ? rows[pendingRemoval] : undefined
  const removeTargetName = removeTarget?.key || (pendingRemoval !== null ? String(pendingRemoval + 1) : "")

  return (
    <>
      <ListInspector
        sticky
        id={fieldId(milestones.id, "milestones")}
        label={milestones.node("milestones").label}
        rows={rows}
        rowKey={(_, index) => String(index)}
        rowLabel={(entry) =>
          entry.key || t("steward.settings-kit.milestones-numbered", { index: rows.indexOf(entry) + 1 })
        }
        renderDetail={(entry) => {
          const unlockLabel =
            milestones.choiceLabels("milestones.unlocks")?.names?.[entry.unlocks] ?? choice(entry.unlocks)
          const sums = budgetSums(entry.objectives)
          return (
            <span className="flex items-center gap-2 tnum">
              <span>{unlockLabel}</span>
              <span>{entry.objectives.length}</span>
              {sums.aura > 0 ? (
                <span className="inline-flex items-center gap-0.5 text-muted-foreground">
                  <TERM_ICON.aura className="size-3" aria-hidden />
                  {sums.aura}
                </span>
              ) : null}
              {sums.spins > 0 ? (
                <span className="inline-flex items-center gap-0.5 text-muted-foreground">
                  <TERM_ICON.spins className="size-3" aria-hidden />
                  {sums.spins}
                </span>
              ) : null}
            </span>
          )
        }}
        selected={selected}
        onSelect={choose}
        empty={t("steward.settings-kit.milestones-empty")}
        actions={
          <Button type="button" variant="outline" size="sm" disabled={disabled} onClick={addMilestone}>
            <PlusIcon aria-hidden />
            {t("steward.settings.add")}
          </Button>
        }
        inspectorTitle={current?.key || t("steward.settings-kit.milestones-fallback")}
        inspectorActions={
          selected === null ? null : (
            <>
              <Hint tip={t("steward.game.move-up", { name: currentName })}>
                <Button
                  type="button"
                  variant="ghost"
                  size="icon-sm"
                  disabled={disabled || selected <= 0}
                  aria-label={t("steward.game.move-up", { name: currentName })}
                  onClick={() => moveMilestone(selected, -1)}
                >
                  <ArrowUpIcon aria-hidden />
                </Button>
              </Hint>
              <Hint tip={t("steward.game.move-down", { name: currentName })}>
                <Button
                  type="button"
                  variant="ghost"
                  size="icon-sm"
                  disabled={disabled || selected >= rows.length - 1}
                  aria-label={t("steward.game.move-down", { name: currentName })}
                  onClick={() => moveMilestone(selected, 1)}
                >
                  <ArrowDownIcon aria-hidden />
                </Button>
              </Hint>
              <Hint tip={t("steward.form.remove-named", { name: currentName })}>
                <Button
                  type="button"
                  variant="ghost"
                  size="icon-sm"
                  disabled={disabled}
                  aria-label={t("steward.form.remove-named", { name: currentName })}
                  onClick={() => setPendingRemoval(selected)}
                >
                  <TrashIcon aria-hidden />
                </Button>
              </Hint>
            </>
          )
        }
      >
        {currentBudgets ? (
          <div className="flex flex-wrap items-center gap-3 text-caption text-muted-foreground tnum">
            <span className="inline-flex items-center gap-1">
              <TERM_ICON.aura className="size-3.5" aria-hidden />
              {t("steward.game.aura-awarded", { total: currentBudgets.aura })}
            </span>
            <span className="inline-flex items-center gap-1">
              <TERM_ICON.spins className="size-3.5" aria-hidden />
              {t("steward.game.spins-awarded", { total: currentBudgets.spins })}
            </span>
          </div>
        ) : null}
        <div className="grid grid-cols-2 gap-x-4 gap-y-3">
          <IdSetting
            milestones={milestones}
            path={at("key")}
            stored={current !== undefined && storedMilestoneKeys.has(current.key)}
          />
          <SelectSetting
            group={milestones}
            path={at("unlocks")}
            width="full"
            onWrite={(nextUnlocks) => {
              if (selected === null || current === undefined) return
              const updated = {
                ...current,
                unlocks: nextUnlocks,
                "border-regions": nextUnlocks === "BORDER" ? current["border-regions"] : [],
              }
              milestones.write(
                "milestones",
                rows.map((row, idx) => (idx === selected ? updated : row)),
              )
            }}
          />
          <SwitchSetting group={milestones} path={at("admin-unlocked")} className="col-span-2" />
        </div>
        {current && selected !== null && current.unlocks === "BORDER" ? (
          <BorderRegionsPicker
            milestones={milestones}
            milestoneIndex={selected}
            regions={current["border-regions"]}
            polygonNames={polygonNames}
            disabled={disabled}
          />
        ) : null}
        {current && selected !== null ? (
          <ObjectivesEditor
            milestones={milestones}
            milestoneIndex={selected}
            objectives={current.objectives}
            storedObjectiveKeys={storedObjectiveKeys}
            disabled={disabled}
          />
        ) : null}
      </ListInspector>
      <AskThenAct
        open={pendingRemoval !== null}
        onOpenChange={(open) => {
          if (!open) setPendingRemoval(null)
        }}
        title={t("steward.game.remove-ask", { name: removeTargetName })}
        action={t("steward.game.remove-it")}
        destructive
        act={() => {
          if (pendingRemoval !== null) {
            milestones.write(
              "milestones",
              rows.filter((_, idx) => idx !== pendingRemoval),
            )
          }
          setPendingRemoval(null)
          return Promise.resolve()
        }}
      />
    </>
  )
}

function BorderRegionsPicker({
  milestones,
  milestoneIndex,
  regions,
  polygonNames,
  disabled,
}: {
  milestones: SettingGroupState<"smp/milestones">
  milestoneIndex: number
  regions: string[]
  polygonNames: string[]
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
      explanation={node.explanation || undefined}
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
                <span className="font-mono">{region}</span>
                {missing ? (
                  <StatusBadge tone="warn">{t("steward.settings-kit.milestones-missing-border")}</StatusBadge>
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
              <SelectValue placeholder={t("steward.settings-kit.milestones-add-border-region")} />
            </SelectTrigger>
            <SelectContent>
              {available.map((name) => (
                <SelectItem key={name} value={name}>
                  {name}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        ) : (
          <p className="text-caption text-muted-foreground">
            {polygonNames.length === 0
              ? t("steward.settings-kit.milestones-no-border-polygons")
              : t("steward.settings-kit.milestones-all-border-polygons")}
          </p>
        )}
      </div>
    </Field>
  )
}

function ObjectivesEditor({
  milestones,
  milestoneIndex,
  objectives,
  storedObjectiveKeys,
  disabled,
}: {
  milestones: SettingGroupState<"smp/milestones">
  milestoneIndex: number
  objectives: ObjectiveRow[]
  storedObjectiveKeys: ReadonlySet<string>
  disabled: boolean
}) {
  const game = useGameData()
  const expectedVersion = use(SettingsVersion)
  const [pendingRemoval, setPendingRemoval] = useState<number | null>(null)
  const base = `milestones.${milestoneIndex}.objectives` as const
  const subjectsRef = milestones.node("milestones.objectives.subjects").refers

  const replaceObjective = (index: number, next: Omit<ObjectiveRow, "type"> & { type: string }) => {
    milestones.write(
      base,
      objectives.map((item, atIdx) => (atIdx === index ? next : item)),
    )
  }

  const addObjective = () => {
    milestones.write(base, [
      ...objectives,
      {
        key: "",
        type: "HAND_IN",
        target: 1,
        "aura-budget": 0,
        "spin-budget": 0,
        items: [],
        statistic: "",
        subjects: [],
        advancement: "",
        "reward-item": [],
      },
    ])
  }

  const removeTarget = pendingRemoval !== null ? objectives[pendingRemoval] : undefined
  const removeTargetName = removeTarget?.key || (pendingRemoval !== null ? String(pendingRemoval + 1) : "")

  return (
    <div className="flex flex-col gap-3 border-t border-border pt-3">
      <div className="flex items-center justify-between gap-2">
        <span className="text-label font-medium">{milestones.node("milestones.objectives").label}</span>
        <Button type="button" variant="outline" size="sm" disabled={disabled} onClick={addObjective}>
          <PlusIcon aria-hidden />
          {t("steward.settings.add")}
        </Button>
      </div>
      {objectives.map((objective, idx) => {
        const prefix = `${base}.${idx}` as const
        const reward = objective["reward-item"][0]
        const hideSubjects =
          subjectsRef !== undefined && namesNothing(subjectsRef, game.data, objective.statistic, "smp", expectedVersion)
        return (
          <div key={idx} className="flex flex-col gap-3 rounded-md border border-border p-3">
            <div className="flex items-center justify-between gap-2">
              <span className="truncate font-mono text-label font-medium">
                {objective.key || t("steward.settings-kit.milestones-objective-numbered", { index: idx + 1 })}
              </span>
              <Hint tip={t("steward.form.remove-named", { name: objective.key || String(idx + 1) })}>
                <Button
                  type="button"
                  variant="ghost"
                  size="icon-sm"
                  disabled={disabled}
                  aria-label={t("steward.form.remove-named", { name: objective.key || String(idx + 1) })}
                  onClick={() => setPendingRemoval(idx)}
                >
                  <TrashIcon aria-hidden />
                </Button>
              </Hint>
            </div>
            <div className="grid grid-cols-2 gap-3">
              <IdSetting
                milestones={milestones}
                path={`${prefix}.key`}
                stored={storedObjectiveKeys.has(objective.key)}
              />
              <SelectSetting
                group={milestones}
                path={`${prefix}.type`}
                width="full"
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
              <NumberSetting group={milestones} path={`${prefix}.target`} width="full" />
              <NumberSetting
                group={milestones}
                path={`${prefix}.aura-budget`}
                width="full"
                unit={t("steward.settings-kit.unit-aura")}
              />
              <NumberSetting group={milestones} path={`${prefix}.spin-budget`} width="full" />
              {objective.type === "HAND_IN" ? (
                <ReferenceSetting group={milestones} path={`${prefix}.items`} className="col-span-2" />
              ) : null}
              {objective.type === "STATISTIC" ? (
                <>
                  <ReferenceSetting
                    group={milestones}
                    path={`${prefix}.statistic`}
                    width="full"
                    className="col-span-2"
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
                      sibling={objective.statistic}
                      className="col-span-2"
                    />
                  ) : null}
                </>
              ) : null}
              {objective.type === "ADVANCEMENT" ? (
                <ReferenceSetting
                  group={milestones}
                  path={`${prefix}.advancement`}
                  width="full"
                  className="col-span-2"
                />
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
                <div className="grid grid-cols-2 gap-3">
                  <ReferenceSetting group={milestones} path={`${prefix}.reward-item.0.item`} width="full" />
                  <NumberSetting group={milestones} path={`${prefix}.reward-item.0.amount`} width="full" />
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
          if (pendingRemoval !== null) {
            milestones.write(
              base,
              objectives.filter((_, atIdx) => atIdx !== pendingRemoval),
            )
          }
          setPendingRemoval(null)
          return Promise.resolve()
        }}
      />
    </div>
  )
}
