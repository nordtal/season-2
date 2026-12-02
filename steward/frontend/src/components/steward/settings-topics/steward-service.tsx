import { FormSection } from "@/components/steward/form-section"
import {
  DaysSetting,
  NumberSetting,
  ReferenceSetting,
  SwitchSetting,
  TextSetting,
  timeOfDayProblem,
} from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"
import { hasRecognizedWeekday } from "@/lib/weekdays"

/** Steward web interface, bank polling, update schedule, and steward-agent run settings. */
export function StewardServiceSettings({ title, focus }: TopicViewProps) {
  const steward = useSettingGroup("steward/steward")
  const web = useSettingGroup("steward/web")
  const runs = useSettingGroup("steward-agent/runs")
  const seconds = t("steward.settings-kit.unit-seconds")
  return (
    <SettingsWorkspace title={title} groups={[steward, web, runs]} focus={focus}>
      <FormSection title={t("steward.settings-kit.steward-bunq")} columns={3}>
        <NumberSetting group={steward} path="http-timeout-seconds" unit={seconds} />
        <BunqFields steward={steward} />
      </FormSection>
      <FormSection title={t("steward.settings-kit.steward-updates")} columns={2}>
        <UpdateScheduleFields steward={steward} />
      </FormSection>
      <FormSection title={t("steward.settings-kit.steward-web")} columns={2}>
        <TextSetting group={web} path="public-url" mono width="full" className="sm:col-span-2" />
        <TextSetting group={web} path="webauthn.relying-party-id" mono width="full" />
        <NumberSetting group={web} path="session-days" unit={t("steward.settings-kit.unit-days")} />
        <TextSetting group={web} path="discord.client-id" mono width="full" />
        <TextSetting group={web} path="discord.guild-id" mono width="full" />
        <ReferenceSetting group={web} path="discord.root-id" width="full" />
        <TextSetting group={web} path="avatars.minecraft-head-base-url" mono width="full" />
        <TextSetting group={web} path="web-push.public-key" mono width="full" />
        <TextSetting group={web} path="web-push.subject" mono width="full" />
        <TextSetting group={web} path="google-drive.client-id" mono width="full" className="sm:col-span-2" />
      </FormSection>
      <FormSection title={t("steward.settings-kit.steward-agent")} columns={2}>
        <NumberSetting group={runs} path="http-timeout-seconds" unit={seconds} />
        <NumberSetting group={runs} path="download-timeout-seconds" unit={seconds} />
        <SwitchSetting group={runs} path="bootstrap" />
        <SwitchSetting group={runs} path="mojang-assets" />
      </FormSection>
    </SettingsWorkspace>
  )
}

const UPDATE_SCHEDULE_PATHS = ["update.at", "update.days"] as const

/** Paths edited by `BunqFields`, used to scope partial `steward/steward` panels. */
export const BUNQ_PATHS = ["bunq.poll-interval-seconds", "bunq.recent-payment-count"] as const

/** Embedded update schedule panel for the scrolling Updates page. */
export function UpdateSchedulePanel({ title = t("steward.settings-kit.steward-updates") }: { title?: string }) {
  const steward = useSettingGroup("steward/steward", { paths: UPDATE_SCHEDULE_PATHS })
  return (
    <SettingsWorkspace title={title} groups={[steward]} embedded>
      <div className="grid grid-cols-1 items-start gap-x-6 gap-y-4 sm:grid-cols-2">
        <UpdateScheduleFields steward={steward} />
      </div>
    </SettingsWorkspace>
  )
}

/** Reusable update schedule fields shared between System settings and the inline Updates panel. */
export function UpdateScheduleFields({ steward }: { steward: SettingGroupState<"steward/steward"> }) {
  const scheduled = steward.get("update.at").trim() !== ""
  const missingDay = scheduled && !hasRecognizedWeekday(steward.get("update.days"))
  return (
    <>
      <TextSetting
        group={steward}
        path="update.at"
        mono
        width="sm"
        placeholder={t("steward.settings-kit.steward-updates-at-placeholder")}
        validate={timeOfDayProblem}
      />
      <DaysSetting group={steward} path="update.days" inactive={!scheduled} className="sm:col-span-2" />
      {!scheduled ? (
        <p className="text-caption text-muted-foreground sm:col-span-2">
          {t("steward.settings-kit.steward-updates-disabled")}
        </p>
      ) : missingDay ? (
        <p role="status" className="text-caption text-warning sm:col-span-2">
          {t("steward.settings-kit.steward-updates-no-day")}
        </p>
      ) : null}
    </>
  )
}

/** Reusable bunq polling fields shared between System settings and the inline Payments panel. */
export function BunqFields({ steward }: { steward: SettingGroupState<"steward/steward"> }) {
  return (
    <>
      <NumberSetting group={steward} path="bunq.poll-interval-seconds" unit={t("steward.settings-kit.unit-seconds")} />
      <NumberSetting group={steward} path="bunq.recent-payment-count" />
    </>
  )
}
