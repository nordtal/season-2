import { PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useMemo, useState } from "react"

import { Field } from "@/components/steward/field"
import { FormSection } from "@/components/steward/form-section"
import { QueryState } from "@/components/steward/query-state"
import { GlyphTile } from "@/components/steward/message-editor/preview"
import { ReferenceSetting, SwitchSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { ListInspector } from "@/components/steward/settings-kit/list-inspector"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { languageName } from "@/lib/language-names"
import { useGlyphs } from "@/lib/queries"
import { fieldId } from "@/lib/setting-groups"
import { useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

/** Discord onboarding channels, lock role, and selectable countries. */
export function DiscordOnboardingSettings({ title, focus }: TopicViewProps) {
  const onboarding = useSettingGroup("discord-bot/onboarding")
  const networkLang = useSettingGroup("network/language-and-time")
  const glyphsQuery = useGlyphs()
  const rows = onboarding.get("countries")
  const [chosen, choose] = useState<number | null>(null)
  const selected = chosen !== null && chosen < rows.length ? chosen : rows.length > 0 ? 0 : null
  const disabled = !onboarding.writable || onboarding.environmentOverridden("countries")
  const at = (key: string): `${string}.${number}.${string}` => `countries.${selected ?? 0}.${key}`
  const current = selected === null ? undefined : rows[selected]

  const languages = networkLang.values.languages
  const flags = useMemo(
    () => (glyphsQuery.data ?? []).filter((glyph) => glyph.name.startsWith("flag-")),
    [glyphsQuery.data],
  )
  const flagOf = (name: string) => flags.find((glyph) => glyph.name === name)

  const add = () => {
    onboarding.write("countries", [
      ...rows,
      { key: "", name: "", zone: "Europe/Berlin", language: languages[0] ?? "en", emoji: "", glyph: "" },
    ])
    choose(rows.length)
  }

  const languagePath = at("language")
  const glyphPath = at("glyph")
  const languageNode = onboarding.node("countries.language")
  const glyphNode = onboarding.node("countries.glyph")
  const currentLanguage = current?.language ?? ""
  const currentGlyph = current?.glyph ?? ""

  return (
    <SettingsWorkspace title={title} groups={[onboarding]} focus={focus}>
      <FormSection title={t("steward.settings-kit.discord-onboarding-channels")} columns={2}>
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
          renderLabel={(entry, index) => {
            const flag = flagOf(entry.glyph)
            const name =
              entry.name || entry.key || t("steward.settings-kit.discord-country-numbered", { index: index + 1 })
            return (
              <span className="flex min-w-0 items-center gap-2">
                {entry.emoji ? <span aria-hidden>{entry.emoji}</span> : null}
                {flag ? <GlyphTile glyph={flag} className="size-5 shrink-0" /> : null}
                <span className="truncate">{name}</span>
              </span>
            )
          }}
          renderDetail={(entry) => (
            <span className="text-muted-foreground">{languageName(entry.language) || entry.language}</span>
          )}
          selected={selected}
          onSelect={choose}
          empty={t("steward.settings-kit.discord-no-countries")}
          actions={
            <Button type="button" variant="outline" size="sm" disabled={disabled} onClick={add}>
              <PlusIcon aria-hidden />
              {t("steward.settings.add-country")}
            </Button>
          }
          inspectorTitle={
            selected === null ? "" : current?.name || current?.key || t("steward.settings-kit.discord-country-fallback")
          }
          inspectorActions={
            selected === null ? null : (
              <Hint tip={t("steward.form.remove-named", { name: current?.name || String(selected + 1) })}>
                <Button
                  type="button"
                  variant="ghost"
                  size="icon-sm"
                  disabled={disabled}
                  aria-label={t("steward.form.remove-named", { name: current?.name || String(selected + 1) })}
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
            <Field
              id={fieldId(onboarding.id, languagePath)}
              label={languageNode.label}
              explanation={languageNode.explanation || undefined}
              changed={onboarding.differs(languagePath)}
              error={onboarding.errorAt(languagePath)}
            >
              <Select
                value={languages.includes(currentLanguage) ? currentLanguage : ""}
                disabled={disabled || languages.length === 0}
                onValueChange={(next) => {
                  if (languages.includes(next)) onboarding.write(languagePath, next)
                }}
              >
                <SelectTrigger id={fieldId(onboarding.id, languagePath)} className="w-full">
                  <SelectValue placeholder={t("steward.settings.choose-one")} />
                </SelectTrigger>
                <SelectContent>
                  {languages.map((tag) => (
                    <SelectItem key={tag} value={tag}>
                      {languageName(tag)}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </Field>
            <TextSetting group={onboarding} path={at("zone")} mono width="full" />
            <TextSetting group={onboarding} path={at("emoji")} width="full" />
            <Field
              id={fieldId(onboarding.id, glyphPath)}
              label={glyphNode.label}
              explanation={glyphNode.explanation || undefined}
              changed={onboarding.differs(glyphPath)}
              error={onboarding.errorAt(glyphPath)}
            >
              <QueryState query={glyphsQuery} rows={1}>
                {() => (
                  <Select
                    value={flags.some((glyph) => glyph.name === currentGlyph) ? currentGlyph : ""}
                    disabled={disabled || flags.length === 0}
                    onValueChange={(next) => {
                      if (flags.some((glyph) => glyph.name === next)) onboarding.write(glyphPath, next)
                    }}
                  >
                    <SelectTrigger id={fieldId(onboarding.id, glyphPath)} className="w-full">
                      <SelectValue placeholder={t("steward.settings.choose-one")} />
                    </SelectTrigger>
                    <SelectContent>
                      {flags.map((glyph) => (
                        <SelectItem key={glyph.name} value={glyph.name}>
                          <span className="inline-flex items-center gap-2">
                            <GlyphTile glyph={glyph} className="size-5 shrink-0" />
                            <span>{glyph.name}</span>
                          </span>
                        </SelectItem>
                      ))}
                    </SelectContent>
                  </Select>
                )}
              </QueryState>
            </Field>
          </div>
        </ListInspector>
      </FormSection>
    </SettingsWorkspace>
  )
}
