import { CopyIcon, PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useState } from "react"

import { Field } from "@/components/steward/field"
import { FormSection } from "@/components/steward/form-section"
import { TakePosition } from "@/components/steward/game-groups/take-position"
import { useSelectedRecordAtFocus } from "@/components/steward/settings-kit/record-focus"
import { NumberBox, NumberSetting, ReferenceSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { ListInspector } from "@/components/steward/settings-kit/list-inspector"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { ReferencePicker } from "@/components/steward/reference-picker"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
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
        <NumberSetting group={deaths} path="grave-max-age-hours" unit={t("steward.settings-kit.unit-hours")} />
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
  const id = fieldId(rails.id, "spawn-station")
  const worldId = fieldId(rails.id, "spawn-station.0.world")
  const error = (["world", "x", "y", "z"] as const)
    .map((key) => rails.errorAt(`spawn-station.0.${key}`))
    .find((found) => found !== undefined)
  return (
    <Field
      id={id}
      label={node.label}
      help={node.help || undefined}
      explanation={node.explanation || undefined}
      changed={rails.differs("spawn-station")}
      error={error ?? rails.errorAt("spawn-station")}
      className="sm:col-span-2 lg:col-span-3"
    >
      {station === undefined ? (
        <div id={id} tabIndex={-1} className="outline-none">
          <Button
            type="button"
            variant="outline"
            disabled={!rails.writable}
            onClick={() => rails.write("spawn-station", [node.defaults ?? {}])}
          >
            <PlusIcon aria-hidden />
            {t("steward.settings-kit.gameplay-set-station")}
          </Button>
        </div>
      ) : (
        <div id={id} tabIndex={-1} className="flex flex-wrap items-end gap-2 outline-none">
          <div className="flex w-field-md max-w-full flex-col gap-1">
            <label htmlFor={worldId} className="text-caption font-medium text-muted-foreground">
              {rails.node("spawn-station.world").label}
            </label>
            <ReferencePicker
              id={worldId}
              label={rails.node("spawn-station.world").label}
              reference={rails.node("spawn-station.world").refers ?? { to: "WORLD", optional: false }}
              values={station.world === "" ? [] : [station.world]}
              multi={false}
              disabled={!rails.writable}
              compact
              typed={
                <Input
                  id={worldId}
                  value={station.world}
                  disabled={!rails.writable}
                  autoComplete="off"
                  spellCheck={false}
                  aria-invalid={rails.errorAt("spawn-station.0.world") !== undefined}
                  onChange={(event) => rails.write("spawn-station.0.world", event.target.value)}
                />
              }
              onChange={(values) => rails.write("spawn-station.0.world", values[0] ?? "")}
            />
          </div>
          {(["x", "y", "z"] as const).map((key) => {
            const coordId = fieldId(rails.id, `spawn-station.0.${key}`)
            const coordLabel = rails.node(`spawn-station.${key}`).label
            return (
              <div key={key} className="flex flex-col gap-1">
                <label htmlFor={coordId} className="text-caption font-medium text-muted-foreground">
                  {coordLabel}
                </label>
                <NumberBox
                  id={coordId}
                  value={station[key]}
                  whole
                  disabled={!rails.writable}
                  className="w-field-xs"
                  onChange={(value) => rails.write(`spawn-station.0.${key}`, value)}
                  onProblem={(problem) => rails.unread(`spawn-station.0.${key}`, problem)}
                />
              </div>
            )
          })}
          <TakePosition
            shape="block"
            disabled={!rails.writable}
            onTaken={(taken) =>
              rails.write("spawn-station", [
                { world: taken.world, x: Math.floor(taken.x), y: Math.floor(taken.y), z: Math.floor(taken.z) },
              ])
            }
          />
          <RemoveAction
            label={t("steward.form.remove-named", { name: node.label })}
            disabled={!rails.writable}
            onClick={() => rails.write("spawn-station", [])}
          />
        </div>
      )}
    </Field>
  )
}

/** The boards as a list beside the fields of the selected one, which also takes the admin's own position. */
function Boards({ boards }: { boards: SettingGroupState<"smp/boards"> }) {
  const rows = boards.get("boards")
  const [chosen, choose] = useState<number | null>(null)
  useSelectedRecordAtFocus(boards.id, "boards", choose)
  const selected = chosen !== null && chosen < rows.length ? chosen : rows.length > 0 ? 0 : null
  const at = (key: string): `${string}.${number}.${string}` => `boards.${selected ?? 0}.${key}`
  const add = (board: (typeof rows)[number] | undefined) => {
    boards.write("boards", [...rows, board ?? boards.node("boards").defaults ?? {}])
    choose(rows.length)
  }
  return (
    <ListInspector
      id={fieldId(boards.id, "boards")}
      label={boards.node("boards").label}
      rows={rows}
      rowKey={(_, index) => String(index)}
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
        <Button type="button" variant="outline" size="sm" disabled={!boards.writable} onClick={() => add(undefined)}>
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
                size="icon-sm"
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
              onClick={() =>
                boards.write(
                  "boards",
                  rows.filter((_, index) => index !== selected),
                )
              }
            />
          </>
        )
      }
    >
      <div className="grid grid-cols-2 gap-x-4 gap-y-3">
        <TextSetting group={boards} path={at("kind")} width="full" />
        <ReferenceSetting group={boards} path={at("world")} width="full" />
        <NumberSetting group={boards} path={at("x")} width="full" />
        <NumberSetting group={boards} path={at("y")} width="full" />
        <NumberSetting group={boards} path={at("z")} width="full" />
        <NumberSetting group={boards} path={at("yaw")} width="full" unit={t("steward.settings-kit.unit-degrees")} />
      </div>
      <TakePosition
        shape="spot"
        disabled={!boards.writable || selected === null}
        onTaken={(taken) => {
          if (selected === null) return
          boards.write(
            "boards",
            rows.map((board, index) =>
              index === selected
                ? { ...board, world: taken.world, x: taken.x, y: taken.y, z: taken.z, yaw: taken.yaw }
                : board,
            ),
          )
        }}
      />
    </ListInspector>
  )
}

function RemoveAction({ label, disabled, onClick }: { label: string; disabled: boolean; onClick: () => void }) {
  return (
    <Hint tip={label}>
      <Button type="button" variant="ghost" size="icon-sm" aria-label={label} disabled={disabled} onClick={onClick}>
        <TrashIcon aria-hidden />
      </Button>
    </Hint>
  )
}
