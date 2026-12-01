import { CopyIcon, PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useState } from "react"

import { FormSection } from "@/components/steward/form-section"
import { TakePosition } from "@/components/steward/game-groups/take-position"
import { NumberBox, NumberSetting, ReferenceSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { ListEditor } from "@/components/steward/settings-kit/list-editor"
import { ListInspector } from "@/components/steward/settings-kit/list-inspector"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { ReferencePicker } from "@/components/steward/reference-picker"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { fieldId } from "@/lib/setting-groups"
import { nameOfId } from "@/lib/references"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

/** Where the prize wheel stands and the weighted prizes it rolls. */
export function WheelSettings({ title, focus }: TopicViewProps) {
  const wheel = useSettingGroup("smp/wheel")
  return (
    <SettingsWorkspace title={title} groups={[wheel]} focus={focus}>
      <FormSection title={wheel.node("wheel-blocks").label} columns={1}>
        <WheelBlocks wheel={wheel} />
      </FormSection>
      <FormSection title={wheel.node("wheel-prizes").label} columns={1}>
        <WheelPrizes wheel={wheel} />
      </FormSection>
    </SettingsWorkspace>
  )
}

function WheelBlocks({ wheel }: { wheel: SettingGroupState<"smp/wheel"> }) {
  const rows = wheel.get("wheel-blocks")
  const locked = wheel.environmentOverridden("wheel-blocks")
  const disabled = !wheel.writable || locked
  const worldRef = wheel.node("wheel-blocks.world").refers ?? { to: "WORLD", optional: false }
  const add = () =>
    wheel.write("wheel-blocks", [...rows, wheel.node("wheel-blocks").defaults ?? { world: "", x: 0, y: 0, z: 0 }])
  return (
    <div className="flex flex-col gap-3">
      <div className="flex flex-wrap items-center gap-2">
        <Button type="button" variant="outline" size="sm" disabled={disabled} onClick={add}>
          <PlusIcon aria-hidden />
          {t("steward.settings.add")}
        </Button>
        <TakePosition
          shape="block"
          disabled={disabled}
          onTaken={(taken) =>
            wheel.write("wheel-blocks", [
              ...rows,
              { world: taken.world, x: Math.floor(taken.x), y: Math.floor(taken.y), z: Math.floor(taken.z) },
            ])
          }
        />
      </div>
      <ListEditor
        id={fieldId(wheel.id, "wheel-blocks")}
        label={wheel.node("wheel-blocks").label}
        rows={rows}
        rowKey={(_, index) => String(index)}
        rowName={(row) => `${row.world} ${row.x} ${row.y} ${row.z}`}
        disabled={disabled}
        empty="No wheel blocks configured."
        columns={[
          {
            key: "world",
            header: wheel.node("wheel-blocks.world").label,
            track: "minmax(8rem,1fr)",
            render: (row, index) => {
              const id = fieldId(wheel.id, `wheel-blocks.${index}.world`)
              return (
                <ReferencePicker
                  id={id}
                  label={wheel.node("wheel-blocks.world").label}
                  reference={worldRef}
                  values={row.world === "" ? [] : [row.world]}
                  multi={false}
                  disabled={disabled}
                  compact
                  typed={
                    <Input
                      id={id}
                      value={row.world}
                      disabled={disabled}
                      onChange={(event) => wheel.write(`wheel-blocks.${index}.world`, event.target.value)}
                    />
                  }
                  onChange={(picked) => wheel.write(`wheel-blocks.${index}.world`, picked[0] ?? "")}
                />
              )
            },
          },
          ...(["x", "y", "z"] as const).map((axis) => ({
            key: axis,
            header: wheel.node(`wheel-blocks.${axis}`).label,
            track: "minmax(4rem,5.5rem)",
            render: (row: (typeof rows)[number], index: number) => (
              <NumberBox
                id={fieldId(wheel.id, `wheel-blocks.${index}.${axis}`)}
                value={row[axis]}
                whole
                disabled={disabled}
                onChange={(value) => wheel.write(`wheel-blocks.${index}.${axis}`, value)}
                onProblem={(problem) => wheel.unread(`wheel-blocks.${index}.${axis}`, problem)}
              />
            ),
          })),
        ]}
        onRemove={(index) =>
          wheel.write(
            "wheel-blocks",
            rows.filter((_, at) => at !== index),
          )
        }
      />
    </div>
  )
}

function WheelPrizes({ wheel }: { wheel: SettingGroupState<"smp/wheel"> }) {
  const rows = wheel.get("wheel-prizes")
  const [chosen, choose] = useState<number | null>(null)
  const selected = chosen !== null && chosen < rows.length ? chosen : rows.length > 0 ? 0 : null
  const locked = wheel.environmentOverridden("wheel-prizes")
  const disabled = !wheel.writable || locked
  const at = (key: string): `${string}.${number}.${string}` => `wheel-prizes.${selected ?? 0}.${key}`
  const totalWeight = rows.reduce((sum, prize) => sum + Math.max(0, prize.weight), 0)
  const add = (prize?: (typeof rows)[number]) => {
    wheel.write("wheel-prizes", [
      ...rows,
      prize ?? wheel.node("wheel-prizes").defaults ?? { item: "", amount: 1, weight: 1, data: "", structure: "" },
    ])
    choose(rows.length)
  }
  return (
    <ListInspector
      id={fieldId(wheel.id, "wheel-prizes")}
      label={wheel.node("wheel-prizes").label}
      rows={rows}
      rowKey={(_, index) => String(index)}
      rowLabel={(prize) => (prize.item ? nameOfId(prize.item) : "New prize")}
      renderDetail={(prize) => {
        const share = totalWeight > 0 ? `${((Math.max(0, prize.weight) / totalWeight) * 100).toFixed(1)}%` : "0%"
        return (
          <span className="flex items-center gap-2 tnum">
            <span>{prize.amount}x</span>
            <span>{share}</span>
          </span>
        )
      }}
      selected={selected}
      onSelect={choose}
      empty="No wheel prizes configured."
      actions={
        <Button type="button" variant="outline" size="sm" disabled={disabled} onClick={() => add()}>
          <PlusIcon aria-hidden />
          {t("steward.settings.add")}
        </Button>
      }
      inspectorTitle={selected === null ? "" : rows[selected]?.item ? nameOfId(rows[selected].item) : "Prize"}
      inspectorActions={
        selected === null ? null : (
          <>
            <Hint tip={t("steward.settings-kit.duplicate", { name: rows[selected]?.item ?? "" })}>
              <Button
                type="button"
                variant="ghost"
                size="icon-sm"
                aria-label={t("steward.settings-kit.duplicate", { name: rows[selected]?.item ?? "" })}
                disabled={disabled}
                onClick={() => add(rows[selected])}
              >
                <CopyIcon aria-hidden />
              </Button>
            </Hint>
            <Hint tip={t("steward.form.remove-named", { name: rows[selected]?.item ?? "" })}>
              <Button
                type="button"
                variant="ghost"
                size="icon-sm"
                aria-label={t("steward.form.remove-named", { name: rows[selected]?.item ?? "" })}
                disabled={disabled}
                onClick={() =>
                  wheel.write(
                    "wheel-prizes",
                    rows.filter((_, index) => index !== selected),
                  )
                }
              >
                <TrashIcon aria-hidden />
              </Button>
            </Hint>
          </>
        )
      }
    >
      <div className="grid grid-cols-2 gap-x-4 gap-y-3">
        <ReferenceSetting group={wheel} path={at("item")} width="full" className="col-span-2" />
        <NumberSetting group={wheel} path={at("amount")} width="full" />
        <NumberSetting group={wheel} path={at("weight")} width="full" />
        <TextSetting group={wheel} path={at("structure")} mono width="full" className="col-span-2" />
        <TextSetting group={wheel} path={at("data")} mono width="full" className="col-span-2" />
      </div>
    </ListInspector>
  )
}
