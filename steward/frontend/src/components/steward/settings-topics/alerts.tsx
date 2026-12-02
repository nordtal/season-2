import { Link } from "@tanstack/react-router"

import { FormSection } from "@/components/steward/form-section"
import { NumberSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { topicFile } from "@/lib/settings-registry"
import { useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

/** Host resource and backup age thresholds that raise Steward alerts. */
export function AlertsSettings({ title, focus, embedded = false }: TopicViewProps & { embedded?: boolean }) {
  const alerts = useSettingGroup("steward/alerts")
  return (
    <SettingsWorkspace
      title={title}
      groups={[alerts]}
      focus={focus}
      embedded={embedded}
      headerActions={
        embedded ? (
          <Link
            to="/system"
            search={{ tab: "settings", file: topicFile("alerts") }}
            className="text-caption font-medium text-primary-text hover:underline"
          >
            {t("steward.settings-kit.edit-all", { topic: t("steward.settings-kit.topic-alerts") })}
          </Link>
        ) : undefined
      }
    >
      <FormSection title={embedded ? undefined : t("steward.settings-kit.alerts-thresholds")} columns={3}>
        <NumberSetting group={alerts} path="disk-percent" unit={t("steward.settings-kit.unit-percent")} />
        <NumberSetting group={alerts} path="memory-percent" unit={t("steward.settings-kit.unit-percent")} />
        <NumberSetting group={alerts} path="backup-age-hours" unit={t("steward.settings-kit.unit-hours")} />
      </FormSection>
    </SettingsWorkspace>
  )
}
