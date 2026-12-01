import { PlusIcon } from "@/components/ui/icons"

import { FormSection } from "@/components/steward/form-section"
import { CurrencyInput, CurrencySetting, NumberBox } from "@/components/steward/settings-kit/fields"
import { ListEditor } from "@/components/steward/settings-kit/list-editor"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { Button } from "@/components/ui/button"
import { fieldId } from "@/lib/setting-groups"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

/** Access price tiers and donation threshold. */
export function PricesSettings({ title, focus }: TopicViewProps) {
  const prices = useSettingGroup("network/prices")
  return (
    <SettingsWorkspace title={title} groups={[prices]} focus={focus}>
      <PricesFields prices={prices} />
    </SettingsWorkspace>
  )
}

/** Reusable Prices fields shared between Network settings and the inline Payments panel. */
export function PricesFields({ prices }: { prices: SettingGroupState<"network/prices"> }) {
  const tiers = prices.get("tiers")
  const disabled = !prices.writable || prices.environmentOverridden("tiers")
  const tiersExplanation = prices.node("tiers").explanation
  const euroUnit = t("steward.settings-kit.unit-euros")
  return (
    <>
      <FormSection title={prices.node("tiers").label} columns={1}>
        <div className="flex flex-col gap-3">
          {tiersExplanation ? <p className="text-caption text-muted-foreground">{tiersExplanation}</p> : null}
          <Button
            type="button"
            variant="outline"
            size="sm"
            className="self-start"
            disabled={disabled}
            onClick={() => prices.write("tiers", [...tiers, { days: 30, "price-cents": 500 }])}
          >
            <PlusIcon aria-hidden />
            {t("steward.settings.add")}
          </Button>
          <ListEditor
            id={fieldId(prices.id, "tiers")}
            label={prices.node("tiers").label}
            rows={tiers}
            rowKey={(_, idx) => String(idx)}
            rowName={(row) => `${row.days} ${t("steward.settings-kit.unit-days")}`}
            disabled={disabled}
            empty={t("steward.settings-kit.prices-no-tiers")}
            columns={[
              {
                key: "days",
                header: prices.node("tiers.days").label,
                track: "minmax(6rem,1fr)",
                render: (row, idx) => {
                  const path = `tiers.${idx}.days`
                  return (
                    <NumberBox
                      id={fieldId(prices.id, path)}
                      value={row.days}
                      whole
                      disabled={disabled}
                      aria-invalid={prices.errorAt(path) !== undefined}
                      onChange={(value) => prices.write(path, value)}
                      onProblem={(problem) => prices.unread(path, problem)}
                    />
                  )
                },
              },
              {
                key: "price-cents",
                header: prices.node("tiers.price-cents").label,
                track: "minmax(7rem,1fr)",
                render: (row, idx) => {
                  const path = `tiers.${idx}.price-cents`
                  return (
                    <div className="relative">
                      <CurrencyInput
                        id={fieldId(prices.id, path)}
                        value={row["price-cents"]}
                        disabled={disabled}
                        aria-invalid={prices.errorAt(path) !== undefined}
                        className="pr-8"
                        onChange={(cents) => prices.write(path, cents)}
                        onProblem={(problem) => prices.unread(path, problem)}
                      />
                      <span
                        aria-hidden
                        className="pointer-events-none absolute inset-y-0 right-2.5 flex items-center text-caption text-muted-foreground"
                      >
                        {euroUnit}
                      </span>
                    </div>
                  )
                },
              },
            ]}
            onMove={(from, to) => prices.write("tiers", tiers.toSpliced(from, 1).toSpliced(to, 0, tiers[from]))}
            onRemove={(idx) =>
              prices.write(
                "tiers",
                tiers.filter((_, i) => i !== idx),
              )
            }
          />
        </div>
      </FormSection>
      <FormSection title={t("steward.settings-kit.prices-donations")} columns={2}>
        <CurrencySetting group={prices} path="donation-cents" />
      </FormSection>
    </>
  )
}
