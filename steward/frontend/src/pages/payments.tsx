import {
  ArrowSquareOutIcon,
  CalendarXIcon,
  CheckCircleIcon,
  ClockCountdownIcon,
  ProhibitIcon,
  SwapIcon,
} from "@/components/ui/icons"
import type { Icon } from "@/components/ui/icons"
import { TERM_ICON } from "@/components/steward/term-icons"
import { useId, useState } from "react"
import { Link } from "@tanstack/react-router"
import { toast } from "sonner"
import { cn } from "@/lib/utils"

import type { Payment, PaymentSummary } from "@/lib/api"
import { count, date, euros, time, NO_VALUE } from "@/lib/format"
import { choice, t } from "@/lib/texts"
import { listSearch, useListState, type ListSearch } from "@/lib/list-state"
import { useNow } from "@/lib/use-now"
import { useCancelPayment, usePaymentsPage, useSettle } from "@/lib/queries"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { Entity, type EntityPerson } from "@/components/steward/entity"
import { DataTable, type Column, type Sort } from "@/components/steward/data-table"
import { FilterBar, SearchField } from "@/components/steward/filter-bar"
import { PageHead } from "@/components/steward/page-head"
import { Panel } from "@/components/steward/panel"
import { Segmented, type SegmentedOption } from "@/components/steward/segmented"
import { Stat } from "@/components/steward/stat"
import { Hint, Status, StatusBadge, Tip } from "@/components/steward/status"
import { Empty, QueryState, Skeleton, SkeletonText } from "@/components/steward/query-state"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
import { Button } from "@/components/ui/button"
import { TabsContent } from "@/components/ui/tabs"
import { PageTabList, PageTabs, useRouteField, useRouteTab } from "@/components/steward/page-tabs"
import { PaymentSettings } from "@/components/steward/settings-topics/payments"
import { CurrencyInput } from "@/components/steward/settings-kit/fields"
import { fieldId } from "@/lib/setting-groups"
import { homeSearch } from "@/lib/setting-home"

const PAYMENTS_PAGE_SIZE = 50

const STATUS_CHIPS: readonly Payment["status"][] = ["OPEN", "PAID", "EXPIRED", "CANCELLED", "SUPERSEDED"]

const STATUS_ICON: Record<Payment["status"], Icon> = {
  OPEN: ClockCountdownIcon,
  PAID: CheckCircleIcon,
  EXPIRED: CalendarXIcon,
  CANCELLED: ProhibitIcon,
  SUPERSEDED: SwapIcon,
}

function capitalize(word: string): string {
  return word.length > 0 ? word[0].toUpperCase() + word.slice(1) : word
}

type PaymentRow = Payment & Partial<Omit<PaymentSummary, keyof Payment>>

function personOf(payment: PaymentRow): EntityPerson | undefined {
  if (
    payment.discordUsername === undefined &&
    payment.discordDisplayName === undefined &&
    payment.discordAvatarUrl === undefined &&
    payment.minecraftUuid === undefined &&
    payment.mcName === undefined
  ) {
    return undefined
  }
  return {
    discordId: payment.discordId,
    discordUsername: payment.discordUsername,
    discordDisplayName: payment.discordDisplayName,
    discordAvatarUrl: payment.discordAvatarUrl,
    minecraftUuid: payment.minecraftUuid,
    mcName: payment.mcName,
  }
}

/**
 * Books the amount the operator received for this request.
 */
function SettleAction({ payment }: { payment: PaymentRow }) {
  const settle = useSettle()
  const { reference } = payment
  const baseCents = payment.amountCents - payment.donationCents
  const [receivedCents, setReceivedCents] = useState(baseCents)
  const [amountProblem, setAmountProblem] = useState<string | null>(null)
  const [note, setNote] = useState("")
  const amountId = useId()
  const problemId = useId()
  const valid = amountProblem === null && receivedCents > 0 && receivedCents <= 2147483647 && note.trim() !== ""
  return (
    <AskThenAct
      trigger={
        <Button type="button" variant="outline" size="sm" disabled={settle.isPending}>
          <TERM_ICON.settle aria-hidden />
          {t("steward.payments.settle")}
        </Button>
      }
      title={t("steward.payments.settle-ask")}
      description={t("steward.payments.settle-note", { reference })}
      action={t("steward.payments.settle")}
      disabled={!valid}
      onOpenChange={(open) => {
        if (open) {
          setReceivedCents(baseCents)
          setAmountProblem(null)
          setNote("")
        }
      }}
      act={() =>
        settle.mutateAsync({ reference, receivedCents, note: note.trim() }).then((result) => {
          if (result.outcome === "BOOKED") {
            toast.success(t("steward.payments.settled", { reference }), {
              description: t("steward.payments.settled-note", { days: result.days ?? 0, until: result.until ?? "" }),
            })
          } else if (result.outcome === "NOT_OPEN") {
            toast.warning(t("steward.payments.not-open", { reference }), {
              description: t("steward.payments.not-open-note", {
                was: result.was
                  ? t("steward.payments.state", { status: choice(result.was) })
                  : t("steward.payments.state", { status: choice("PAID") }),
              }),
            })
          } else {
            toast.warning(t("steward.payments.no-payment", { reference }), {
              description: t("steward.payments.nothing-booked"),
            })
          }
        })
      }
    >
      <dl className="grid grid-cols-[auto_1fr] items-center gap-x-4 gap-y-2 rounded-md border border-border bg-card px-3 py-2 text-sm">
        <dt className="text-xs text-muted-foreground">{t("steward.payments.person")}</dt>
        <dd className="min-w-0">
          <Entity id={payment.discordId} kind="discord" person={personOf(payment)} interactive={false} />
        </dd>
        <dt className="text-xs text-muted-foreground">{t("steward.payments.days")}</dt>
        <dd className="tnum">{t("steward.payments.settle-days", { days: payment.days })}</dd>
        <dt className="text-xs text-muted-foreground">{t("steward.payments.amount")}</dt>
        <dd className="tnum">
          {payment.donationCents > 0
            ? t("steward.payments.settle-amount-with-donation", {
                total: euros(payment.amountCents),
                donation: euros(payment.donationCents),
              })
            : euros(payment.amountCents)}
        </dd>
      </dl>
      <div className="flex flex-col gap-1.5">
        <Label htmlFor={amountId}>{t("steward.payments.received-amount")}</Label>
        <CurrencyInput
          id={amountId}
          value={receivedCents}
          unit={t("steward.settings-kit.unit-euros")}
          className="w-full"
          aria-invalid={amountProblem !== null || receivedCents <= 0 || undefined}
          aria-describedby={amountProblem ? problemId : undefined}
          onChange={setReceivedCents}
          onProblem={setAmountProblem}
        />
        {amountProblem ? (
          <p id={problemId} role="alert" className="text-xs text-destructive">
            {amountProblem}
          </p>
        ) : null}
      </div>
      <Label className="flex flex-col items-start gap-2">
        {t("steward.payments.settlement-note")}
        <Input required maxLength={500} value={note} onChange={(event) => setNote(event.target.value)} />
      </Label>
    </AskThenAct>
  )
}

function CancelPaymentAction({ reference }: { reference: string }) {
  const cancel = useCancelPayment()
  const label = t("steward.payments.cancel-request")
  return (
    <AskThenAct
      trigger={
        <Button type="button" variant="ghost" size="sm">
          <TERM_ICON.cancel aria-hidden />
          {label}
        </Button>
      }
      title={t("steward.payments.cancel-ask")}
      description={t("steward.payments.cancel-note", { reference })}
      action={label}
      cancel={t("steward.payments.keep-open")}
      destructive
      act={async () => {
        const { outcome } = await cancel.mutateAsync(reference)
        if (outcome === "CANCELLED") {
          toast.success(t("steward.payments.cancelled-request", { reference }))
        } else {
          toast.warning(
            outcome === "NOT_OPEN"
              ? t("steward.payments.not-open", { reference })
              : t("steward.payments.no-payment", { reference }),
          )
        }
      }}
    />
  )
}

/** The day, and the clock under it, so the column stays narrow. */
function Moment({ at }: { at?: string }) {
  if (!at) return <>{NO_VALUE}</>
  return (
    <time dateTime={at} className="flex flex-col py-1.5">
      <span>{date(at)}</span>
      <span className="text-xs">{time(at)}</span>
    </time>
  )
}

/** OPEN and past its `expires`, because the sweep has not run yet. */
function isOverdue(payment: Payment, now: number): boolean {
  return payment.status === "OPEN" && new Date(payment.expires).getTime() <= now
}

/** Payment requests as rows, with waiting ones while `payments` is undefined. */
export function PaymentsTable({
  payments,
  now,
  person = true,
  sort,
  onSortChange,
}: {
  payments: PaymentRow[] | undefined
  now: number
  person?: boolean
  sort?: Sort
  onSortChange?: (sort: Sort) => void
}) {
  const columns: Column<PaymentRow>[] = [
    {
      head: t("steward.payments.reference"),
      phone: { line: 1, side: "start" },
      className: "font-mono",
      render: (payment) =>
        person ? (
          <Tip content={t("steward.payments.created", { at: payment.created })}>{payment.reference}</Tip>
        ) : (
          <Link to="/payments" search={{ q: payment.reference }} className="underline-offset-4 hover:underline">
            {payment.reference}
          </Link>
        ),
    },
    ...(person
      ? [
          {
            head: t("steward.payments.person"),
            grow: true,
            phone: { line: 2, side: "wide" },
            waiting: (
              <div className="flex items-center gap-2">
                <Skeleton className="size-6 shrink-0 rounded-full" />
                <SkeletonText width="long" className="max-w-24" />
              </div>
            ),
            render: (payment) => (
              <Link
                to="/users/$id"
                params={{ id: payment.discordId }}
                className="inline-flex min-w-0 max-w-full underline-offset-4 hover:underline"
              >
                <Entity id={payment.discordId} kind="discord" person={personOf(payment)} interactive={false} />
              </Link>
            ),
          } satisfies Column<PaymentRow>,
        ]
      : []),
    {
      head: t("steward.payments.days"),
      sortKey: "days",
      end: true,
      phone: { line: person ? 3 : 2, side: "end", labelled: true },
      className: "tnum",
      render: (payment) => payment.days,
    },
    {
      head: t("steward.payments.amount"),
      sortKey: "amount",
      end: true,
      phone: { line: 1, side: "end" },
      className: "tnum",
      render: (payment) =>
        payment.status === "PAID" ? (
          payment.matchedCents == null ? (
            NO_VALUE
          ) : (
            euros(payment.matchedCents)
          )
        ) : (
          <div className={cn("flex flex-col items-end", payment.donationCents > 0 && "py-1.5")}>
            <span>{euros(payment.amountCents)}</span>
            {payment.donationCents > 0 ? (
              <Tip content={t("steward.payments.donation")} className="text-xs text-muted-foreground">
                +{euros(payment.donationCents)}
              </Tip>
            ) : null}
          </div>
        ),
    },
    {
      head: t("steward.payments.status"),
      phone: { line: person ? 3 : 2, side: "start" },
      waiting: <Skeleton className="h-5 w-20 rounded-full" />,
      render: (payment) => {
        if (isOverdue(payment, now)) {
          return <StatusBadge tone="warn">{t("steward.payments.overdue")}</StatusBadge>
        }
        return <Status domain="payment" value={payment.status} />
      },
    },
    {
      head: t("steward.payments.deadline"),
      sortKey: "deadline",
      phone: { line: person ? 4 : 3, side: "start", labelled: true },
      className: "text-muted-foreground tnum",
      render: (payment) => <Moment at={payment.expires} />,
    },
    {
      head: t("steward.payments.paid"),
      sortKey: "paid",
      phone: { line: person ? 4 : 3, side: "end", labelled: true },
      className: "text-muted-foreground tnum",
      render: (payment) => <Moment at={payment.settled} />,
    },
    {
      head: "",
      phone: (payment) =>
        payment.shareUrl || payment.status === "OPEN" ? { line: person ? 5 : 4, side: "wide" } : null,
      className: "@rows:min-w-80",
      render: (payment) => (
        <div className="flex items-center justify-end gap-2">
          {payment.shareUrl ? (
            <Hint tip={t("steward.payments.tab")}>
              <Button asChild variant="ghost" size="icon-sm">
                <a href={payment.shareUrl} target="_blank" rel="noreferrer" aria-label={t("steward.payments.tab")}>
                  <ArrowSquareOutIcon aria-hidden />
                </a>
              </Button>
            </Hint>
          ) : payment.status !== "OPEN" ? (
            <Hint tip={t("steward.payments.no-tab")}>
              <span className="text-xs text-muted-foreground">{NO_VALUE}</span>
            </Hint>
          ) : null}
          {payment.status === "OPEN" ? (
            <>
              <SettleAction payment={payment} />
              <CancelPaymentAction reference={payment.reference} />
            </>
          ) : null}
        </div>
      ),
    },
  ]
  return (
    <DataTable
      columns={columns}
      rows={payments}
      rowKey={(payment) => payment.id}
      sort={sort}
      onSortChange={onSortChange}
    />
  )
}

type StatusChip = "" | "OVERDUE" | Payment["status"]

const STATUS_CHOICES: readonly StatusChip[] = ["OVERDUE", ...STATUS_CHIPS]

const BY_DEADLINE: Sort = { key: "deadline", descending: true }

/**
 * Payment requests with full-table SQL totals, server-side status and search filters, and cursor pagination.
 */
export function PaymentsPage() {
  const field = useRouteField()
  const [tab, setTab] = useRouteTab(PAYMENTS_TABS, { fallback: "requests", legacyHashes: LEGACY_SETTINGS_HASHES })
  return (
    <PageTabs value={tab} onValueChange={setTab} className="gap-6">
      <PageHead
        title={t("steward.payments.title")}
        tabs={
          <PageTabList
            tabs={[
              { value: "requests", label: t("steward.payments.requests") },
              { value: "settings", label: t("steward.payments.prices-and-bunq") },
            ]}
          />
        }
      />
      <TabsContent value="requests">
        <PaymentRequests />
      </TabsContent>
      <TabsContent value="settings">
        <PaymentSettings title={t("steward.payments.prices-and-bunq")} focus={field} embedded hideHeader />
      </TabsContent>
    </PageTabs>
  )
}

type PaymentsTab = "requests" | "settings"

const PAYMENTS_TABS: readonly PaymentsTab[] = ["requests", "settings"]

const BUNQ_POLLING = { tab: "settings", field: fieldId("steward/steward", "bunq.poll-interval-seconds") } as const

const LEGACY_SETTINGS_HASHES: Readonly<Record<string, PaymentsTab | typeof BUNQ_POLLING>> = {
  "prices-and-bunq": "settings",
  "payment-settings": "settings",
  prices: "settings",
  bunq: BUNQ_POLLING,
  "bunq-polling": BUNQ_POLLING,
}

/** The requests list's one filter in the URL: a status or `OVERDUE`. */
const PAYMENT_FILTERS = ["status"] as const

/** What `/payments` keeps in its URL: the open tab, the list search/filter/sort/page and the setting a link leads to. */
export function paymentsSearch(
  search: Record<string, unknown>,
): { tab?: "settings"; field?: string } & ListSearch<(typeof PAYMENT_FILTERS)[number]> {
  return { ...listSearch(search, PAYMENT_FILTERS), ...homeSearch(search, "settings") }
}

function PaymentRequests() {
  const list = useListState({ filters: PAYMENT_FILTERS, sort: BY_DEADLINE })
  const now = useNow()
  const { pageIndex, sort } = list
  const chip = STATUS_CHOICES.find((value) => value === list.filter("status")) ?? ""
  const status = chip !== "" && chip !== "OVERDUE" ? chip : undefined
  const overdue = chip === "OVERDUE"

  const payments = usePaymentsPage({
    q: list.settled,
    status,
    overdue,
    sort: sort.key,
    dir: sort.descending ? "desc" : "asc",
    after: list.after,
    limit: PAYMENTS_PAGE_SIZE,
  })

  const statusOptions: SegmentedOption<StatusChip>[] = [
    { value: "", label: t("steward.payments.all"), compactLabel: t("steward.payments.all-statuses") },
    {
      value: "OVERDUE",
      label: (
        <>
          <TERM_ICON.warning aria-hidden className="size-3.5" />
          {t("steward.payments.only-overdue")}
        </>
      ),
    },
    ...STATUS_CHIPS.map((value) => {
      const StatusIcon = STATUS_ICON[value]
      return {
        value,
        label: (
          <>
            <StatusIcon aria-hidden className="size-3.5" />
            {capitalize(t("steward.payments.state", { status: choice(value) }))}
          </>
        ),
      }
    }),
  ]

  return (
    <div id="requests" className="flex flex-col gap-6">
      <QueryState
        query={payments}
        empty={{ title: t("steward.payments.no-request") }}
        isEmpty={(page) =>
          !list.narrowed &&
          page.items.length === 0 &&
          page.totals.openCount === 0 &&
          page.totals.paidCount === 0 &&
          page.totals.requestedCents === 0
        }
      >
        {(page) => {
          const waiting = page === undefined
          const totals = page?.totals
          const paged = pageIndex > 0 || page?.next !== undefined
          const from = pageIndex * PAYMENTS_PAGE_SIZE + 1
          const to = pageIndex * PAYMENTS_PAGE_SIZE + (page?.items.length ?? 0)

          return (
            <>
              <div className="flex flex-wrap items-start gap-x-8 gap-y-4">
                <Stat
                  label={t("steward.payments.open")}
                  value={waiting ? undefined : count(totals!.openCount)}
                  hint={
                    waiting ? undefined : totals!.overdueCount > 0 ? (
                      <StatusBadge tone="warn">
                        {t("steward.payments.past-deadline", { count: totals!.overdueCount })}
                      </StatusBadge>
                    ) : (
                      t("steward.payments.past-deadline", { count: totals!.overdueCount })
                    )
                  }
                />
                <Stat label={t("steward.payments.paid")} value={waiting ? undefined : count(totals!.paidCount)} />
                <Stat
                  label={t("steward.payments.requested")}
                  value={waiting ? undefined : euros(totals!.paidCents)}
                  hint={
                    !waiting && totals!.donationCents > 0
                      ? t("steward.payments.donation-total", { amount: euros(totals!.donationCents) })
                      : undefined
                  }
                />
              </div>

              <Panel title={t("steward.payments.requests")}>
                <div className="flex flex-col gap-3">
                  <FilterBar>
                    <SearchField
                      value={list.q}
                      onValueChange={list.setQ}
                      label={t("steward.payments.filter")}
                      placeholder={t("steward.payments.search-hint")}
                    />
                    <Segmented
                      value={chip}
                      options={statusOptions}
                      onChange={(next) => list.setFilter("status", next)}
                      ariaLabel={t("steward.payments.status")}
                    />
                  </FilterBar>

                  {!waiting && page.items.length === 0 ? (
                    <Empty title={t("steward.payments.no-match")} />
                  ) : (
                    <PaymentsTable
                      payments={waiting ? undefined : page.items}
                      now={now}
                      sort={sort}
                      onSortChange={list.setSort}
                    />
                  )}

                  {!waiting && (page.items.length > 0 || pageIndex > 0) ? (
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <p className="text-xs text-muted-foreground tnum">
                        {paged && page.items.length > 0
                          ? t("steward.payments.range", { from, to, total: page.total })
                          : t("steward.payments.count", { count: page.total })}
                      </p>
                      {paged ? (
                        <div className="flex items-center gap-2">
                          <Button
                            type="button"
                            variant="outline"
                            size="sm"
                            disabled={pageIndex === 0}
                            onClick={list.previousPage}
                          >
                            {t("steward.people.previous")}
                          </Button>
                          <Button
                            type="button"
                            variant="outline"
                            size="sm"
                            disabled={payments.isPlaceholderData || page.next === undefined}
                            onClick={() => {
                              if (page.next) list.nextPage(page.next)
                            }}
                          >
                            {t("steward.people.next")}
                          </Button>
                        </div>
                      ) : null}
                    </div>
                  ) : null}
                </div>
              </Panel>
            </>
          )
        }}
      </QueryState>
    </div>
  )
}
