import { Link } from "@tanstack/react-router"
import { useMemo } from "react"

import { FormSection } from "@/components/steward/form-section"
import { StringListSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { StatusBadge } from "@/components/steward/status"
import { topicFile } from "@/lib/settings-registry"
import { useSettingGroup } from "@/lib/use-setting-group"

/** Canonical network language list and default time zone, with live Discord binding status. */
export function LanguagesSettings({ title, focus }: TopicViewProps) {
  const group = useSettingGroup("network/language-and-time")
  const access = useSettingGroup("discord-bot/access")
  const languages = group.get("languages")
  const bound = useMemo(() => new Set(access.values.languages.map((entry) => entry.tag)), [access.values.languages])
  const unbound = languages.filter((tag) => !bound.has(tag))

  return (
    <SettingsWorkspace title={title} groups={[group]} focus={focus}>
      <FormSection title="Languages and time" columns={2}>
        <TextSetting group={group} path="default-language" mono width="sm" />
        <TextSetting group={group} path="default-time-zone" mono width="md" />
        <StringListSetting group={group} path="languages" className="sm:col-span-2" />
      </FormSection>
      {unbound.length > 0 ? (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border p-3 text-label">
          <div className="flex flex-wrap items-center gap-2">
            <StatusBadge tone="warn">Unbound in Discord</StatusBadge>
            <span className="text-muted-foreground">
              {unbound.join(", ")} have no channel or role binding in Discord Access yet.
            </span>
          </div>
          <Link
            to="/services/$name"
            params={{ name: "discord-bot" }}
            search={{ tab: "settings", file: topicFile("discord-access") }}
            className="text-primary-text hover:underline"
          >
            Open Discord Access
          </Link>
        </div>
      ) : null}
    </SettingsWorkspace>
  )
}
