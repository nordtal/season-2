import { PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useMemo, useState } from "react"

import { FormSection } from "@/components/steward/form-section"
import { NumberSetting, ReferenceSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { ListInspector } from "@/components/steward/settings-kit/list-inspector"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { Hint, StatusBadge } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { languageName } from "@/lib/language-names"
import { fieldId } from "@/lib/setting-groups"
import { useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

function labelOf(tag: string, fallback: string) {
  return tag ? languageName(tag) : fallback
}

/** Discord roles, channels, per-language bindings, payment and link timers, and Steward URL. */
export function DiscordAccessSettings({ title, focus }: TopicViewProps) {
  const access = useSettingGroup("discord-bot/access")
  const bot = useSettingGroup("discord-bot/bot")
  const networkLang = useSettingGroup("network/language-and-time")
  const rows = access.get("languages")
  const [chosen, choose] = useState<number | null>(null)
  const selected = chosen !== null && chosen < rows.length ? chosen : rows.length > 0 ? 0 : null
  const disabled = !access.writable || access.environmentOverridden("languages")
  const at = (key: string): `${string}.${number}.${string}` => `languages.${selected ?? 0}.${key}`

  const bound = useMemo(() => new Set(rows.map((entry) => entry.tag)), [rows])
  const unbound = networkLang.values.languages.filter((tag) => !bound.has(tag))

  const addBinding = (tag: string) => {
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
    choose(rows.length)
  }

  return (
    <SettingsWorkspace title={title} groups={[access, bot]} focus={focus}>
      <FormSection title={t("steward.settings-kit.discord-roles")} columns={2}>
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
        <TextSetting group={bot} path="steward-url" mono width="full" className="sm:col-span-2" />
      </FormSection>
      <FormSection title={access.node("languages").label} columns={1}>
        {unbound.length > 0 ? (
          <div className="mb-3 flex flex-wrap items-center justify-between gap-2 rounded-md border border-border p-3 text-label">
            <div className="flex flex-wrap items-center gap-2">
              <StatusBadge tone="warn">{t("steward.settings-kit.discord-unbound")}</StatusBadge>
              <span className="text-muted-foreground">{unbound.map(languageName).join(", ")}</span>
            </div>
            <div className="flex flex-wrap items-center gap-1.5">
              {unbound.map((tag) => (
                <Button
                  key={tag}
                  type="button"
                  variant="outline"
                  size="sm"
                  disabled={disabled}
                  onClick={() => addBinding(tag)}
                >
                  <PlusIcon aria-hidden />
                  {t("steward.settings-kit.discord-bind", { language: languageName(tag) })}
                </Button>
              ))}
            </div>
          </div>
        ) : null}
        <ListInspector
          id={fieldId(access.id, "languages")}
          label={access.node("languages").label}
          rows={rows}
          rowKey={(_, idx) => String(idx)}
          rowLabel={(entry) =>
            labelOf(entry.tag, t("steward.settings-kit.discord-language-numbered", { index: rows.indexOf(entry) + 1 }))
          }
          renderDetail={(entry) => <span>{entry["role-name"] || entry.tag}</span>}
          selected={selected}
          onSelect={choose}
          empty={t("steward.settings-kit.discord-no-bindings")}
          actions={
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={disabled}
              onClick={() => addBinding(unbound[0] ?? "")}
            >
              <PlusIcon aria-hidden />
              {t("steward.settings.add")}
            </Button>
          }
          inspectorTitle={
            selected === null
              ? ""
              : labelOf(rows[selected]?.tag ?? "", t("steward.settings-kit.discord-language-fallback"))
          }
          inspectorActions={
            selected === null ? null : (
              <Hint
                tip={t("steward.form.remove-named", {
                  name: labelOf(rows[selected]?.tag ?? "", String(selected + 1)),
                })}
              >
                <Button
                  type="button"
                  variant="ghost"
                  size="icon-sm"
                  disabled={disabled}
                  aria-label={t("steward.form.remove-named", {
                    name: labelOf(rows[selected]?.tag ?? "", String(selected + 1)),
                  })}
                  onClick={() =>
                    access.write(
                      "languages",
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
          <div className="grid grid-cols-1 gap-x-4 gap-y-3 sm:grid-cols-2">
            <TextSetting group={access} path={at("tag")} mono width="full" />
            <ReferenceSetting group={access} path={at("role-name")} width="full" />
            <TextSetting group={access} path={at("emoji")} width="full" />
            <ReferenceSetting group={access} path={at("category")} width="full" />
            <ReferenceSetting group={access} path={at("rules-channel")} width="full" />
            <ReferenceSetting group={access} path={at("link-channel")} width="full" />
            <ReferenceSetting group={access} path={at("status-channel")} width="full" />
            <ReferenceSetting group={access} path={at("announcement-channel")} width="full" />
            <ReferenceSetting group={access} path={at("hunger-games-channel")} width="full" className="sm:col-span-2" />
          </div>
        </ListInspector>
      </FormSection>
    </SettingsWorkspace>
  )
}
