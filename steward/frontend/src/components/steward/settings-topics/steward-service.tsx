import { Link } from "@tanstack/react-router"

import { FormSection } from "@/components/steward/form-section"
import { NumberSetting, ReferenceSetting, SwitchSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { topicFile } from "@/lib/settings-registry"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"
import { ScheduleFields } from "@/components/steward/settings-kit/schedule-fields"

/** Steward web interface, bank polling, update schedule, and steward-agent run settings. */
export function StewardServiceSettings({ title, focus }: TopicViewProps) {
  const steward = useSettingGroup("steward/steward")
  const web = useSettingGroup("steward/web")
  const runs = useSettingGroup("steward-agent/runs")
  const seconds = t("steward.settings-kit.unit-seconds")
  const webRestart = !web.group.live
  const runsRestart = !runs.group.live
  return (
    <SettingsWorkspace title={title} groups={[steward, web, runs]} focus={focus}>
      <FormSection title={t("steward.settings-kit.steward-bunq")} columns={3}>
        <NumberSetting group={steward} path="http-timeout-seconds" unit={seconds} />
        <BunqFields steward={steward} />
      </FormSection>
      <FormSection title={t("steward.settings-kit.steward-updates")} columns={2}>
        <UpdateScheduleFields steward={steward} />
      </FormSection>
      <FormSection title={t("steward.settings-kit.steward-web-keys")} restartRequired={webRestart} columns={2}>
        <TextSetting group={web} path="public-url" mono width="full" className="sm:col-span-2" />
        <TextSetting group={web} path="webauthn.relying-party-id" mono width="full" />
        <NumberSetting group={web} path="session-days" unit={t("steward.settings-kit.unit-days")} />
      </FormSection>
      <FormSection title={t("steward.settings-kit.steward-discord")} restartRequired={webRestart} columns={2}>
        <TextSetting group={web} path="discord.client-id" mono width="full" />
        <TextSetting group={web} path="discord.guild-id" mono width="full" />
        <ReferenceSetting group={web} path="discord.root-id" width="full" className="sm:col-span-2" />
      </FormSection>
      <FormSection title={t("steward.settings-kit.steward-web-push")} restartRequired={webRestart} columns={2}>
        <TextSetting group={web} path="web-push.public-key" mono width="full" />
        <TextSetting group={web} path="web-push.subject" mono width="full" />
      </FormSection>
      <FormSection title={t("steward.settings-kit.steward-google-drive")} restartRequired={webRestart} columns={2}>
        <TextSetting group={web} path="google-drive.client-id" mono width="full" className="sm:col-span-2" />
      </FormSection>
      <FormSection title={t("steward.settings-kit.steward-avatars")} restartRequired={webRestart} columns={2}>
        <TextSetting group={web} path="avatars.minecraft-head-base-url" mono width="full" className="sm:col-span-2" />
      </FormSection>
      <FormSection title={t("steward.settings-kit.steward-agent")} restartRequired={runsRestart} columns={2}>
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
    <SettingsWorkspace
      title={title}
      groups={[steward]}
      embedded
      headerActions={
        <Link
          to="/system"
          search={{ tab: "settings", file: topicFile("steward-service") }}
          className="text-caption font-medium text-primary-text hover:underline"
        >
          {t("steward.settings-kit.edit-all", { topic: t("steward.settings-kit.topic-steward-service") })}
        </Link>
      }
    >
      <div className="grid grid-cols-1 items-start gap-x-6 gap-y-4 sm:grid-cols-2">
        <UpdateScheduleFields steward={steward} />
      </div>
    </SettingsWorkspace>
  )
}

/** Reusable update schedule fields shared between System settings and the inline Updates panel. */
export function UpdateScheduleFields({ steward }: { steward: SettingGroupState<"steward/steward"> }) {
  return (
    <ScheduleFields
      group={steward}
      timePath="update.at"
      daysPath="update.days"
      placeholder={t("steward.settings-kit.steward-updates-at-placeholder")}
      disabledNote={t("steward.settings-kit.steward-updates-disabled")}
      missingDayNote={t("steward.settings-kit.steward-updates-no-day")}
    />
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
