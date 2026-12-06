import { CopyIcon, PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useState } from "react"

import { FormSection } from "@/components/steward/form-section"
import { EnchantmentBadges, ItemIcon, ItemLines, itemTip, useItemDetails } from "@/components/steward/game-item"
import { CaptureNoticeScope } from "@/components/steward/game-groups/in-game-capture"
import { chance } from "@/components/steward/game-groups/model"
import { PackState } from "@/components/steward/game-groups/pack-state"
import { TakeInButton } from "@/components/steward/game-groups/take-in"
import { TakePosition } from "@/components/steward/game-groups/take-position"
import { NumberBox, NumberSetting, ReferenceSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { ListEditor } from "@/components/steward/settings-kit/list-editor"
import { ListInspector } from "@/components/steward/settings-kit/list-inspector"
import { useSelectedRecordAtFocus } from "@/components/steward/settings-kit/record-focus"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { ReferencePicker } from "@/components/steward/reference-picker"
import { Hint, Tip } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { fieldId } from "@/lib/setting-groups"
import { nameOfId } from "@/lib/references"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

type PrizeRow = SettingGroupState<"smp/wheel">["values"]["wheel-prizes"][number]

/** Where the prize wheel stands and the weighted prizes it rolls. */
export function WheelSettings({ title, focus }: TopicViewProps) {
  const wheel = useSettingGroup("smp/wheel")
  return (
    <SettingsWorkspace title={title} groups={[wheel]} focus={focus}>
      <CaptureNoticeScope>
        <FormSection title={t("steward.game.pack")} columns={1}>
          <PackState />
        </FormSection>
        <FormSection title={wheel.node("wheel-blocks").label} columns={1}>
          <WheelBlocks wheel={wheel} />
        </FormSection>
        <FormSection title={wheel.node("wheel-prizes").label} columns={1}>
          <WheelPrizes wheel={wheel} />
        </FormSection>
      </CaptureNoticeScope>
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
        empty={t("steward.settings-kit.wheel-no-blocks")}
        columns={[
          {
            key: "world",
            header: wheel.node("wheel-blocks.world").label,
            track: "minmax(8rem,1fr)",
            mobileFull: true,
            render: (row, index) => {
              const path = `wheel-blocks.${index}.world`
              const id = fieldId(wheel.id, path)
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
                      aria-invalid={wheel.errorAt(path) !== undefined}
                      onChange={(event) => wheel.write(path, event.target.value)}
                    />
                  }
                  onChange={(picked) => wheel.write(path, picked[0] ?? "")}
                />
              )
            },
          },
          ...(["x", "y", "z"] as const).map((axis) => ({
            key: axis,
            header: wheel.node(`wheel-blocks.${axis}`).label,
            track: "minmax(4rem,5.5rem)",
            render: (row: (typeof rows)[number], index: number) => {
              const path = `wheel-blocks.${index}.${axis}`
              return (
                <NumberBox
                  id={fieldId(wheel.id, path)}
                  value={row[axis]}
                  whole
                  disabled={disabled}
                  aria-invalid={wheel.errorAt(path) !== undefined}
                  onChange={(value) => wheel.write(path, value)}
                  onProblem={(problem) => wheel.unread(path, problem)}
                />
              )
            },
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

function PrizeRowLabel({ prize }: { prize: PrizeRow }) {
  const details = useItemDetails(prize.data)
  const label = details.name || (prize.item ? nameOfId(prize.item) : t("steward.settings-kit.wheel-new-prize"))
  const tip = itemTip(details, 1)
  const content = (
    <span className="flex min-w-0 items-center gap-2">
      {prize.item ? <ItemIcon item={prize.item} size={16} className="shrink-0" /> : null}
      <span className="truncate">{label}</span>
      {details.enchantments.length > 0 ? <EnchantmentBadges enchantments={details.enchantments} most={1} /> : null}
    </span>
  )
  return tip ? <Tip content={tip}>{content}</Tip> : content
}

function PrizeItemPreview({ prize }: { prize: PrizeRow }) {
  const details = useItemDetails(prize.data)
  if (!prize.item && !prize.data) return null
  const label = details.name || (prize.item ? nameOfId(prize.item) : "")
  return (
    <div className="flex flex-col gap-1.5 rounded-md border border-border bg-card p-2.5">
      <div className="flex items-center gap-2">
        {prize.item ? <ItemIcon item={prize.item} size={24} className="shrink-0" /> : null}
        <span className="text-label font-medium">{label}</span>
      </div>
      <EnchantmentBadges enchantments={details.enchantments} className="justify-start" />
      <ItemLines lines={details.lines} />
    </div>
  )
}

function WheelPrizes({ wheel }: { wheel: SettingGroupState<"smp/wheel"> }) {
  const rows = wheel.get("wheel-prizes")
  const [chosen, choose] = useState<number | null>(null)
  useSelectedRecordAtFocus(wheel.id, "wheel-prizes", choose)
  const selected = chosen !== null && chosen < rows.length ? chosen : rows.length > 0 ? 0 : null
  const locked = wheel.environmentOverridden("wheel-prizes")
  const disabled = !wheel.writable || locked
  const at = (key: string): `${string}.${number}.${string}` => `wheel-prizes.${selected ?? 0}.${key}`
  const totalWeight = rows.reduce((sum, prize) => sum + Math.max(0, prize.weight), 0)
  const current = selected === null ? undefined : rows[selected]
  const currentDetails = useItemDetails(current?.data ?? "")
  const add = (prize?: PrizeRow) => {
    wheel.write("wheel-prizes", [
      ...rows,
      prize ?? wheel.node("wheel-prizes").defaults ?? { item: "", amount: 1, weight: 1, data: "", structure: "" },
    ])
    choose(rows.length)
  }
  const replacePrize = (index: number, next: PrizeRow) => {
    wheel.write(
      "wheel-prizes",
      rows.map((row, atIdx) => (atIdx === index ? next : row)),
    )
  }
  return (
    <ListInspector
      sticky
      id={fieldId(wheel.id, "wheel-prizes")}
      label={wheel.node("wheel-prizes").label}
      rows={rows}
      rowKey={(_, index) => String(index)}
      renderLabel={(prize) => <PrizeRowLabel prize={prize} />}
      renderDetail={(prize) => (
        <span className="flex items-center gap-2 tnum">
          <span>{prize.amount}x</span>
          <span>{chance(Math.max(0, prize.weight), totalWeight)}</span>
        </span>
      )}
      selected={selected}
      onSelect={choose}
      empty={t("steward.settings-kit.wheel-no-prizes")}
      actions={
        <Button type="button" variant="outline" size="sm" disabled={disabled} onClick={() => add()}>
          <PlusIcon aria-hidden />
          {t("steward.settings.add")}
        </Button>
      }
      inspectorTitle={
        selected === null
          ? ""
          : currentDetails.name ||
            (current?.item ? nameOfId(current.item) : t("steward.settings-kit.wheel-prize-fallback"))
      }
      inspectorActions={
        selected === null ? null : (
          <>
            <Hint tip={t("steward.settings-kit.duplicate", { name: current?.item ?? "" })}>
              <Button
                type="button"
                variant="ghost"
                size="icon-sm"
                aria-label={t("steward.settings-kit.duplicate", { name: current?.item ?? "" })}
                disabled={disabled}
                onClick={() => add(current)}
              >
                <CopyIcon aria-hidden />
              </Button>
            </Hint>
            <Hint tip={t("steward.form.remove-named", { name: current?.item ?? "" })}>
              <Button
                type="button"
                variant="ghost"
                size="icon-sm"
                aria-label={t("steward.form.remove-named", { name: current?.item ?? "" })}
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
      {current ? <PrizeItemPreview prize={current} /> : null}
      <div className="grid grid-cols-2 gap-x-4 gap-y-3">
        <ReferenceSetting
          group={wheel}
          path={at("item")}
          width="full"
          className="col-span-2"
          action={
            <TakeInButton
              purpose="WHEEL_PRIZE"
              disabled={disabled}
              onTaken={({ item, data }) => {
                if (selected === null || !current) return
                replacePrize(selected, { ...current, item, data })
              }}
            />
          }
          onWrite={(picked) => {
            if (selected === null || !current) return
            const item = typeof picked === "string" ? picked : (picked[0] ?? "")
            replacePrize(selected, { ...current, item, data: item === current.item ? current.data : "" })
          }}
        />
        <NumberSetting group={wheel} path={at("amount")} width="full" />
        <NumberSetting group={wheel} path={at("weight")} width="full" />
        <TextSetting group={wheel} path={at("structure")} mono width="full" className="col-span-2" />
        <TextSetting group={wheel} path={at("data")} mono width="full" className="col-span-2" />
      </div>
    </ListInspector>
  )
}
