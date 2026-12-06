import { DiscordRoleCatalogue } from "@/components/steward/settings-topics/discord-role-catalogue"
import { PlusIcon, TrashIcon } from "@/components/ui/icons"
import { useContext, useEffect, useMemo, useRef, useState } from "react"

import { FormSection } from "@/components/steward/form-section"
import { QueryState } from "@/components/steward/query-state"
import { GlyphTile } from "@/components/steward/message-editor/preview"
import {
  FocusedFieldContext,
  FocusedFieldTargetContext,
  useSelectedRecordAtFocus,
} from "@/components/steward/settings-kit/record-focus"
import { ReferenceSetting, SelectSetting, SwitchSetting, TextSetting } from "@/components/steward/settings-kit/fields"
import { ListInspector } from "@/components/steward/settings-kit/list-inspector"
import { focusField, SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { languageName } from "@/lib/language-names"
import { useGlyphs } from "@/lib/queries"
import { fieldId } from "@/lib/setting-groups"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

/** Discord onboarding channels, lock role, and selectable countries. */
export function DiscordOnboardingSettings({ title, focus }: TopicViewProps) {
  const onboarding = useSettingGroup("discord-bot/onboarding")
  const networkLang = useSettingGroup("network/language-and-time")

  return (
    <SettingsWorkspace title={title} groups={[onboarding]} focus={focus}>
      <FormSection title={t("steward.settings-kit.discord-onboarding-channels")} columns={2}>
        <ReferenceSetting group={onboarding} path="channel" width="full" />
        <ReferenceSetting group={onboarding} path="change-language-channel" width="full" />
        <DiscordRoleCatalogue />
        <SwitchSetting group={onboarding} path="lock" />
        <ReferenceSetting group={onboarding} path="lock-role" width="full" />
      </FormSection>
      <DiscordOnboardingCountries onboarding={onboarding} languages={networkLang.values.languages} />
    </SettingsWorkspace>
  )
}

function DiscordOnboardingCountries({
  onboarding,
  languages,
}: {
  onboarding: SettingGroupState<"discord-bot/onboarding">
  languages: readonly string[]
}) {
  const glyphsQuery = useGlyphs()
  const rows = onboarding.get("countries")
  const [chosen, choose] = useState<number | null>(null)
  useSelectedRecordAtFocus(onboarding.id, "countries", choose)
  const selected = chosen !== null && chosen < rows.length ? chosen : rows.length > 0 ? 0 : null
  const disabled = !onboarding.writable || onboarding.environmentOverridden("countries")
  const at = (key: string): `${string}.${number}.${string}` => `countries.${selected ?? 0}.${key}`
  const current = selected === null ? undefined : rows[selected]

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
  const focus = useContext(FocusedFieldContext)
  const focusTarget = useContext(FocusedFieldTargetContext)
  const retriedGlyphFocus = useRef<{ id: string; seq: number } | null>(null)
  const glyphFieldId = fieldId(onboarding.id, glyphPath)

  useEffect(() => {
    if (!glyphsQuery.isSuccess) return undefined
    const targetId = focusTarget ? focusTarget.id : focus
    const seq = focusTarget?.seq ?? 0
    if (targetId !== glyphFieldId) return undefined
    if (retriedGlyphFocus.current?.id === targetId && retriedGlyphFocus.current.seq === seq) return undefined
    const frame = window.requestAnimationFrame(() => {
      if (focusField(targetId)) {
        retriedGlyphFocus.current = { id: targetId, seq }
      }
    })
    return () => window.cancelAnimationFrame(frame)
  }, [glyphsQuery.isSuccess, focus, focusTarget, glyphFieldId])

  return (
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
              {flag ? (
                <GlyphTile glyph={flag} className="size-5 shrink-0" />
              ) : entry.emoji ? (
                <span aria-hidden>{entry.emoji}</span>
              ) : null}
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
        <div className="grid grid-cols-1 gap-x-4 gap-y-3 @inspector-fields/inspector-fields:grid-cols-2">
          <TextSetting group={onboarding} path={at("key")} mono width="full" />
          <TextSetting group={onboarding} path={at("name")} width="full" />
          <SelectSetting
            group={onboarding}
            path={languagePath}
            width="full"
            placeholder={t("steward.settings.choose-one")}
            options={languages.map((tag) => ({ value: tag, label: languageName(tag) }))}
          />
          <TextSetting group={onboarding} path={at("zone")} width="full" />
          <TextSetting group={onboarding} path={at("emoji")} width="full" />
          <QueryState query={glyphsQuery} rows={1}>
            {() => (
              <SelectSetting
                group={onboarding}
                path={glyphPath}
                width="full"
                placeholder={t("steward.settings.choose-one")}
                options={flags.map((glyph) => ({
                  value: glyph.name,
                  label: (
                    <span className="inline-flex items-center gap-2">
                      <GlyphTile glyph={glyph} className="size-5 shrink-0" />
                      <span>{glyph.name}</span>
                    </span>
                  ),
                }))}
              />
            )}
          </QueryState>
        </div>
      </ListInspector>
    </FormSection>
  )
}
