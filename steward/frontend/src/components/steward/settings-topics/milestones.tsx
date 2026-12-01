import { PlusIcon, TrashIcon, XIcon } from "@/components/ui/icons"
import { useMemo, useState } from "react"

import { Field } from "@/components/steward/field"
import { FormSection } from "@/components/steward/form-section"
import { SmpActions } from "@/components/steward/milestone-track"
import {
  NumberSetting,
  ReferenceSetting,
  SelectSetting,
  SwitchSetting,
  TextSetting,
} from "@/components/steward/settings-kit/fields"
import { ListInspector } from "@/components/steward/settings-kit/list-inspector"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { Hint, StatusBadge } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { fieldId } from "@/lib/setting-groups"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

/** Live milestone track progress and Reset track, plus the master-detail track editor linked to custom-border polygons. */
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

  return (
    <SettingsWorkspace title={title} groups={[milestones]} focus={focus}>
      <SmpActions hasDefinition />
      <FormSection title={milestones.node("milestones").label} columns={1}>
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
  const selected = chosen !== null && chosen < rows.length ? chosen : rows.length > 0 ? 0 : null
  const disabled = !milestones.writable || milestones.environmentOverridden("milestones")
  const current = selected === null ? undefined : rows[selected]
  const at = (key: string): `${string}.${number}.${string}` => `milestones.${selected ?? 0}.${key}`

  const addMilestone = () => {
    milestones.write("milestones", [
      ...rows,
      { key: "", unlocks: "NOTHING", "border-regions": [], "admin-unlocked": false, objectives: [] },
    ])
    choose(rows.length)
  }

  return (
    <ListInspector
      id={fieldId(milestones.id, "milestones")}
      label={milestones.node("milestones").label}
      rows={rows}
      rowKey={(_, index) => String(index)}
      rowLabel={(entry) => entry.key || `Milestone ${rows.indexOf(entry) + 1}`}
      renderDetail={(entry) => {
        const unlockLabel = milestones.choiceLabels("milestones.unlocks")?.names?.[entry.unlocks] ?? entry.unlocks
        return (
          <span className="flex items-center gap-2 tnum">
            <span>{unlockLabel}</span>
            <span>{entry.objectives.length}</span>
          </span>
        )
      }}
      selected={selected}
      onSelect={choose}
      empty="No milestones configured."
      actions={
        <Button type="button" variant="outline" size="sm" disabled={disabled} onClick={addMilestone}>
          <PlusIcon aria-hidden />
          {t("steward.settings.add")}
        </Button>
      }
      inspectorTitle={current?.key || "Milestone"}
      inspectorActions={
        selected === null ? null : (
          <Hint tip={t("steward.form.remove-named", { name: current?.key || String(selected + 1) })}>
            <Button
              type="button"
              variant="ghost"
              size="icon-sm"
              disabled={disabled}
              aria-label={t("steward.form.remove-named", { name: current?.key || String(selected + 1) })}
              onClick={() =>
                milestones.write(
                  "milestones",
                  rows.filter((_, idx) => idx !== selected),
                )
              }
            >
              <TrashIcon aria-hidden />
            </Button>
          </Hint>
        )
      }
    >
      <div className="grid grid-cols-2 gap-x-4 gap-y-3">
        <TextSetting group={milestones} path={at("key")} mono width="full" />
        <SelectSetting group={milestones} path={at("unlocks")} width="full" />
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
          disabled={disabled}
        />
      ) : null}
    </ListInspector>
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
                {missing ? <StatusBadge tone="warn">Missing in Border</StatusBadge> : null}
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
              <SelectValue placeholder="Add border region" />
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
              ? "No polygons defined in Border settings yet."
              : "All border polygons selected."}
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
  disabled,
}: {
  milestones: SettingGroupState<"smp/milestones">
  milestoneIndex: number
  objectives: SettingGroupState<"smp/milestones">["values"]["milestones"][number]["objectives"]
  disabled: boolean
}) {
  const base = `milestones.${milestoneIndex}.objectives` as const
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
        return (
          <div key={idx} className="flex flex-col gap-3 rounded-md border border-border p-3">
            <div className="flex items-center justify-between gap-2">
              <span className="truncate font-mono text-label font-medium">
                {objective.key || `Objective ${idx + 1}`}
              </span>
              <Hint tip={t("steward.form.remove-named", { name: objective.key || String(idx + 1) })}>
                <Button
                  type="button"
                  variant="ghost"
                  size="icon-sm"
                  disabled={disabled}
                  aria-label={t("steward.form.remove-named", { name: objective.key || String(idx + 1) })}
                  onClick={() =>
                    milestones.write(
                      base,
                      objectives.filter((_, atIdx) => atIdx !== idx),
                    )
                  }
                >
                  <TrashIcon aria-hidden />
                </Button>
              </Hint>
            </div>
            <div className="grid grid-cols-2 gap-3">
              <TextSetting group={milestones} path={`${prefix}.key`} mono width="full" />
              <SelectSetting group={milestones} path={`${prefix}.type`} width="full" />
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
                  />
                  <ReferenceSetting group={milestones} path={`${prefix}.subjects`} className="col-span-2" />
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
                    Remove reward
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
    </div>
  )
}
