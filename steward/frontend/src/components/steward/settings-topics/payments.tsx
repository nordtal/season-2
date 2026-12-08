import { PlusIcon } from "@/components/ui/icons"
import { useState } from "react"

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

/** The positions of `tiers` from the shortest duration to the longest, the order buyers read them in. */
function byDays(tiers: Tier[]): number[] {
  return tiers.map((_, at) => at).toSorted((one, other) => tiers[one].days - tiers[other].days)
}

/** A new tier after the longest one, so it never repeats a duration and sorts last. */
function nextTier(tiers: Tier[]): Tier {
  const longest = tiers[byDays(tiers).at(-1) ?? -1]
  return longest === undefined
    ? { days: 30, "price-cents": 500 }
    : { days: longest.days + 30, "price-cents": longest["price-cents"] }
}

function PricesFields({ prices }: { prices: SettingGroupState<"network/prices"> }) {
  const tiers = prices.get("tiers")
  const disabled = !prices.writable || prices.environmentOverridden("tiers")
  const tiersExplanation = prices.node("tiers").explanation
  const euroUnit = t("steward.settings-kit.unit-euros")
  // Readers sort tiers themselves. The order holds while focus is in the table so no row moves from under an edit.
  const [held, setHeld] = useState<number[] | null>(null)
  const order = held !== null && held.length === tiers.length ? held : byDays(tiers)
  const rows = order.map((at) => ({ tier: tiers[at], at }))
  return (
    <>
      <FormSection title={prices.node("tiers").label} columns={1}>
        <div className="flex flex-col gap-3">
          {tiersExplanation ? <p className="text-caption text-muted-foreground">{tiersExplanation}</p> : null}
          <Button
            type="button"
            variant="outline"
            className="self-start"
            disabled={disabled}
            onClick={() => {
              // Browsers fire no blur for a focused row that is removed, so a hold from the table can outlive it.
              setHeld(null)
              prices.write("tiers", [...tiers, nextTier(tiers)])
            }}
          >
            <PlusIcon aria-hidden />
            {t("steward.settings.add")}
          </Button>
          <div
            className="contents"
            onFocus={() => setHeld((before) => before ?? byDays(tiers))}
            onBlur={(event) => {
              if (!(event.relatedTarget instanceof Node && event.currentTarget.contains(event.relatedTarget))) {
                setHeld(null)
              }
            }}
          >
            <ListEditor
              id={fieldId(prices.id, "tiers")}
              label={prices.node("tiers").label}
              rows={rows}
              rowKey={(row) => String(row.at)}
              rowName={(row) => `${row.tier.days} ${t("steward.settings-kit.unit-days", { count: row.tier.days })}`}
              disabled={disabled}
              empty={t("steward.settings-kit.prices-no-tiers")}
              columns={[
                {
                  key: "days",
                  header: prices.node("tiers.days").label,
                  track: "var(--spacing-field-sm)",
                  render: ({ tier, at }) => {
                    const path = `tiers.${at}.days`
                    return (
                      <NumberBox
                        id={fieldId(prices.id, path)}
                        value={tier.days}
                        whole
                        unit={t("steward.settings-kit.unit-days", { count: tier.days })}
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
                  track: "var(--spacing-field-sm)",
                  render: ({ tier, at }) => {
                    const path = `tiers.${at}.price-cents`
                    return (
                      <CurrencyInput
                        id={fieldId(prices.id, path)}
                        value={tier["price-cents"]}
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
              onRemove={(index) => {
                const removed = order[index]
                setHeld(
                  (before) => before?.filter((at) => at !== removed).map((at) => (at > removed ? at - 1 : at)) ?? null,
                )
                prices.write(
                  "tiers",
                  tiers.filter((_, at) => at !== removed),
                )
              }}
            />
          </div>
        </div>
      </FormSection>
      <FormSection title={t("steward.settings-kit.prices-donations")} columns={2}>
        <CurrencySetting group={prices} path="donation-cents" width="sm" />
      </FormSection>
    </>
  )
}
