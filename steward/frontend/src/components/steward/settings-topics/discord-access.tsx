import { DiscordRoleCatalogue } from "@/components/steward/settings-topics/discord-role-catalogue"
import { PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useMemo, useState } from "react"

import { FormSection } from "@/components/steward/form-section"
import { useSelectedRecordAtFocus } from "@/components/steward/settings-kit/record-focus"
import { NumberSetting, ReferenceSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { DraftDot } from "@/components/steward/draft-dot"
import { Segmented } from "@/components/steward/segmented"
import { Button } from "@/components/ui/button"
import { languageName } from "@/lib/language-names"
import { fieldId, isJsonObject, sameJson } from "@/lib/setting-groups"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

/** Discord roles, channels, per-language bindings, payment and link timers, and Steward URL. */
export function DiscordAccessSettings({ title, focus }: TopicViewProps) {
  const access = useSettingGroup("discord-bot/access")
  const bot = useSettingGroup("discord-bot/bot")
  const networkLang = useSettingGroup("network/language-and-time")

  return (
    <SettingsWorkspace title={title} groups={[access, bot]} focus={focus}>
      <FormSection title={t("steward.settings-kit.discord-roles")} columns={2}>
        <DiscordRoleCatalogue />
        <ReferenceSetting group={access} path="role-names.access" width="full" />
        <ReferenceSetting group={access} path="role-names.donor" width="full" />
        <ReferenceSetting group={access} path="role-names.admin" width="full" />
        <ReferenceSetting group={access} path="channels.admin" width="full" />
      </FormSection>
      <FormSection title={t("steward.settings-kit.discord-timers")} columns={2}>
        <NumberSetting group={access} path="payment.request-ttl-hours" unit={t("steward.settings-kit.unit-hours")} />
        <NumberSetting group={access} path="expiry-reminder-lead-days" unit={t("steward.settings-kit.unit-days")} />
        <NumberSetting
          group={access}
          path="role-reconcile-interval-minutes"
          unit={t("steward.settings-kit.unit-minutes")}
        />
        <NumberSetting group={access} path="link-code-attempts-per-hour" />
        <TextSetting group={bot} path="steward-url" width="full" className="sm:col-span-2" />
      </FormSection>
      <DiscordAccessLanguages access={access} spoken={networkLang.values.languages} />
    </SettingsWorkspace>
  )
}

function DiscordAccessLanguages({
  access,
  spoken,
}: {
  access: SettingGroupState<"discord-bot/access">
  spoken: readonly string[]
}) {
  const rows = access.get("languages")
  const tags = useMemo(() => [...new Set([...spoken, ...rows.map((entry) => entry.tag)])], [spoken, rows])
  const [chosen, choose] = useState<string | null>(null)
  useSelectedRecordAtFocus(access.id, "languages", (position) => {
    const tag = rows[position]?.tag
    if (tag !== undefined) choose(tag)
  })
  const current = chosen !== null && tags.includes(chosen) ? chosen : tags[0]
  const index = rows.findIndex((entry) => entry.tag === current)
  const disabled = !access.writable || access.environmentOverridden("languages")
  const at = (key: string): `${string}.${number}.${string}` => `languages.${index}.${key}`
  const saved = access.savedValue("languages")
  const savedRows = Array.isArray(saved) ? saved : []

  const bind = (tag: string) => {
    access.write("languages", [
      ...rows,
      {
        tag,
        "role-name": "",
        "link-channel": "",
        "hunger-games-channel": "",
        "status-channel": "",
        "announcement-channel": "",
        category: "",
        "rules-channel": "",
        emoji: "",
      },
    ])
  }
  const options = tags.map((tag) => {
    const entry = rows.find((row) => row.tag === tag)
    const before = savedRows.find((row) => isJsonObject(row) && row.tag === tag)
    const edited = !sameJson(entry ?? null, before ?? null)
    return {
      value: tag,
      label: (
        <>
          <span>{languageName(tag)}</span>
          {entry === undefined ? (
            <span className="text-muted-foreground">{t("steward.settings-kit.discord-not-set-up")}</span>
          ) : null}
          {edited ? <DraftDot label={t("steward.settings-kit.unsaved-change")} /> : null}
        </>
      ),
    }
  })

  return (
    <FormSection group={access} title={access.node("languages").label} columns={1}>
      {current === undefined ? null : (
        <div className="@container/inspector-fields flex flex-col gap-3">
          {/* The switcher picks the tag, so a search or error jump to a binding's tag lands here. */}
          <div id={index === -1 ? undefined : fieldId(access.id, at("tag"))} tabIndex={-1} className="outline-none">
            <Segmented
              ariaLabel={access.node("languages").label}
              value={current}
              options={options}
              onChange={(next) => choose(next)}
            />
          </div>
          {!spoken.includes(current) ? (
            <div className="flex flex-col gap-3 rounded-md border border-border p-3 text-label">
              <span className="text-muted-foreground">
                {t("steward.settings-kit.discord-extra-language", { language: languageName(current) })}
              </span>
              <dl className="grid grid-cols-1 gap-x-4 gap-y-2 @inspector-fields/inspector-fields:grid-cols-2">
                {Object.entries(rows[index] ?? {})
                  .filter(([key, value]) => key !== "tag" && value !== "")
                  .map(([key, value]) => (
                    <div key={key} className="flex min-w-0 flex-col gap-0.5">
                      <dt className="text-caption text-muted-foreground">{access.node(at(key)).label}</dt>
                      <dd className="wrap-anywhere">{value}</dd>
                    </div>
                  ))}
              </dl>
              <Button
                type="button"
                variant="outline"
                size="sm"
                className="self-start"
                disabled={disabled}
                onClick={() =>
                  access.write(
                    "languages",
                    rows.filter((entry) => entry.tag !== current),
                  )
                }
              >
                <TrashIcon aria-hidden />
                {t("steward.form.remove-named", { name: languageName(current) })}
              </Button>
            </div>
          ) : index === -1 ? (
            <div className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border p-3 text-label">
              <span className="text-muted-foreground">
                {t("steward.settings-kit.discord-not-set-up-note", { language: languageName(current) })}
              </span>
              <Button type="button" variant="outline" size="sm" disabled={disabled} onClick={() => bind(current)}>
                <PlusIcon aria-hidden />
                {t("steward.settings-kit.discord-bind", { language: languageName(current) })}
              </Button>
            </div>
          ) : (
            <div className="grid grid-cols-1 gap-x-4 gap-y-3 @inspector-fields/inspector-fields:grid-cols-2">
              <ReferenceSetting group={access} path={at("role-name")} width="full" />
              <TextSetting group={access} path={at("emoji")} width="full" />
              <ReferenceSetting group={access} path={at("category")} width="full" />
              <ReferenceSetting group={access} path={at("rules-channel")} width="full" />
              <ReferenceSetting group={access} path={at("link-channel")} width="full" />
              <ReferenceSetting group={access} path={at("status-channel")} width="full" />
              <ReferenceSetting group={access} path={at("announcement-channel")} width="full" />
              <ReferenceSetting
                group={access}
                path={at("hunger-games-channel")}
                width="full"
                className="@inspector-fields/inspector-fields:col-span-2"
              />
            </div>
          )}
        </div>
      )}
    </FormSection>
  )
}
