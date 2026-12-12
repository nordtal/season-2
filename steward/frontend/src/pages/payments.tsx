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
import { count, date, dateTime, euros, time, NO_VALUE } from "@/lib/format"
import { choice, t } from "@/lib/texts"
import { listSearch, useCursorRecovery, useListState, type ListSearch } from "@/lib/list-state"
import { useNow } from "@/lib/use-now"
import { useCancelPayment, usePaymentsPage, useSettle } from "@/lib/queries"
import { PAGE_WIDTH } from "@/app/frames"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { Entity, type EntityPerson } from "@/components/steward/entity"
import { DataTable, type Column, type Sort } from "@/components/steward/data-table"
import { FilterBar, FilterChoice, FilterMenu, SearchField } from "@/components/steward/filter-bar"
import { PageHead } from "@/components/steward/page-head"
import { Panel } from "@/components/steward/panel"
import { ListPagination, ListPosition } from "@/components/steward/list-pagination"
import { useListReturn } from "@/lib/list-return"
import { SummaryCard } from "@/components/steward/stat"
import { Hint, Status, StatusBadge, Tip } from "@/components/steward/status"
import { QueryState, Skeleton, SkeletonText } from "@/components/steward/query-state"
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
        <Button type="button" variant="outline" size="xs" disabled={settle.isPending}>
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
      <dl className="grid grid-cols-[auto_1fr] items-center gap-x-4 gap-y-2 rounded-md border border-border bg-card px-3 py-2 text-body">
        <dt className="text-caption text-muted-foreground">{t("steward.payments.person")}</dt>
        <dd className="min-w-0">
          <Entity id={payment.discordId} kind="discord" person={personOf(payment)} interactive={false} />
        </dd>
        <dt className="text-caption text-muted-foreground">{t("steward.payments.days")}</dt>
        <dd className="tnum">{t("steward.payments.settle-days", { days: payment.days })}</dd>
        <dt className="text-caption text-muted-foreground">{t("steward.payments.amount")}</dt>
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
          <p id={problemId} role="alert" className="text-caption text-destructive-text">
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
        <Button type="button" variant="ghost" size="xs">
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

/** The day, and the clock under it in table mode, or a single line in card mode. */
function Moment({ at }: { at?: string }) {
  if (!at) return <>{NO_VALUE}</>
  return (
    <time dateTime={at} className="inline-block">
      <span className="@rows:hidden">{dateTime(at)}</span>
      <span className="hidden @rows:flex @rows:flex-col @rows:py-1.5">
        <span>{date(at)}</span>
        <span className="text-caption">{time(at)}</span>
      </span>
    </time>
  )
}

/** OPEN and past its `expires`, because the sweep has not run yet. */
function isOverdue(payment: Payment, now: number): boolean {
  return payment.status === "OPEN" && new Date(payment.expires).getTime() <= now
}

function current(payment: Payment, now: number): boolean {
  return payment.status === "OPEN" && !isOverdue(payment, now)
}

export function PersonPayments({ payments = [], now }: { payments?: PaymentRow[]; now: number }) {
  const active = payments.filter(
    (payment) => payment.status !== "PAID" && (current(payment, now) || cancellationPending(payment)),
  )
  const paid = payments.filter((payment) => payment.status === "PAID")
  const history = payments.filter(
    (payment) => payment.status !== "PAID" && !current(payment, now) && !cancellationPending(payment),
  )
  return (
    <div className="flex flex-col gap-6">
      {active.length > 0 ? (
        <Panel title={t("steward.payments.requests")}>
          <PaymentsTable payments={active} now={now} person={false} />
        </Panel>
      ) : null}
      {paid.length > 0 ? (
        <Panel title={t("steward.payments.received")}>
          <PaymentsTable payments={paid} now={now} person={false} />
        </Panel>
      ) : null}
      {history.length > 0 ? (
        <details className="flex flex-col gap-3">
          <summary className="cursor-pointer text-body font-medium">{t("steward.payments.history")}</summary>
          <PaymentsTable payments={history} now={now} person={false} />
        </details>
      ) : null}
    </div>
  )
}

function cancellationPending(payment: PaymentRow): boolean {
  return payment.cancellationPending === true
}

/** Payment requests as rows, with waiting ones while `payments` is undefined. */
export function PaymentsTable({
  payments,
  now,
  person = true,
  sort,
  onSortChange,
  returning,
}: {
  payments: PaymentRow[] | undefined
  now: number
  person?: boolean
  sort?: Sort
  onSortChange?: (sort: Sort) => void
  returning?: ReturnType<typeof useListReturn>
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
            className: "@rows:max-w-36 xl:max-w-48",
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
                search={returning ? { tab: "payments" } : undefined}
                state={returning?.state}
                data-list-row={payment.reference}
                onClick={(event) => returning?.onLink(payment.reference, event)}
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
      headClassName: "max-2xl:px-2",
      className: "tnum @rows:max-2xl:px-2",
      render: (payment) => payment.days,
    },
    {
      head: t("steward.payments.amount"),
      sortKey: "amount",
      end: true,
      phone: { line: 1, side: "end" },
      headClassName: "max-2xl:px-2",
      className: "tnum @rows:max-2xl:px-2",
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
              <Tip content={t("steward.payments.donation")} className="text-caption text-muted-foreground">
                +{euros(payment.donationCents)}
              </Tip>
            ) : null}
          </div>
        ),
    },
    {
      head: t("steward.payments.status"),
      phone: { line: person ? 3 : 2, side: "start" },
      headClassName: "max-2xl:px-2",
      className: "@rows:max-2xl:px-2",
      waiting: <Skeleton className="h-5 w-20 rounded-full" />,
      render: (payment) => {
        const status = isOverdue(payment, now) ? (
          <StatusBadge tone="warn">{t("steward.payments.overdue")}</StatusBadge>
        ) : (
          <Status domain="payment" value={payment.status} />
        )
        if (!cancellationPending(payment)) return status
        return (
          <div className="flex flex-wrap gap-2">
            {status}
            <StatusBadge tone="warn">{t("steward.payments.cancellation-pending")}</StatusBadge>
          </div>
        )
      },
    },
    {
      head: t("steward.payments.deadline"),
      sortKey: "deadline",
      phone: { line: person ? 4 : 3, side: "start", labelled: true },
      headClassName: "max-2xl:px-2",
      className: "text-caption whitespace-nowrap text-muted-foreground tnum @rows:max-2xl:px-2",
      render: (payment) => <Moment at={payment.expires} />,
    },
    {
      head: t("steward.payments.paid"),
      sortKey: "paid",
      phone: (payment) => (payment.settled ? { line: person ? 4 : 3, side: "end", labelled: true } : null),
      headClassName: "max-xl:hidden",
      className: "@rows:max-xl:hidden text-caption whitespace-nowrap text-muted-foreground tnum",
      render: (payment) => <Moment at={payment.settled} />,
    },
    {
      head: "",
      phone: (payment) => (payment.status === "OPEN" ? { line: person ? 5 : 4, side: "wide" } : null),
      className: "@rows:min-w-52 whitespace-nowrap",
      render: (payment) => (
        <div className="flex items-center justify-end gap-1">
          {current(payment, now) && payment.shareUrl ? (
            <Hint tip={t("steward.payments.tab")}>
              <Button asChild variant="ghost" size="icon-xs">
                <a href={payment.shareUrl} target="_blank" rel="noreferrer" aria-label={t("steward.payments.tab")}>
                  <ArrowSquareOutIcon aria-hidden />
                </a>
              </Button>
            </Hint>
          ) : payment.status !== "OPEN" ? (
            <Hint tip={t("steward.payments.no-tab")}>
              <span className="text-caption text-muted-foreground">{NO_VALUE}</span>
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
    <PageTabs value={tab} onValueChange={setTab} className="gap-4">
      <PageHead
        title={t("steward.payments.title")}
        tabs={
          <PageTabList
            tabs={[
              { value: "requests", label: t("steward.payments.requests") },
              { value: "paid", label: t("steward.payments.received") },
              { value: "history", label: t("steward.payments.history") },
              { value: "settings", label: t("steward.payments.prices-and-bunq") },
            ]}
          />
        }
      />
      <TabsContent value="requests">
        <PaymentRequests view="active" />
      </TabsContent>
      <TabsContent value="paid">
        <PaymentRequests view="paid" />
      </TabsContent>
      <TabsContent value="history">
        <PaymentRequests view="history" />
      </TabsContent>
      <TabsContent value="settings" className={PAGE_WIDTH.reading}>
        <PaymentSettings title={t("steward.payments.prices-and-bunq")} focus={field} embedded hideHeader />
      </TabsContent>
    </PageTabs>
  )
}

type PaymentsTab = "requests" | "paid" | "history" | "settings"

const PAYMENTS_TABS: readonly PaymentsTab[] = ["requests", "paid", "history", "settings"]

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
): { tab?: "paid" | "history" | "settings"; field?: string } & ListSearch<(typeof PAYMENT_FILTERS)[number]> {
  const listing = listSearch(search, PAYMENT_FILTERS)
  if (search.tab === "paid" || search.tab === "history") return { ...listing, tab: search.tab }
  return { ...listing, ...homeSearch(search, "settings") }
}

function PaymentRequests({ view }: { view: "active" | "paid" | "history" }) {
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
    view,
    sort: sort.key,
    dir: sort.descending ? "desc" : "asc",
    after: list.after,
    limit: PAYMENTS_PAGE_SIZE,
  })

  const { recovering, recovered } = useCursorRecovery(list, payments)
  const returning = useListReturn(!recovering && !payments.isFetching && !payments.isPlaceholderData)
  const totals = payments.data?.totals
  const unavailable = payments.isError && !totals ? NO_VALUE : undefined
  const visibleStatuses = view === "active" ? STATUS_CHIPS.slice(0, 1) : STATUS_CHIPS.slice(2)
  const title = view === "paid" ? "received" : view === "history" ? "history" : "requests"
  const statusOptions = [
    ...(view === "history"
      ? [{ value: "OVERDUE", label: t("steward.payments.only-overdue"), icon: TERM_ICON.warning }]
      : []),
    ...visibleStatuses.map((value) => ({
      value,
      label: capitalize(t("steward.payments.state", { status: choice(value) })),
      icon: STATUS_ICON[value],
    })),
  ]

  return (
    <div id={view === "active" ? "requests" : "history"} className="flex flex-col gap-6">
      <Panel title={t("steward.payments.all-requests")}>
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 sm:gap-4 lg:grid-cols-3">
          <SummaryCard
            label={t("steward.payments.open")}
            value={totals ? count(totals.openCount + totals.overdueCount) : unavailable}
            detail={
              !totals
                ? undefined
                : totals.overdueCount === 0
                  ? t("steward.payments.past-deadline", { count: 0 })
                  : undefined
            }
            curve={
              totals && totals.overdueCount > 0 ? (
                <StatusBadge tone="warn">
                  {t("steward.payments.past-deadline", { count: totals.overdueCount })}
                </StatusBadge>
              ) : null
            }
          />
          <SummaryCard
            label={t("steward.payments.paid")}
            value={totals ? count(totals.paidCount) : unavailable}
            curve={null}
          />
          <SummaryCard
            label={t("steward.payments.requested")}
            value={totals ? euros(totals.paidCents) : unavailable}
            detail={
              totals && totals.donationCents > 0
                ? t("steward.payments.donation-total", { amount: euros(totals.donationCents) })
                : totals && totals.paidCount > 0 && totals.paidCents === 0
                  ? t("steward.payments.no-matched-amount")
                  : undefined
            }
            curve={null}
          />
        </div>
      </Panel>

      <Panel title={t(`steward.payments.${title}`)}>
        <div ref={returning.root} tabIndex={-1} className="flex flex-col gap-3">
          <FilterBar>
            <SearchField
              value={list.q}
              onValueChange={list.setQ}
              label={t("steward.payments.filter")}
              placeholder={t("steward.payments.search-hint")}
            />
            {view !== "paid" ? (
              <FilterMenu active={list.active} onClear={list.clearFilters}>
                <FilterChoice
                  value={chip}
                  options={statusOptions}
                  onValueChange={(next) => list.setFilter("status", next)}
                  label={t("steward.payments.status")}
                />
              </FilterMenu>
            ) : null}
          </FilterBar>
          <ListPosition recovered={recovered} />
          {recovering ? null : (
            <QueryState
              query={payments}
              empty={{ title: t(list.narrowed ? "steward.payments.no-match" : "steward.payments.no-request") }}
              isEmpty={(page) => page.items.length === 0}
            >
              {(page) => {
                const paged = pageIndex > 0 || page?.next !== undefined
                const from = pageIndex * PAYMENTS_PAGE_SIZE + 1
                const to = from + (page?.items.length ?? 0) - 1
                return (
                  <>
                    <PaymentsTable
                      payments={page?.items}
                      now={now}
                      sort={sort}
                      onSortChange={list.setSort}
                      returning={returning}
                    />
                    {page ? (
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <p className="text-caption text-muted-foreground tnum">
                          {paged
                            ? t("steward.payments.range", { from, to, total: page.total })
                            : t("steward.payments.count", { count: page.total })}
                        </p>
                        <ListPagination list={list} next={page.next} waiting={payments.isPlaceholderData} />
                      </div>
                    ) : null}
                  </>
                )
              }}
            </QueryState>
          )}
        </div>
      </Panel>
    </div>
  )
}
