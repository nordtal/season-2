import { DiscordRoleCatalogue } from "@/components/steward/settings-topics/discord-role-catalogue"
import { PlusIcon, TrashIcon } from "@/components/ui/icons"
import { Link } from "@tanstack/react-router"
import { useMemo, useState } from "react"

import { FormSection } from "@/components/steward/form-section"
import { useSelectedRecordAtFocus } from "@/components/steward/settings-kit/record-focus"
import { NumberSetting, ReferenceSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { DraftDot } from "@/components/steward/draft-dot"
import { Segmented } from "@/components/steward/segmented"
import { Button } from "@/components/ui/button"
import { languageName, SUPPORTED_LANGUAGES, SUPPORTED_LANGUAGE_SET } from "@/lib/language-names"
import { fieldId, isJsonObject, sameJson } from "@/lib/setting-groups"
import { topicFile } from "@/lib/settings-registry"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

const BINDING_KEYS = [
  "role-name",
  "emoji",
  "category",
  "rules-channel",
  "link-channel",
  "status-channel",
  "announcement-channel",
  "hunger-games-channel",
] as const

const HIGHLIGHT_CLASS =
  "rounded-md outline-none transition-shadow data-[field-highlight=true]:ring-2 data-[field-highlight=true]:ring-primary data-[field-highlight=true]:ring-offset-2 data-[field-highlight=true]:ring-offset-background"

function defaultLanguageEmoji(tag: string): string {
  return tag === "de" ? "\u{1F1E9}\u{1F1EA}" : "\u{1F310}"
}

/** Discord roles, channels, per-language bindings, payment and link timers, and Steward URL. */
export function DiscordAccessSettings({ title, focus }: TopicViewProps) {
  const access = useSettingGroup("discord-bot/access")
  const bot = useSettingGroup("discord-bot/bot")
  const onboarding = useSettingGroup("discord-bot/onboarding")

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
        <NumberSetting
          group={access}
          path="payment.request-ttl-hours"
          unit={t("steward.settings-kit.unit-hours", { count: access.get("payment.request-ttl-hours") })}
        />
        <NumberSetting
          group={access}
          path="expiry-reminder-lead-days"
          unit={t("steward.settings-kit.unit-days", { count: access.get("expiry-reminder-lead-days") })}
        />
        <NumberSetting
          group={access}
          path="role-reconcile-interval-minutes"
          unit={t("steward.settings-kit.unit-minutes")}
        />
        <NumberSetting group={access} path="link-code-attempts-per-hour" />
        <TextSetting group={bot} path="steward-url" width="full" className="sm:col-span-2" />
      </FormSection>
      <DiscordAccessLanguages access={access} countries={onboarding.values.countries} />
    </SettingsWorkspace>
  )
}

function DiscordAccessLanguages({
  access,
  countries,
}: {
  access: SettingGroupState<"discord-bot/access">
  countries: SettingGroupState<"discord-bot/onboarding">["values"]["countries"]
}) {
  const rows = access.get("languages")
  const tags = useMemo(() => [...new Set([...SUPPORTED_LANGUAGES, ...rows.map((entry) => entry.tag)])], [rows])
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

  const entry = index === -1 ? undefined : rows[index]
  const dependentRegions = useMemo(
    () =>
      current === undefined
        ? []
        : countries.filter((country) => country.language === current).map((country) => country.name || country.key),
    [countries, current],
  )
  const isSupported = current !== undefined && SUPPORTED_LANGUAGE_SET.has(current)
  const extraOmittedIds =
    current !== undefined && !isSupported && index !== -1 && entry !== undefined
      ? BINDING_KEYS.filter((key) => entry[key] === "").map((key) => fieldId(access.id, at(key)))
      : []
  const populatedFields = Object.entries(entry ?? {}).filter(([key, value]) => key !== "tag" && value !== "")
  const previewEmoji = entry?.emoji.trim() || (current !== undefined ? defaultLanguageEmoji(current) : "")

  return (
    <FormSection group={access} title={access.node("languages").label} columns={1}>
      <div
        id={fieldId(access.id, "languages")}
        tabIndex={-1}
        className="@container/inspector-fields flex flex-col gap-3 outline-none"
      >
        {current === undefined ? null : (
          <>
            {/* The switcher picks the tag, so a search or error jump to a binding's tag lands here. */}
            <div id={index === -1 ? undefined : fieldId(access.id, at("tag"))} tabIndex={-1} className="outline-none">
              <Segmented
                ariaLabel={access.node("languages").label}
                value={current}
                options={options}
                onChange={(next) => choose(next)}
              />
            </div>
            {!isSupported ? (
              <div
                tabIndex={-1}
                data-slot="field"
                data-field-ids={extraOmittedIds.length > 0 ? extraOmittedIds.join(" ") : undefined}
                className={`flex flex-col gap-3 border border-border p-3 text-body ${HIGHLIGHT_CLASS}`}
              >
                <span className="text-muted-foreground">
                  {t("steward.settings-kit.discord-extra-language", { language: languageName(current) })}
                </span>
                {dependentRegions.length > 0 ? (
                  <div className="flex flex-wrap items-center gap-2 text-caption text-muted-foreground">
                    <span>
                      {t("steward.settings-kit.languages-legacy-regions", { regions: dependentRegions.join(", ") })}
                    </span>
                    <Link
                      to="/services/$name"
                      params={{ name: "discord-bot" }}
                      search={{ tab: "settings", file: topicFile("discord-onboarding") }}
                      className="text-primary-text hover:underline"
                    >
                      {t("steward.settings-kit.languages-open-onboarding")}
                    </Link>
                  </div>
                ) : null}
                {populatedFields.length > 0 ? (
                  <dl className="grid grid-cols-1 gap-x-4 gap-y-2 @inspector-fields/inspector-fields:grid-cols-2">
                    {populatedFields.map(([key, value]) => (
                      <div
                        key={key}
                        id={fieldId(access.id, at(key))}
                        tabIndex={-1}
                        data-slot="field"
                        className={`flex min-w-0 flex-col gap-0.5 ${HIGHLIGHT_CLASS}`}
                      >
                        <dt className="text-caption text-muted-foreground">{access.node(at(key)).label}</dt>
                        <dd className="wrap-anywhere">{value}</dd>
                      </div>
                    ))}
                  </dl>
                ) : null}
                <Button
                  type="button"
                  variant="outline"
                  className="self-start"
                  disabled={disabled}
                  onClick={() =>
                    access.write(
                      "languages",
                      rows.filter((row) => row.tag !== current),
                    )
                  }
                >
                  <TrashIcon aria-hidden />
                  {t("steward.form.remove-named", { name: languageName(current) })}
                </Button>
              </div>
            ) : index === -1 ? (
              <div className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border p-3 text-body">
                <span className="text-muted-foreground">
                  {t("steward.settings-kit.discord-not-set-up-note", { language: languageName(current) })}
                </span>
                <Button type="button" variant="outline" disabled={disabled} onClick={() => bind(current)}>
                  <PlusIcon aria-hidden />
                  {t("steward.settings-kit.discord-bind", { language: languageName(current) })}
                </Button>
              </div>
            ) : (
              <div className="grid grid-cols-1 gap-x-4 gap-y-3 @inspector-fields/inspector-fields:grid-cols-2">
                <ReferenceSetting group={access} path={at("role-name")} width="full" />
                <TextSetting
                  group={access}
                  path={at("emoji")}
                  width="full"
                  status={
                    <span
                      role="group"
                      className="inline-flex items-center gap-1.5"
                      aria-label={t("steward.settings-kit.discord-emoji-preview")}
                    >
                      <span className="inline-flex items-center gap-1.5 rounded-sm border border-border bg-card px-2 py-0.5 text-caption text-foreground">
                        <span aria-hidden>{previewEmoji}</span>
                        <span>{languageName(current)}</span>
                      </span>
                    </span>
                  }
                />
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
          </>
        )}
      </div>
    </FormSection>
  )
}
