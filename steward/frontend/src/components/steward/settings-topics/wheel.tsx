import { CopyIcon, PlusIcon, TrashIcon } from "@/components/ui/icons"
import { use, useRef, useState } from "react"

import { FormSection } from "@/components/steward/form-section"
import { EnchantmentBadges, ItemLines, useItemDetails } from "@/components/steward/game-item"
import {
  InspectFocusScope,
  NamespaceBadge,
  ReferenceInspectTrigger,
  ReferenceMark,
} from "@/components/steward/game-reference"
import { CaptureNoticeScope } from "@/components/steward/game-groups/in-game-capture"
import { chance } from "@/components/steward/game-groups/model"
import { PackState } from "@/components/steward/game-groups/pack-state"
import { TakeInButton } from "@/components/steward/game-groups/take-in"
import { SettingsVersion } from "@/components/steward/reference-picker"
import { NumberSetting, ReferenceSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { useListKeys } from "@/components/steward/settings-kit/list-keys"
import {
  BLOCK,
  LocationAddButton,
  LocationSummaryRow,
  locationOf,
  settingLocation,
} from "@/components/steward/settings-kit/location"
import { ListInspector } from "@/components/steward/settings-kit/list-inspector"
import { useSelectedRecordAtFocus } from "@/components/steward/settings-kit/record-focus"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { Hint } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Button } from "@/components/ui/button"
import type { ConfigReference, GameData } from "@/lib/api"
import { useGameData } from "@/lib/queries"
import { resolveGameReference, resolveObservedItem } from "@/lib/references"
import { fieldId } from "@/lib/setting-groups"
import { t } from "@/lib/texts"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { cn } from "@/lib/utils"

type PrizeRow = SettingGroupState<"smp/wheel">["values"]["wheel-prizes"][number]

function resolvePrize(
  prize: PrizeRow,
  customName: string | undefined,
  itemRef: ConfigReference,
  game: GameData | undefined,
  expectedVersion: string | undefined,
) {
  if (prize.data.trim() !== "") {
    return resolveObservedItem(prize.item, game, { service: "smp", customName })
  }
  return resolveGameReference({
    reference: itemRef,
    value: prize.item,
    game,
    service: "smp",
    expectedVersion,
    mode: "typed",
    customName,
  })
}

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
  const rawSaved = wheel.savedValue("wheel-blocks")
  const savedRows = Array.isArray(rawSaved) ? rawSaved : []
  const rowKeys = useListKeys(rows, savedRows, wheel.document?.revision, wheel.fieldState("wheel-blocks").changed)
  const editButtons = useRef(new Map<number, HTMLButtonElement>())
  const addedIndex = useRef<number | null>(null)
  const locked = wheel.environmentOverridden("wheel-blocks")
  const disabled = !wheel.writable || locked
  return (
    <div id={fieldId(wheel.id, "wheel-blocks")} tabIndex={-1} className="flex flex-col gap-2 outline-none">
      {rows.length === 0 ? (
        <p className="text-caption text-muted-foreground">{t("steward.settings-kit.wheel-no-blocks")}</p>
      ) : (
        rows.map((_, index) => {
          const name = t("steward.settings-kit.wheel-block-numbered", { index: index + 1 })
          const saved = locationOf(rowKeys.savedAt(index))
          return (
            <LocationSummaryRow
              key={rowKeys.keyAt(index)}
              name={name}
              labelled
              shape={BLOCK}
              disabled={disabled}
              editButtonRef={(node) => {
                if (node === null) editButtons.current.delete(index)
                else editButtons.current.set(index, node)
              }}
              {...settingLocation(wheel, `wheel-blocks.${index}`, BLOCK, { saved, hasSavedOverride: true })}
              onRemove={() => {
                rowKeys.onRemove(index)
                wheel.write(
                  "wheel-blocks",
                  rows.filter((__, at) => at !== index),
                )
              }}
            />
          )
        })
      )}
      <div>
        <LocationAddButton
          label={t("steward.settings-kit.wheel-add-block")}
          title={t("steward.settings-kit.wheel-add-block")}
          shape={BLOCK}
          disabled={disabled}
          onAdd={(block) => {
            addedIndex.current = rows.length
            rowKeys.onAppend()
            wheel.write("wheel-blocks", [...rows, { world: block.world, x: block.x, y: block.y, z: block.z }])
          }}
          onAddedFocus={() => {
            const target = addedIndex.current
            addedIndex.current = null
            if (target !== null) editButtons.current.get(target)?.focus()
          }}
        />
      </div>
      {wheel.errorAt("wheel-blocks") ? (
        <p role="alert" className="text-caption text-destructive">
          {wheel.errorAt("wheel-blocks")}
        </p>
      ) : null}
    </div>
  )
}

function PrizeRowLeading({
  prize,
  itemRef,
  game,
  expectedVersion,
}: {
  prize: PrizeRow
  itemRef: ConfigReference
  game: GameData | undefined
  expectedVersion: string | undefined
}) {
  if (!prize.item.trim()) {
    return (
      <span aria-hidden className="flex size-5 shrink-0 items-center justify-center text-muted-foreground">
        <TERM_ICON.item className="size-4" />
      </span>
    )
  }
  const resolved = resolvePrize(prize, undefined, itemRef, game, expectedVersion)
  return (
    <span className="flex size-5 shrink-0 items-center justify-center">
      <ReferenceMark resolved={resolved} icons={game?.icons} size={20} />
    </span>
  )
}

function PrizeRowLabel({
  prize,
  itemRef,
  game,
  expectedVersion,
}: {
  prize: PrizeRow
  itemRef: ConfigReference
  game: GameData | undefined
  expectedVersion: string | undefined
}) {
  const details = useItemDetails(prize.data, "smp")
  const resolved = resolvePrize(prize, details.name, itemRef, game, expectedVersion)
  const label = prize.item.trim() || details.name ? resolved.label : t("steward.settings-kit.wheel-new-prize")
  const unknown = resolved.status === "unknown"
  return (
    <span className="flex min-w-0 items-center gap-1.5">
      <span className={cn("truncate", unknown && "font-mono text-caption text-warning")}>{label}</span>
      <NamespaceBadge namespace={resolved.namespace} />
      {details.enchantments.length > 0 ? <EnchantmentBadges enchantments={details.enchantments} most={1} /> : null}
    </span>
  )
}

function PrizeItemPreview({
  prize,
  itemRef,
  game,
  expectedVersion,
}: {
  prize: PrizeRow
  itemRef: ConfigReference
  game: GameData | undefined
  expectedVersion: string | undefined
}) {
  const details = useItemDetails(prize.data, "smp")
  if (!prize.item && !prize.data) return null
  const resolved = resolvePrize(prize, details.name, itemRef, game, expectedVersion)
  const unknown = resolved.status === "unknown"
  return (
    <InspectFocusScope>
      <div className="flex flex-col gap-1.5 border-b border-border pb-3">
        <div className="flex items-center gap-2">
          <ReferenceMark resolved={resolved} icons={game?.icons} size={24} />
          <div className="flex min-w-0 flex-1 flex-wrap items-center gap-1.5">
            <span className={cn("truncate text-label font-medium", unknown && "font-mono text-caption text-warning")}>
              {resolved.label}
            </span>
            <NamespaceBadge namespace={resolved.namespace} />
            {unknown && resolved.warning ? <span className="sr-only">{resolved.warning}</span> : null}
          </div>
          <ReferenceInspectTrigger resolved={resolved} icons={game?.icons} itemDetails={details} />
        </div>
        <EnchantmentBadges enchantments={details.enchantments} className="justify-start" />
        <ItemLines lines={details.lines} />
      </div>
    </InspectFocusScope>
  )
}

function WheelPrizes({ wheel }: { wheel: SettingGroupState<"smp/wheel"> }) {
  const game = useGameData()
  const expectedVersion = use(SettingsVersion)
  const rows = wheel.get("wheel-prizes")
  const [chosen, choose] = useState<number | null>(null)
  useSelectedRecordAtFocus(wheel.id, "wheel-prizes", choose)
  const selected = chosen !== null && chosen < rows.length ? chosen : rows.length > 0 ? 0 : null
  const locked = wheel.environmentOverridden("wheel-prizes")
  const disabled = !wheel.writable || locked
  const at = (key: string): `${string}.${number}.${string}` => `wheel-prizes.${selected ?? 0}.${key}`
  const totalWeight = rows.reduce((sum, prize) => sum + Math.max(0, prize.weight), 0)
  const current = selected === null ? undefined : rows[selected]
  const itemRef = wheel.node("wheel-prizes.item").refers ?? { to: "ITEM", optional: false }
  const currentDetails = useItemDetails(current?.data ?? "", "smp")
  const currentResolved = current
    ? resolvePrize(current, currentDetails.name, itemRef, game.data, expectedVersion)
    : undefined
  const currentLabel =
    current && (current.item.trim() || currentDetails.name)
      ? (currentResolved?.label ?? t("steward.settings-kit.wheel-prize-fallback"))
      : t("steward.settings-kit.wheel-prize-fallback")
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
      renderLeading={(prize) => (
        <PrizeRowLeading prize={prize} itemRef={itemRef} game={game.data} expectedVersion={expectedVersion} />
      )}
      renderLabel={(prize) => (
        <PrizeRowLabel prize={prize} itemRef={itemRef} game={game.data} expectedVersion={expectedVersion} />
      )}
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
      inspectorTitle={selected === null ? "" : currentLabel}
      inspectorActions={
        selected === null ? null : (
          <>
            <Hint tip={t("steward.settings-kit.duplicate", { name: currentLabel })}>
              <Button
                type="button"
                variant="ghost"
                size="icon-sm"
                aria-label={t("steward.settings-kit.duplicate", { name: currentLabel })}
                disabled={disabled}
                onClick={() => add(current)}
              >
                <CopyIcon aria-hidden />
              </Button>
            </Hint>
            <Hint tip={t("steward.form.remove-named", { name: currentLabel })}>
              <Button
                type="button"
                variant="ghost"
                size="icon-sm"
                aria-label={t("steward.form.remove-named", { name: currentLabel })}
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
      {current ? (
        <PrizeItemPreview prize={current} itemRef={itemRef} game={game.data} expectedVersion={expectedVersion} />
      ) : null}
      <div className="grid grid-cols-1 gap-x-4 gap-y-3 @inspector-fields/inspector-fields:grid-cols-2">
        <ReferenceSetting
          group={wheel}
          path={at("item")}
          width="full"
          className="@inspector-fields/inspector-fields:col-span-2"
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
        <TextSetting
          group={wheel}
          path={at("structure")}
          mono
          width="full"
          className="@inspector-fields/inspector-fields:col-span-2"
        />
        <TextSetting
          group={wheel}
          path={at("data")}
          mono
          width="full"
          className="@inspector-fields/inspector-fields:col-span-2"
        />
      </div>
    </ListInspector>
  )
}
