import { PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useState } from "react"

import { FormSection } from "@/components/steward/form-section"
import { ReferenceSetting, SwitchSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { ListInspector } from "@/components/steward/settings-kit/list-inspector"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { fieldId } from "@/lib/setting-groups"
import { useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

/** Discord onboarding channels, lock role, and selectable countries. */
export function DiscordOnboardingSettings({ title, focus }: TopicViewProps) {
  const onboarding = useSettingGroup("discord-bot/onboarding")
  const rows = onboarding.get("countries")
  const [chosen, choose] = useState<number | null>(null)
  const selected = chosen !== null && chosen < rows.length ? chosen : rows.length > 0 ? 0 : null
  const disabled = !onboarding.writable || onboarding.environmentOverridden("countries")
  const at = (key: string): `${string}.${number}.${string}` => `countries.${selected ?? 0}.${key}`

  const add = () => {
    onboarding.write("countries", [
      ...rows,
      { key: "", name: "", zone: "Europe/Berlin", language: "en", emoji: "", glyph: "flag-" },
    ])
    choose(rows.length)
  }

  return (
    <SettingsWorkspace title={title} groups={[onboarding]} focus={focus}>
      <FormSection title="Onboarding channels and lock" columns={2}>
        <ReferenceSetting group={onboarding} path="channel" width="full" />
        <ReferenceSetting group={onboarding} path="change-language-channel" width="full" />
        <SwitchSetting group={onboarding} path="lock" />
        <TextSetting group={onboarding} path="lock-role" width="full" />
      </FormSection>
      <FormSection title={onboarding.node("countries").label} columns={1}>
        <ListInspector
          id={fieldId(onboarding.id, "countries")}
          label={onboarding.node("countries").label}
          rows={rows}
          rowKey={(_, idx) => String(idx)}
          rowLabel={(entry) => entry.name || entry.key || `Country ${rows.indexOf(entry) + 1}`}
          renderDetail={(entry) => <span className="font-mono">{entry.language}</span>}
          selected={selected}
          onSelect={choose}
          empty="No countries configured."
          actions={
            <Button type="button" variant="outline" size="sm" disabled={disabled} onClick={add}>
              <PlusIcon aria-hidden />
              {t("steward.settings.add")}
            </Button>
          }
          inspectorTitle={selected === null ? "" : rows[selected]?.name || rows[selected]?.key || "Country"}
          inspectorActions={
            selected === null ? null : (
              <Hint tip={t("steward.form.remove-named", { name: rows[selected]?.name || String(selected + 1) })}>
                <Button
                  type="button"
                  variant="ghost"
                  size="icon-sm"
                  disabled={disabled}
                  aria-label={t("steward.form.remove-named", { name: rows[selected]?.name || String(selected + 1) })}
                  onClick={() =>
                    onboarding.write(
                      "countries",
                      rows.filter((_, idx) => idx !== selected),
                    )
                  }
                >
                  <TrashIcon aria-hidden />
                </Button>
              </Hint>
            )
          }
        >
          <div className="grid grid-cols-2 gap-x-4 gap-y-3">
            <TextSetting group={onboarding} path={at("key")} mono width="full" />
            <TextSetting group={onboarding} path={at("name")} width="full" />
            <TextSetting group={onboarding} path={at("language")} mono width="full" />
            <TextSetting group={onboarding} path={at("zone")} mono width="full" />
            <TextSetting group={onboarding} path={at("emoji")} width="full" />
            <TextSetting group={onboarding} path={at("glyph")} mono width="full" />
          </div>
        </ListInspector>
      </FormSection>
    </SettingsWorkspace>
  )
}
