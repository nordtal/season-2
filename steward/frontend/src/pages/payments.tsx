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
import { useState } from "react"
import { toast } from "sonner"

import type { Payment, PaymentSummary } from "@/lib/api"
import { count, date, euros, time, NO_VALUE } from "@/lib/format"
import { choice, t } from "@/lib/texts"
import { useDebounced } from "@/lib/use-debounced"
import { useNow } from "@/lib/use-now"
import { usePaymentsPage, useSettle } from "@/lib/queries"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { Entity, type EntityPerson } from "@/components/steward/entity"
import { DataTable, type Column } from "@/components/steward/data-table"
import { FilterBar, SearchField } from "@/components/steward/filter-bar"
import { PageHead } from "@/components/steward/page-head"
import { Panel } from "@/components/steward/panel"
import { Stat } from "@/components/steward/stat"
import { StatusBadge, Tip, type Tone } from "@/components/steward/status"
import { Empty, QueryState, Skeleton, SkeletonText } from "@/components/steward/query-state"
import { Button } from "@/components/ui/button"

const PAYMENTS_PAGE_SIZE = 50
const SEARCH_DELAY_MS = 150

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
 * Settles the one OPEN request of this row by hand. The bot books it as if bunq had reported it.
 */
function SettleAction({ reference }: { reference: string }) {
  const settle = useSettle()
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
      act={() =>
        settle.mutateAsync(reference).then((result) => {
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
    />
  )
}

/** The day, and the clock under it, so the column stays narrow. */
function Moment({ at }: { at?: string }) {
  if (!at) return <>{NO_VALUE}</>
  return (
    <time dateTime={at} className="flex flex-col">
      <span>{date(at)}</span>
      <span className="text-xs">{time(at)}</span>
    </time>
  )
}

const PAYMENT_TONES: Record<string, Tone> = { PAID: "ok" }

/** OPEN and past its `expires`, because the sweep has not run yet. */
function isOverdue(payment: Payment, now: number): boolean {
  return payment.status === "OPEN" && new Date(payment.expires).getTime() <= now
}

/** Payment requests as rows, with waiting ones while `payments` is undefined. */
export function PaymentsTable({
  payments,
  now,
  person = true,
}: {
  payments: PaymentRow[] | undefined
  now: number
  person?: boolean
}) {
  const columns: Column<PaymentRow>[] = [
    {
      head: t("steward.payments.reference"),
      phone: { line: 1, side: "start" },
      className: "font-mono",
      render: (payment) => (
        <Tip content={t("steward.payments.created", { at: payment.created })}>{payment.reference}</Tip>
      ),
    },
    ...(person
      ? [
          {
            head: t("steward.payments.person"),
            grow: true,
            phone: { line: 2, side: "start" },
            waiting: (
              <div className="flex items-center gap-2">
                <Skeleton className="size-6 shrink-0 rounded-full" />
                <SkeletonText width="long" className="max-w-24" />
              </div>
            ),
            render: (payment) => <Entity id={payment.discordId} kind="discord" person={personOf(payment)} />,
          } satisfies Column<PaymentRow>,
        ]
      : []),
    {
      head: t("steward.payments.days"),
      end: true,
      phone: { line: 2, side: "end", labelled: true },
      className: "tnum",
      render: (payment) => payment.days,
    },
    {
      head: t("steward.payments.amount"),
      end: true,
      phone: { line: 1, side: "end" },
      className: "tnum",
      render: (payment) => (
        <div className="flex flex-col items-end">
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
      phone: { line: 3, side: "start" },
      waiting: <Skeleton className="h-5 w-20 rounded-full" />,
      render: (payment) => {
        const late = isOverdue(payment, now)
        return (
          <div className="flex flex-wrap items-center gap-1">
            <StatusBadge tone={late ? "warn" : (PAYMENT_TONES[payment.status] ?? "idle")}>
              {t("steward.payments.state", { status: choice(payment.status) })}
            </StatusBadge>
            {late ? <StatusBadge tone="warn">{t("steward.payments.overdue")}</StatusBadge> : null}
          </div>
        )
      },
    },
    {
      head: t("steward.payments.deadline"),
      phone: { line: 4, side: "start", labelled: true },
      className: "text-muted-foreground tnum",
      render: (payment) => <Moment at={payment.expires} />,
    },
    {
      head: t("steward.payments.paid"),
      phone: { line: 4, side: "end", labelled: true },
      className: "text-muted-foreground tnum",
      render: (payment) => <Moment at={payment.settled} />,
    },
    {
      head: "",
      phone: { line: 3, side: "end" },
      render: (payment) => (
        <div className="flex items-center justify-end gap-1">
          {payment.shareUrl ? (
            <Button asChild variant="ghost" size="sm">
              <a href={payment.shareUrl} target="_blank" rel="noreferrer">
                <ArrowSquareOutIcon aria-hidden />
                {t("steward.payments.tab")}
              </a>
            </Button>
          ) : (
            <Tip content={t("steward.payments.no-tab")} className="text-xs text-muted-foreground">
              {NO_VALUE}
            </Tip>
          )}
          {payment.status === "OPEN" ? <SettleAction reference={payment.reference} /> : null}
        </div>
      ),
    },
  ]
  return <DataTable columns={columns} rows={payments} rowKey={(payment) => payment.id} />
}

type StatusChip = "" | "OVERDUE" | Payment["status"]

/**
 * Payment requests with full-table SQL totals, server-side status and search filters, and cursor pagination.
 */
export function PaymentsPage() {
  const [needle, setNeedle] = useState("")
  const [chip, setChip] = useState<StatusChip>("")
  const [cursors, setCursors] = useState<string[]>([""])
  const now = useNow()

  const debouncedNeedle = useDebounced(needle, SEARCH_DELAY_MS)
  const pageIndex = cursors.length - 1
  const after = cursors[pageIndex] || undefined
  const status = chip !== "" && chip !== "OVERDUE" ? chip : undefined
  const overdue = chip === "OVERDUE"

  const payments = usePaymentsPage({
    q: debouncedNeedle,
    status,
    overdue,
    after,
    limit: PAYMENTS_PAGE_SIZE,
  })

  function changeNeedle(value: string) {
    setNeedle(value)
    setCursors([""])
  }

  function selectChip(next: StatusChip) {
    setChip(next)
    setCursors([""])
  }

  const hasFilters = needle.trim() !== "" || chip !== ""

  return (
    <div className="flex flex-col gap-6">
      <PageHead title={t("steward.payments.title")} />

      <QueryState
        query={payments}
        empty={{ title: t("steward.payments.no-request") }}
        isEmpty={(page) =>
          !hasFilters &&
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

          return (
            <>
              <div className="flex flex-wrap items-start gap-x-8 gap-y-4">
                <Stat
                  label={t("steward.payments.open")}
                  value={waiting ? undefined : count(totals!.openCount)}
                  hint={waiting ? undefined : t("steward.payments.past-deadline", { count: totals!.overdueCount })}
                  tone={totals && totals.overdueCount > 0 ? "warn" : undefined}
                />
                <Stat label={t("steward.payments.paid")} value={waiting ? undefined : count(totals!.paidCount)} />
                <Stat
                  label={t("steward.payments.requested")}
                  value={waiting ? undefined : euros(totals!.requestedCents)}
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
                    <SearchField value={needle} onValueChange={changeNeedle} label={t("steward.payments.filter")} />
                    <div className="flex flex-wrap items-center gap-1.5">
                      <Button
                        type="button"
                        size="sm"
                        variant={chip === "" ? "secondary" : "ghost"}
                        aria-pressed={chip === ""}
                        onClick={() => selectChip("")}
                      >
                        {t("steward.payments.all")}
                      </Button>
                      <Button
                        type="button"
                        size="sm"
                        variant={chip === "OVERDUE" ? "secondary" : "ghost"}
                        aria-pressed={chip === "OVERDUE"}
                        onClick={() => selectChip(chip === "OVERDUE" ? "" : "OVERDUE")}
                      >
                        <TERM_ICON.warning aria-hidden />
                        {t("steward.payments.only-overdue")}
                      </Button>
                      {STATUS_CHIPS.map((value) => {
                        const StatusIcon = STATUS_ICON[value]
                        return (
                          <Button
                            key={value}
                            type="button"
                            size="sm"
                            variant={chip === value ? "secondary" : "ghost"}
                            aria-pressed={chip === value}
                            onClick={() => selectChip(chip === value ? "" : value)}
                          >
                            <StatusIcon aria-hidden />
                            {capitalize(t("steward.payments.state", { status: choice(value) }))}
                          </Button>
                        )
                      })}
                    </div>
                  </FilterBar>

                  {!waiting && page.items.length === 0 ? (
                    <Empty title={t("steward.payments.no-match")} />
                  ) : (
                    <PaymentsTable payments={waiting ? undefined : page.items} now={now} />
                  )}

                  {!waiting && paged ? (
                    <div className="flex items-center justify-end gap-2">
                      <Button
                        type="button"
                        variant="outline"
                        size="sm"
                        disabled={pageIndex === 0}
                        onClick={() => setCursors((stack) => (stack.length > 1 ? stack.slice(0, -1) : stack))}
                      >
                        {t("steward.people.previous")}
                      </Button>
                      <Button
                        type="button"
                        variant="outline"
                        size="sm"
                        disabled={page.next === undefined}
                        onClick={() => {
                          if (page.next) setCursors((stack) => [...stack, page.next!])
                        }}
                      >
                        {t("steward.people.next")}
                      </Button>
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
