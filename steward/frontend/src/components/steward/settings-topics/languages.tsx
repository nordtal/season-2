import { TrashIcon } from "@/components/ui/icons"
import { Link } from "@tanstack/react-router"
import { useMemo, useState } from "react"

import { FormSection } from "@/components/steward/form-section"
import { TextSetting } from "@/components/steward/settings-kit/fields"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { StatusBadge } from "@/components/steward/status"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import {
  ResponsiveAlertDialog,
  ResponsiveAlertDialogCancel,
  ResponsiveAlertDialogContent,
  ResponsiveAlertDialogDescription,
  ResponsiveAlertDialogFooter,
  ResponsiveAlertDialogHeader,
  ResponsiveAlertDialogTitle,
} from "@/components/ui/responsive-dialog"
import { languageName } from "@/lib/language-names"
import { fieldId } from "@/lib/setting-groups"
import { topicFile } from "@/lib/settings-registry"
import { useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

const SUPPORTED_LANGUAGES = ["en", "de"] as const
const SUPPORTED_LANGUAGE_SET: ReadonlySet<string> = new Set(SUPPORTED_LANGUAGES)

/** Fixed supported network languages, legacy stored tags with dependent regions, and default time zone. */
export function LanguagesSettings({ title, focus }: TopicViewProps) {
  const group = useSettingGroup("network/language-and-time")
  const access = useSettingGroup("discord-bot/access")
  const onboarding = useSettingGroup("discord-bot/onboarding")
  const [confirmRemove, setConfirmRemove] = useState<string | null>(null)
  const languages = group.get("languages")
  const legacyTags = useMemo(() => languages.filter((tag) => !SUPPORTED_LANGUAGE_SET.has(tag)), [languages])
  const regionsByLanguage = useMemo(() => {
    const map = new Map<string, string[]>()
    for (const country of onboarding.values.countries) {
      const name = country.name || country.key
      if (!name) continue
      const existing = map.get(country.language)
      if (existing) existing.push(name)
      else map.set(country.language, [name])
    }
    return map
  }, [onboarding.values.countries])
  const bound = useMemo(() => new Set(access.values.languages.map((entry) => entry.tag)), [access.values.languages])
  const unbound = languages.filter((tag) => !bound.has(tag))
  const disabled = !group.writable || group.environmentOverridden("languages")
  const confirmRegions = confirmRemove === null ? [] : (regionsByLanguage.get(confirmRemove) ?? [])

  return (
    <SettingsWorkspace title={title} groups={[group]} focus={focus}>
      <FormSection columns={2}>
        <div className="space-y-1 text-label">
          <p>{t("steward.settings-kit.english-default")}</p>
          <p className="text-muted-foreground">{t("steward.settings-kit.onboarding-language-choice")}</p>
        </div>
        <TextSetting group={group} path="default-time-zone" width="md" />
        <div
          id={fieldId(group.id, "languages")}
          tabIndex={-1}
          data-slot="field"
          className="flex flex-col gap-2 rounded-md outline-none transition-shadow sm:col-span-2 data-[field-highlight=true]:ring-2 data-[field-highlight=true]:ring-primary data-[field-highlight=true]:ring-offset-2 data-[field-highlight=true]:ring-offset-background"
        >
          <span className="text-label font-medium text-foreground">
            {t("steward.settings-kit.languages-supported")}
          </span>
          <div className="flex flex-wrap items-center gap-2">
            {SUPPORTED_LANGUAGES.map((tag) => (
              <Badge key={tag} variant="outline" className="gap-1.5 font-normal">
                <span>{languageName(tag)}</span>
                <span className="text-caption text-muted-foreground">{tag}</span>
              </Badge>
            ))}
          </div>
        </div>
      </FormSection>
      {legacyTags.length > 0 ? (
        <FormSection title={t("steward.settings-kit.languages-legacy")} columns={1}>
          <div className="flex flex-col gap-2">
            {legacyTags.map((tag) => {
              const name = languageName(tag)
              const dependent = regionsByLanguage.get(tag) ?? []
              return (
                <div
                  key={tag}
                  className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border p-3 text-label"
                >
                  <div className="flex min-w-0 flex-col gap-1">
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="font-medium">{name}</span>
                      {name !== tag ? <span className="text-caption text-muted-foreground">{tag}</span> : null}
                    </div>
                    {dependent.length > 0 ? (
                      <div className="flex flex-wrap items-center gap-2 text-caption text-muted-foreground">
                        <span>
                          {t("steward.settings-kit.languages-legacy-regions", { regions: dependent.join(", ") })}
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
                  </div>
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    disabled={disabled}
                    onClick={() => setConfirmRemove(tag)}
                  >
                    <TrashIcon aria-hidden />
                    {t("steward.form.remove-named", { name })}
                  </Button>
                </div>
              )
            })}
          </div>
        </FormSection>
      ) : null}
      {unbound.length > 0 ? (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border p-3 text-label">
          <div className="flex flex-wrap items-center gap-2">
            <StatusBadge tone="warn">{t("steward.settings-kit.languages-unbound")}</StatusBadge>
            <span className="text-muted-foreground">
              {t("steward.settings-kit.languages-unbound-note", { languages: unbound.join(", ") })}
            </span>
          </div>
          <Link
            to="/services/$name"
            params={{ name: "discord-bot" }}
            search={{ tab: "settings", file: topicFile("discord-access") }}
            className="text-primary-text hover:underline"
          >
            {t("steward.settings-kit.languages-open-access")}
          </Link>
        </div>
      ) : null}
      <ResponsiveAlertDialog open={confirmRemove !== null} onOpenChange={(open) => !open && setConfirmRemove(null)}>
        <ResponsiveAlertDialogContent>
          <ResponsiveAlertDialogHeader>
            <ResponsiveAlertDialogTitle>
              {confirmRemove !== null
                ? t("steward.settings-kit.languages-legacy-remove-title", { language: languageName(confirmRemove) })
                : ""}
            </ResponsiveAlertDialogTitle>
            <ResponsiveAlertDialogDescription>
              {confirmRemove !== null
                ? confirmRegions.length > 0
                  ? t("steward.settings-kit.languages-legacy-remove-body", { language: languageName(confirmRemove) })
                  : t("steward.settings-kit.languages-legacy-remove-body-unused", {
                      language: languageName(confirmRemove),
                    })
                : ""}
            </ResponsiveAlertDialogDescription>
          </ResponsiveAlertDialogHeader>
          <ResponsiveAlertDialogFooter>
            <ResponsiveAlertDialogCancel>{t("steward.form.cancel")}</ResponsiveAlertDialogCancel>
            <Button
              type="button"
              variant="destructive"
              onClick={() => {
                if (confirmRemove !== null) {
                  group.write(
                    "languages",
                    languages.filter((item) => item !== confirmRemove),
                  )
                }
                setConfirmRemove(null)
              }}
            >
              {confirmRemove !== null ? t("steward.form.remove-named", { name: languageName(confirmRemove) }) : ""}
            </Button>
          </ResponsiveAlertDialogFooter>
        </ResponsiveAlertDialogContent>
      </ResponsiveAlertDialog>
    </SettingsWorkspace>
  )
}
