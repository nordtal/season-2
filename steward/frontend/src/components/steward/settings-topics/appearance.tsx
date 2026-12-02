import { FormSection } from "@/components/steward/form-section"
import { ReferencePicker } from "@/components/steward/reference-picker"
import { ColourSetting, NumberBox } from "@/components/steward/settings-kit/fields"
import { ListEditor } from "@/components/steward/settings-kit/list-editor"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { Input } from "@/components/ui/input"
import { fieldId } from "@/lib/setting-groups"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

const COLOURS = ["good", "bad", "warn", "neutral", "muted", "accent", "brand", "emphasis", "faint"] as const

const SOUNDS = [
  ["small-success", "small-success.key", "small-success.volume", "small-success.pitch"],
  ["big-success", "big-success.key", "big-success.volume", "big-success.pitch"],
  ["refused", "refused.key", "refused.volume", "refused.pitch"],
  ["loss", "loss.key", "loss.volume", "loss.pitch"],
  ["surface-open", "surface-open.key", "surface-open.volume", "surface-open.pitch"],
  ["surface-close", "surface-close.key", "surface-close.volume", "surface-close.pitch"],
  ["select", "select.key", "select.volume", "select.pitch"],
  ["travel", "travel.key", "travel.volume", "travel.pitch"],
  ["countdown-tick", "countdown-tick.key", "countdown-tick.volume", "countdown-tick.pitch"],
  ["network-event", "network-event.key", "network-event.volume", "network-event.pitch"],
  ["staging", "staging.key", "staging.volume", "staging.pitch"],
  ["reclaimed", "reclaimed.key", "reclaimed.volume", "reclaimed.pitch"],
  ["switch", "switch.key", "switch.volume", "switch.pitch"],
  ["pop", "pop.key", "pop.volume", "pop.pitch"],
  ["departure", "departure.key", "departure.volume", "departure.pitch"],
] as const

type SoundRow = (typeof SOUNDS)[number]
type SoundsState = SettingGroupState<"network/sounds">

function SoundKeyCell({ id, sounds, path }: { id: string; sounds: SoundsState; path: SoundRow[1] }) {
  const locked = sounds.environmentOverridden(path)
  const disabled = !sounds.writable || locked
  const node = sounds.node(path)
  const value = sounds.get(path)
  const error = sounds.errorAt(path)
  const reference = node.refers
  const typed = (
    <Input
      id={id}
      value={value}
      disabled={disabled}
      autoComplete="off"
      spellCheck={false}
      aria-invalid={error !== undefined}
      onChange={(event) => sounds.write(path, event.target.value)}
    />
  )
  return (
    <div className="flex flex-col gap-1">
      {reference ? (
        <ReferencePicker
          id={id}
          label={node.label}
          reference={reference}
          values={value === "" ? [] : [value]}
          multi={false}
          compact
          disabled={disabled}
          typed={typed}
          onChange={(picked) => sounds.write(path, picked[0] ?? "")}
        />
      ) : (
        typed
      )}
      {error ? (
        <p role="alert" className="text-caption text-destructive">
          {error}
        </p>
      ) : null}
    </div>
  )
}

function SoundNumberCell({ id, sounds, path }: { id: string; sounds: SoundsState; path: SoundRow[2] | SoundRow[3] }) {
  const locked = sounds.environmentOverridden(path)
  const disabled = !sounds.writable || locked
  const error = sounds.errorAt(path)
  return (
    <div className="flex flex-col gap-1">
      <NumberBox
        id={id}
        value={sounds.get(path)}
        whole={false}
        disabled={disabled}
        aria-invalid={error !== undefined}
        onChange={(value) => sounds.write(path, value)}
        onProblem={(problem) => sounds.unread(path, problem)}
      />
      {error ? (
        <p role="alert" className="text-caption text-destructive">
          {error}
        </p>
      ) : null}
    </div>
  )
}

/** Unified network colour palette and sound board shared across every server. */
export function AppearanceSettings({ title, focus }: TopicViewProps) {
  const colours = useSettingGroup("network/colours")
  const sounds = useSettingGroup("network/sounds")
  return (
    <SettingsWorkspace title={title} groups={[colours, sounds]} focus={focus}>
      <FormSection title={t("steward.settings-kit.appearance-colours")} columns={3}>
        {COLOURS.map((key) => (
          <ColourSetting key={key} group={colours} path={key} width="full" />
        ))}
      </FormSection>
      <FormSection title={t("steward.settings-kit.appearance-sounds")} columns={1}>
        <ListEditor
          id={fieldId(sounds.id, "small-success")}
          label={t("steward.settings-kit.appearance-sounds")}
          rows={[...SOUNDS]}
          rowKey={([sound]) => sound}
          rowName={([sound]) => sounds.node(sound).label}
          disabled={!sounds.writable}
          empty=""
          columns={[
            {
              key: "sound",
              header: t("steward.settings-kit.appearance-sounds"),
              track: "minmax(8rem,11rem)",
              mobileFull: true,
              render: ([sound, keyPath, volumePath, pitchPath]) => {
                const changed =
                  (sounds.differs(keyPath) && !sounds.environmentOverridden(keyPath)) ||
                  (sounds.differs(volumePath) && !sounds.environmentOverridden(volumePath)) ||
                  (sounds.differs(pitchPath) && !sounds.environmentOverridden(pitchPath))
                return (
                  <span className="flex items-center gap-1.5 text-label font-medium text-foreground">
                    <span className="truncate">{sounds.node(sound).label}</span>
                    {changed ? (
                      <span
                        aria-label={t("steward.settings.changed")}
                        className="size-1.5 shrink-0 rounded-full bg-primary"
                      />
                    ) : null}
                  </span>
                )
              },
            },
            {
              key: "key",
              header: sounds.node("small-success.key").label,
              track: "minmax(12rem,1fr)",
              mobileFull: true,
              render: ([, keyPath]) => <SoundKeyCell id={fieldId(sounds.id, keyPath)} sounds={sounds} path={keyPath} />,
            },
            {
              key: "volume",
              header: sounds.node("small-success.volume").label,
              track: "minmax(4.5rem,6rem)",
              render: ([, , volumePath]) => (
                <SoundNumberCell id={fieldId(sounds.id, volumePath)} sounds={sounds} path={volumePath} />
              ),
            },
            {
              key: "pitch",
              header: sounds.node("small-success.pitch").label,
              track: "minmax(4.5rem,6rem)",
              render: ([, , , pitchPath]) => (
                <SoundNumberCell id={fieldId(sounds.id, pitchPath)} sounds={sounds} path={pitchPath} />
              ),
            },
          ]}
        />
      </FormSection>
    </SettingsWorkspace>
  )
}
