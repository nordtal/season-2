import { EmptyState } from "@/components/steward/empty-state"
import { FormSection } from "@/components/steward/form-section"
import { Panel } from "@/components/steward/panel"
import { Failure, SkeletonText } from "@/components/steward/query-state"
import { RecreateButton } from "@/components/steward/recreate"
import { SaveBar } from "@/components/steward/save-bar"
import { DaysSetting, NumberSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace, focusField } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { ApiError } from "@/lib/api"
import { combined, type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"

/** Consolidated backup schedule, retention windows, disk budget, and database dump settings. */
export function BackupPolicySettings({ title, focus }: TopicViewProps) {
  const backup = useSettingGroup("network/backup")
  return (
    <SettingsWorkspace title={title} groups={[backup]} focus={focus}>
      <BackupPolicyFields backup={backup} />
    </SettingsWorkspace>
  )
}

/** Embedded backup settings panel for the scrolling Backups page, without fixed-height nested scrolling. */
export function BackupPolicyPanel({ title }: { title: string }) {
  const backup = useSettingGroup("network/backup")
  const draft = combined([backup])
  const missing = backup.failure instanceof ApiError && backup.failure.status === 404
  const problem = backup.document?.problem

  return (
    <Panel title={title} ariaLabel={title}>
      {problem ? (
        <div role="alert" className="text-label text-destructive">
          {t("steward.settings.refused", { problem })}
        </div>
      ) : null}
      {backup.restartDue ? (
        <div role="status" className="flex flex-wrap items-center justify-between gap-2 text-label">
          <span>{t("steward.settings-kit.restart-band", { service: serviceTitle(backup.group.service) })}</span>
          <RecreateButton service={backup.group.service} size="sm" />
        </div>
      ) : null}
      {backup.loading ? (
        <div className="flex flex-col gap-3">
          <SkeletonText className="text-heading" width="medium" />
          <SkeletonText className="text-body" width="long" />
          <SkeletonText className="text-body" width="long" />
        </div>
      ) : missing ? (
        <EmptyState title={t("steward.settings-kit.not-published", { service: serviceTitle(backup.group.service) })} />
      ) : backup.failure ? (
        <Failure error={backup.failure} />
      ) : (
        <div className="flex flex-col gap-6">
          <BackupPolicyFields backup={backup} />
          <SaveBar
            changes={draft.changes}
            saving={draft.saving}
            error={draft.error}
            saveError={draft.saveError}
            onJumpToError={draft.errorField === undefined ? undefined : () => focusField(draft.errorField)}
            onDiscard={draft.discard}
            onSave={backup.save}
            className="rounded-md border border-border"
          />
        </div>
      )}
    </Panel>
  )
}

/** Reusable backup policy fields shared between Network settings and the inline Backups panel. */
export function BackupPolicyFields({ backup }: { backup: SettingGroupState<"network/backup"> }) {
  return (
    <>
      <FormSection title={t("steward.settings-kit.backup-schedule")} columns={2}>
        <TextSetting group={backup} path="at" mono width="sm" placeholder="04:45" />
        <DaysSetting group={backup} path="days" className="sm:col-span-2" />
      </FormSection>
      <FormSection title={t("steward.settings-kit.backup-retention")} columns={2}>
        <NumberSetting group={backup} path="retention.daily" unit={t("steward.settings-kit.unit-days")} />
        <NumberSetting group={backup} path="retention.weekly" unit={t("steward.settings-kit.unit-weeks")} />
        <NumberSetting group={backup} path="retention.monthly" unit={t("steward.settings-kit.unit-months")} />
        <NumberSetting group={backup} path="retention.collapse-after-days" unit={t("steward.settings-kit.unit-days")} />
      </FormSection>
      <FormSection title={t("steward.settings-kit.backup-storage")} columns={2}>
        <TextSetting group={backup} path="database-service" mono width="md" />
        <NumberSetting group={backup} path="patience-minutes" unit={t("steward.settings-kit.unit-minutes")} />
        <NumberSetting group={backup} path="budget-percent" unit={t("steward.settings-kit.unit-percent")} />
        <NumberSetting group={backup} path="keep-free-percent" unit={t("steward.settings-kit.unit-percent")} />
      </FormSection>
    </>
  )
}
