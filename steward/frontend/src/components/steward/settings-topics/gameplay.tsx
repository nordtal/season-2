import { CopyIcon, PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useState } from "react"

import { Field } from "@/components/steward/field"
import { FormSection } from "@/components/steward/form-section"
import { useSelectedRecordAtFocus } from "@/components/steward/settings-kit/record-focus"
import { NumberSetting, ReferenceSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { ListInspector } from "@/components/steward/settings-kit/list-inspector"
import { useListKeys } from "@/components/steward/settings-kit/list-keys"
import {
  BLOCK,
  LocationSummaryRow,
  SPOT_YAW,
  locationOf,
  settingLocation,
} from "@/components/steward/settings-kit/location"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { fieldId } from "@/lib/setting-groups"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

/** How the game plays on SMP: deaths and graves, rails, the Tunnel Miner enchantment and the boards at spawn. */
export function GameplaySettings({ title, focus }: TopicViewProps) {
  const deaths = useSettingGroup("smp/deaths-and-graves")
  const rails = useSettingGroup("smp/rails")
  const miner = useSettingGroup("smp/tunnel-miner")
  const boards = useSettingGroup("smp/boards")
  const blocks = t("steward.settings-kit.unit-blocks")
  const speed = t("steward.settings-kit.unit-blocks-per-second")
  return (
    <SettingsWorkspace title={title} groups={[deaths, rails, miner, boards]} focus={focus}>
      <FormSection title={t("steward.settings-kit.gameplay-deaths")} columns={3}>
        <NumberSetting group={deaths} path="death-penalty" unit={t("steward.settings-kit.unit-aura")} />
        <NumberSetting group={deaths} path="death-penalty-listed" unit={t("steward.settings-kit.unit-aura")} />
        <NumberSetting
          group={deaths}
          path="grave-max-age-hours"
          unit={t("steward.settings-kit.unit-hours", { count: deaths.get("grave-max-age-hours") })}
        />
        <ReferenceSetting group={deaths} path="death-causes-listed" className="sm:col-span-2 lg:col-span-3" />
      </FormSection>
      <FormSection title={t("steward.settings-kit.gameplay-rails")} columns={3}>
        <NumberSetting group={rails} path="top-speed" unit={speed} />
        <NumberSetting
          group={rails}
          path="acceleration"
          unit={t("steward.settings-kit.unit-blocks-per-second-squared")}
        />
        <NumberSetting group={rails} path="crawl-speed" unit={speed} />
        <NumberSetting group={rails} path="station-width" unit={blocks} />
        <NumberSetting group={rails} path="junction-switch" unit={blocks} />
        <SpawnStation rails={rails} />
      </FormSection>
      <FormSection title={t("steward.settings-kit.gameplay-tunnel-miner")} columns={3}>
        <NumberSetting group={miner} path="time-factor" />
      </FormSection>
      <FormSection title={boards.node("boards").label} columns={1}>
        <Boards boards={boards} />
      </FormSection>
    </SettingsWorkspace>
  )
}

/** The one block of the spawn station, or the action that sets one. */
function SpawnStation({ rails }: { rails: SettingGroupState<"smp/rails"> }) {
  const node = rails.node("spawn-station")
  const station = rails.get("spawn-station")[0]
  const bound = settingLocation(rails, "spawn-station.0", BLOCK)
  return (
    <Field
      id={fieldId(rails.id, "spawn-station")}
      label={node.label}
      help={node.help || undefined}
      explanation={node.explanation || undefined}
      changed={rails.differs("spawn-station")}
      className="sm:col-span-2 lg:col-span-3"
    >
      <LocationSummaryRow
        name={node.label}
        shape={BLOCK}
        disabled={!rails.writable}
        setLabel={t("steward.settings-kit.gameplay-set-station")}
        {...bound}
        fieldIds={[fieldId(rails.id, "spawn-station"), ...bound.fieldIds]}
        onApply={(changes) =>
          station === undefined
            ? rails.write("spawn-station", [{ world: "", x: 0, y: 0, z: 0, ...changes }])
            : bound.onApply(changes)
        }
        onRemove={() => rails.write("spawn-station", [])}
      />
    </Field>
  )
}

/** The boards as a list beside the fields of the selected one, which also takes the admin's own position. */
function Boards({ boards }: { boards: SettingGroupState<"smp/boards"> }) {
  const rows = boards.get("boards")
  const rawSaved = boards.savedValue("boards")
  const savedRows = Array.isArray(rawSaved) ? rawSaved : []
  const rowKeys = useListKeys(rows, savedRows, boards.document?.revision, boards.fieldState("boards").changed)
  const [chosen, choose] = useState<number | null>(null)
  useSelectedRecordAtFocus(boards.id, "boards", choose)
  const selected = chosen !== null && chosen < rows.length ? chosen : rows.length > 0 ? 0 : null
  const at = (key: string): `${string}.${number}.${string}` => `boards.${selected ?? 0}.${key}`
  const add = (board: (typeof rows)[number] | undefined) => {
    rowKeys.onAppend()
    boards.write("boards", [...rows, board ?? boards.node("boards").defaults ?? {}])
    choose(rows.length)
  }
  return (
    <ListInspector
      id={fieldId(boards.id, "boards")}
      label={boards.node("boards").label}
      rows={rows}
      rowKey={(_, index) => rowKeys.keyAt(index)}
      rowLabel={(board) => board.kind}
      renderDetail={(board) => (
        <span className="tnum">
          {t("steward.settings-kit.gameplay-board-at", { world: board.world, x: board.x, y: board.y, z: board.z })}
        </span>
      )}
      selected={selected}
      onSelect={choose}
      empty={t("steward.settings-kit.gameplay-no-boards")}
      actions={
        <Button type="button" variant="outline" disabled={!boards.writable} onClick={() => add(undefined)}>
          <PlusIcon aria-hidden />
          {t("steward.settings-kit.gameplay-add-board")}
        </Button>
      }
      inspectorTitle={selected === null ? "" : (rows[selected]?.kind ?? "")}
      inspectorActions={
        selected === null ? null : (
          <>
            <Hint tip={t("steward.settings-kit.duplicate", { name: rows[selected]?.kind ?? "" })}>
              <Button
                type="button"
                variant="ghost"
                size="icon"
                aria-label={t("steward.settings-kit.duplicate", { name: rows[selected]?.kind ?? "" })}
                disabled={!boards.writable}
                onClick={() => add(rows[selected])}
              >
                <CopyIcon aria-hidden />
              </Button>
            </Hint>
            <RemoveAction
              label={t("steward.form.remove-named", { name: rows[selected]?.kind ?? "" })}
              disabled={!boards.writable}
              onClick={() => {
                rowKeys.onRemove(selected)
                boards.write(
                  "boards",
                  rows.filter((_, index) => index !== selected),
                )
              }}
            />
          </>
        )
      }
    >
      <div className="flex flex-col gap-3">
        <TextSetting group={boards} path={at("kind")} width="full" />
        {selected === null ? null : (
          <LocationSummaryRow
            key={rowKeys.keyAt(selected)}
            flat
            name={rows[selected]?.kind ?? ""}
            shape={SPOT_YAW}
            disabled={!boards.writable}
            {...settingLocation(boards, `boards.${selected}`, SPOT_YAW, {
              saved: locationOf(rowKeys.savedAt(selected)),
              hasSavedOverride: true,
            })}
          />
        )}
      </div>
    </ListInspector>
  )
}

function RemoveAction({ label, disabled, onClick }: { label: string; disabled: boolean; onClick: () => void }) {
  return (
    <Hint tip={label}>
      <Button type="button" variant="ghost" size="icon" aria-label={label} disabled={disabled} onClick={onClick}>
        <TrashIcon aria-hidden />
      </Button>
    </Hint>
  )
}
