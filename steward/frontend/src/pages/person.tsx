import { useState, type ReactNode } from "react"
import { useListBack } from "@/lib/list-return"
import { Link, useParams } from "@tanstack/react-router"
import { ArrowLeftIcon, ArrowRightIcon, CaretDownIcon, CopyIcon, PencilSimpleIcon } from "@/components/ui/icons"
import { cn } from "@/lib/utils"
import { toast } from "sonner"

import type { Grant, Person, PersonDetail } from "@/lib/api"
import { count, dateTime, NO_VALUE, regionName } from "@/lib/format"
import { languageName } from "@/lib/language-names"
import { choice, span, t } from "@/lib/texts"
import { useNow } from "@/lib/use-now"
import { useGrants, usePerson, usePersonPayments } from "@/lib/queries"
import { Entity } from "@/components/steward/entity"
import { PageHead } from "@/components/steward/page-head"
import { QueryState, Skeleton } from "@/components/steward/query-state"
import { Stat } from "@/components/steward/stat"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Hint, StatusBadge, Tip, type Tone } from "@/components/steward/status"
import { DataTable } from "@/components/steward/data-table"
import { Button } from "@/components/ui/button"
import { TabsContent } from "@/components/ui/tabs"
import { PageTabList, PageTabs, useRouteTab } from "@/components/steward/page-tabs"
import {
  AccessBadge,
  LinkBadge,
  MemberBadge,
  PersonActions,
  PlaytimeDialog,
  RoleBadges,
  personName,
} from "@/pages/access-person"
import { AuraDialog, SpinsDialog } from "@/pages/person-smp"
import { JournalStream } from "@/pages/journal"
import { PersonInventories } from "@/pages/person-inventories"
import { PaymentsTable } from "@/pages/payments"

/**
 * One person: who they are, what they may do, and everything Steward knows them by.
 */
export function PersonPage() {
  const { id } = useParams({ from: "/users/$id" })
  const detail = usePerson(id)

  return (
    <QueryState query={detail} isEmpty={(data) => data === null} empty={{ title: t("steward.people.unknown-person") }}>
      {(data) =>
        data ? (
          <PersonView detail={data} />
        ) : (
          <div className="flex flex-col gap-6">
            <PageHead title={id} />
            <PersonStats />
          </div>
        )
      }
    </QueryState>
  )
}

type PersonTab = "periods" | "inventories" | "payments" | "journal"

const PERSON_TABS: readonly PersonTab[] = ["periods", "inventories", "payments", "journal"]

function isPersonTab(value: unknown): value is PersonTab {
  return PERSON_TABS.some((tab) => tab === value)
}

/** What `/users/$id` keeps in its URL. Periods is the default and is never written. */
export function personSearch(raw: Record<string, unknown>): { tab?: PersonTab } {
  const tab = isPersonTab(raw.tab) && raw.tab !== "periods" ? raw.tab : undefined
  return tab ? { tab } : {}
}

function PersonView({ detail }: { detail: PersonDetail }) {
  const { person } = detail
  const now = useNow()
  const [tab, setTab] = useRouteTab(PERSON_TABS, {
    fallback: "periods",
    available: person.minecraftUuid ? PERSON_TABS : PERSON_TABS.filter((each) => each !== "inventories"),
  })
  const payments = usePersonPayments(person.discordId)
  const fromUsers = useListBack("/users")
  const fromPayments = useListBack("/payments")
  const back = fromPayments.search === undefined ? fromUsers : fromPayments
  const backPath = fromPayments.search === undefined ? "/users" : "/payments"

  function copyDiscordId() {
    if (typeof navigator !== "undefined" && navigator.clipboard) {
      void navigator.clipboard.writeText(person.discordId).then(() => {
        toast.success(t("steward.people.discord-id-copied"))
      })
    }
  }

  return (
    <PageTabs value={tab} onValueChange={setTab} className="flex flex-col gap-6">
      <PageHead
        title={personName(person)}
        back={
          <Button asChild variant="ghost" size="icon-sm">
            <Link
              to={backPath}
              search={back.search}
              onClick={back.onClick}
              aria-label={t(backPath === "/users" ? "steward.people.back" : "steward.payments.title")}
            >
              <ArrowLeftIcon aria-hidden />
            </Link>
          </Button>
        }
        state={
          <>
            <AccessBadge person={person} now={now} />
            <Hint tip={t("steward.people.copy-discord-id")}>
              <button
                type="button"
                onClick={copyDiscordId}
                aria-label={t("steward.people.copy-discord-id")}
                className="inline-flex items-center gap-1.5 rounded-sm px-1 py-0.5 font-mono text-caption text-muted-foreground outline-none hover:bg-control hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring"
              >
                <span>{person.discordId}</span>
                <CopyIcon aria-hidden className="size-3" />
              </button>
            </Hint>
          </>
        }
        actions={
          <PersonActions
            person={person}
            detail={{ canRevokeAdmin: detail.canRevokeAdmin, adminBranchSize: detail.adminBranchSize }}
          />
        }
        tabs={
          <PageTabList
            tabs={[
              { value: "periods", label: t("steward.people.periods") },
              ...(person.minecraftUuid
                ? [{ value: "inventories" as const, label: t("steward.people.inventories") }]
                : []),
              { value: "payments", label: t("steward.payments.title") },
              { value: "journal", label: t("steward.journal.title") },
            ]}
          />
        }
      />

      <PersonStats detail={detail} tab={tab} />

      <TabsContent value="periods" className="mt-0">
        <PersonPeriods person={person} now={now} />
      </TabsContent>

      {person.minecraftUuid ? (
        <TabsContent value="inventories" className="mt-0">
          <PersonInventories person={person} />
        </TabsContent>
      ) : null}

      <TabsContent value="payments" className="mt-0">
        <QueryState
          query={payments}
          empty={{ title: t("steward.people.no-payment") }}
          isEmpty={(list) => list.length === 0}
        >
          {(list) => <PaymentsTable payments={list} now={now} person={false} />}
        </QueryState>
      </TabsContent>

      <TabsContent value="journal" className="mt-0">
        <JournalStream
          q={person.discordId}
          days={false}
          person={person.discordId}
          empty={t("steward.people.no-entry")}
        />
      </TabsContent>
    </PageTabs>
  )
}

/** One stat figure paired with an inline pencil button to open its edit dialog. */
function EditableFigure({ value, label, onEdit }: { value: ReactNode; label: string; onEdit: () => void }) {
  return (
    <span className="inline-flex items-center gap-1.5">
      <span>{value}</span>
      <Hint tip={label}>
        <Button
          type="button"
          variant="ghost"
          size="icon-xs"
          aria-label={label}
          onClick={onEdit}
          className="text-muted-foreground hover:text-foreground"
        >
          <PencilSimpleIcon aria-hidden className="size-3.5" />
        </Button>
      </Hint>
    </span>
  )
}

/** Without a person, each figure keeps its place with a bar. */
function PersonStats({ detail, tab = "periods" }: { detail?: PersonDetail; tab?: PersonTab }) {
  const person = detail?.person
  const [editing, setEditing] = useState<"playtime" | "aura" | "spins" | null>(null)
  const [expandedTab, setExpandedTab] = useState<PersonTab | null>(null)
  const expanded = tab === "periods" || expandedTab === tab
  const close = (open: boolean) => (open ? null : setEditing(null))
  const badge = "text-body font-normal"
  return (
    <div className="flex flex-col gap-2">
      {person && tab !== "periods" ? (
        <Button
          type="button"
          variant="outline"
          aria-label={t("steward.people.details")}
          aria-describedby="person-stats-summary"
          aria-expanded={expanded}
          aria-controls="person-stats-grid"
          onClick={() => setExpandedTab(expanded ? null : tab)}
          className="w-full justify-between"
        >
          <span className="shrink-0">{t("steward.people.details")}</span>
          <span id="person-stats-summary" className="flex min-w-0 flex-1 items-center gap-3 text-muted-foreground tnum">
            <span className="inline-flex min-w-0 items-center gap-1">
              <TERM_ICON.playtime aria-hidden />
              <span className="sr-only">{t("steward.people.playtime")} </span>
              <span className="truncate">{span(person.playtimeSeconds, "minutes")}</span>
            </span>
            <span className="inline-flex items-center gap-1">
              <TERM_ICON.aura aria-hidden />
              <span className="sr-only">{t("steward.people.aura")} </span>
              {count(person.aura)}
            </span>
            <span className="inline-flex items-center gap-1">
              <TERM_ICON.spins aria-hidden />
              <span className="sr-only">{t("steward.people.spins")} </span>
              {count(person.spins)}
            </span>
          </span>
          <CaretDownIcon
            aria-hidden
            className={cn("size-4 text-muted-foreground transition-transform", expanded && "rotate-180")}
          />
        </Button>
      ) : null}
      <div
        id="person-stats-grid"
        hidden={!expanded}
        className="grid grid-cols-2 gap-x-4 gap-y-5 rounded-md border border-border p-4 sm:grid-cols-3"
      >
        <Stat
          label={t("steward.people.guild")}
          value={person ? <MemberBadge state={person.memberState} /> : undefined}
          valueClassName={badge}
        />
        <Stat
          label={t("steward.people.minecraft")}
          value={
            person ? (
              person.minecraftUuid ? (
                <Entity id={person.minecraftUuid} kind="minecraft" person={person} />
              ) : (
                <LinkBadge person={person} />
              )
            ) : undefined
          }
          hint={person?.linked ? t("steward.people.linked-at", { at: person.linked }) : undefined}
          valueClassName={badge}
        />
        <Stat
          label={t("steward.people.roles")}
          value={
            person ? (
              <RoleBadges
                person={person}
                granterName={detail?.adminGrantedByName}
                packExemptByName={detail?.packExemptByName}
              />
            ) : undefined
          }
          valueClassName={badge}
        />
        <Stat
          label={t("steward.people.playtime")}
          value={
            person ? (
              <EditableFigure
                value={span(person.playtimeSeconds, "minutes")}
                label={t("steward.people.edit-playtime")}
                onEdit={() => setEditing("playtime")}
              />
            ) : undefined
          }
          valueClassName="text-heading font-semibold tnum"
        />
        <Stat
          label={t("steward.people.aura")}
          value={
            person ? (
              <EditableFigure
                value={count(person.aura)}
                label={t("steward.people.edit-aura")}
                onEdit={() => setEditing("aura")}
              />
            ) : undefined
          }
          valueClassName="text-heading font-semibold tnum"
        />
        <Stat
          label={t("steward.people.spins")}
          value={
            person ? (
              <EditableFigure
                value={count(person.spins)}
                label={t("steward.people.edit-spins")}
                onEdit={() => setEditing("spins")}
              />
            ) : undefined
          }
          valueClassName="text-heading font-semibold tnum"
        />
        <Stat
          label={t("steward.people.language")}
          value={person ? languageName(person.locale) : undefined}
          hint={person ? t("steward.people.last-changed", { at: person.updated }) : undefined}
        />
        <Stat
          label={t("steward.people.country")}
          value={person ? (person.country ? regionName(person.country) : t("steward.people.not-chosen")) : undefined}
        />
        <Stat
          label={t("steward.people.time-zone")}
          value={person ? (person.timeZone ?? t("steward.people.network-zone")) : undefined}
        />
      </div>
      {person && editing === "playtime" ? <PlaytimeDialog person={person} open onOpenChange={close} /> : null}
      {person && editing === "aura" ? <AuraDialog person={person} open onOpenChange={close} /> : null}
      {person && editing === "spins" ? <SpinsDialog person={person} open onOpenChange={close} /> : null}
    </div>
  )
}

/** Returns where a period stands now, judged from the row and not from the roster. */
function grantTone(grant: Grant, now: number): { label: string; tone: Tone } {
  if (grant.revoked) return { label: t("steward.people.revoked", { at: grant.revoked }), tone: "idle" }
  if (new Date(grant.validFrom).getTime() > now) {
    return { label: t("steward.people.begins", { at: grant.validFrom }), tone: "idle" }
  }
  if (new Date(grant.validUntil).getTime() > now) return { label: t("steward.people.running"), tone: "ok" }
  return { label: t("steward.people.over"), tone: "idle" }
}

/** Returns an id short enough for a cell and complete in the title. */
function shortId(value: string): string {
  return value.length > 8 ? `${value.slice(0, 8)}…` : value
}

function PersonPeriods({ person, now }: { person: Person; now: number }) {
  const grants = useGrants(person.discordId)

  return (
    <QueryState
      query={grants}
      empty={{ title: t("steward.people.no-period") }}
      isEmpty={(list: Grant[]) => list.length === 0}
    >
      {(list) => (
        <DataTable
          rows={list}
          waiting={3}
          rowKey={(row) => row.id}
          columns={[
            {
              head: t("steward.people.source-column"),
              phone: { line: 1, side: "start" },
              render: (row) => t("steward.people.source", { source: choice(row.source) }) || row.source,
            },
            {
              head: t("steward.people.window"),
              grow: true,
              phone: { line: 2, side: "wide" },
              className: "text-muted-foreground tnum",
              render: (row) => (
                <span className="inline-flex flex-wrap items-center gap-1">
                  {dateTime(row.validFrom)}
                  <ArrowRightIcon aria-hidden className="size-3 shrink-0" />
                  {dateTime(row.validUntil)}
                </span>
              ),
            },
            {
              head: t("steward.people.state"),
              phone: { line: 1, side: "end" },
              waiting: <Skeleton className="h-5 w-24 rounded-full" />,
              render: (row) => {
                const state = grantTone(row, now)
                return (
                  <StatusBadge tone={state.tone} tipContent={row.revoked ? state.label : undefined}>
                    {state.label}
                  </StatusBadge>
                )
              },
            },
            {
              head: t("steward.people.request"),
              phone: { line: 3, side: "start", labelled: true },
              render: (row) =>
                row.paymentReference || row.paymentRequestId ? (
                  <span className="font-mono text-xs">
                    {row.paymentReference ? (
                      <Link
                        to="/payments"
                        search={{ q: row.paymentReference }}
                        className="underline-offset-4 hover:underline"
                      >
                        {row.paymentReference}
                      </Link>
                    ) : (
                      <Tip content={row.paymentRequestId}>{shortId(row.paymentRequestId!)}</Tip>
                    )}
                  </span>
                ) : (
                  <Hint tip={t("steward.people.request-gone", { source: choice(row.source) })}>
                    <span className="text-xs text-muted-foreground">{NO_VALUE}</span>
                  </Hint>
                ),
            },
          ]}
        />
      )}
    </QueryState>
  )
}
