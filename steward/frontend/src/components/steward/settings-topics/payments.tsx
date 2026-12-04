import { PlusIcon } from "@/components/ui/icons"

import { FormSection } from "@/components/steward/form-section"
import { CurrencyInput, CurrencySetting, NumberBox, NumberSetting } from "@/components/steward/settings-kit/fields"
import { ListEditor } from "@/components/steward/settings-kit/list-editor"
import { SettingsWorkspace } from "@/components/steward/settings-kit/workspace"
import type { TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { Button } from "@/components/ui/button"
import { fieldId } from "@/lib/setting-groups"
import type { SettingValues } from "@/lib/settings.gen"
import { type SettingGroupState, useSettingGroup } from "@/lib/use-setting-group"
import { t } from "@/lib/texts"

const BUNQ_PATHS = ["bunq.poll-interval-seconds", "bunq.recent-payment-count"] as const

/** Access price tiers, the donation threshold and how Steward reads bunq, on the Payments page. */
export function PaymentSettings({ title, focus, embedded, hideHeader = false }: TopicViewProps) {
  const prices = useSettingGroup("network/prices")
  const steward = useSettingGroup("steward/steward", { paths: BUNQ_PATHS })
  return (
    <SettingsWorkspace
      title={title}
      groups={[prices, steward]}
      focus={focus}
      embedded={embedded}
      hideHeader={hideHeader}
    >
      <PricesFields prices={prices} />
      <FormSection title={t("steward.settings-kit.bunq-polling")} columns={2}>
        <NumberSetting
          group={steward}
          path="bunq.poll-interval-seconds"
          unit={t("steward.settings-kit.unit-seconds")}
        />
        <NumberSetting group={steward} path="bunq.recent-payment-count" />
      </FormSection>
    </SettingsWorkspace>
  )
}

type Tier = SettingValues["network/prices"]["tiers"][number]

/** Orders tiers by duration, the order buyers read them in. */
function byDays(tiers: Tier[]): Tier[] {
  return tiers.toSorted((one, other) => one.days - other.days)
}

/** A new tier after the longest one, so it never repeats a duration and sorts last. */
function nextTier(tiers: Tier[]): Tier {
  const last = byDays(tiers).at(-1)
  return last === undefined
    ? { days: 30, "price-cents": 500 }
    : { days: last.days + 30, "price-cents": last["price-cents"] }
}

function PricesFields({ prices }: { prices: SettingGroupState<"network/prices"> }) {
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
            onClick={() => prices.write("tiers", [...tiers, nextTier(tiers)])}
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
                track: "var(--spacing-field-xs)",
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
                      onBlur={() => {
                        const sorted = byDays(prices.get("tiers"))
                        if (sorted.some((tier, at) => tier !== prices.get("tiers")[at])) prices.write("tiers", sorted)
                      }}
                    />
                  )
                },
              },
              {
                key: "price-cents",
                header: prices.node("tiers.price-cents").label,
                track: "var(--spacing-field-sm)",
                render: (row, idx) => {
                  const path = `tiers.${idx}.price-cents`
                  return (
                    <CurrencyInput
                      id={fieldId(prices.id, path)}
                      value={row["price-cents"]}
                      unit={euroUnit}
                      disabled={disabled}
                      aria-label={prices.node("tiers.price-cents").label}
                      aria-invalid={prices.errorAt(path) !== undefined}
                      onChange={(cents) => prices.write(path, cents)}
                      onProblem={(problem) => prices.unread(path, problem)}
                    />
                  )
                },
              },
            ]}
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
        <CurrencySetting group={prices} path="donation-cents" width="md" />
      </FormSection>
    </>
  )
}
