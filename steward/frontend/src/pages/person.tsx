import { PAGE_GAP } from "@/app/frames"
import { useState, type ReactNode } from "react"
import { useListBack } from "@/lib/list-return"
import { Link, useParams, useSearch } from "@tanstack/react-router"
import { ArrowLeftIcon, ArrowRightIcon, PencilSimpleIcon } from "@/components/ui/icons"

import type { Grant, Person, PersonDetail } from "@/lib/api"
import { count, dateTime, NO_VALUE, regionName } from "@/lib/format"
import { languageName } from "@/lib/language-names"
import { choice, span, t } from "@/lib/texts"
import { useNow } from "@/lib/use-now"
import { useGrants, usePerson, usePersonPayments } from "@/lib/queries"
import { Entity } from "@/components/steward/entity"
import { CopyIdentity } from "@/components/steward/identity"
import { PageHead } from "@/components/steward/page-head"
import { QueryState, Skeleton } from "@/components/steward/query-state"
import { Stat } from "@/components/steward/stat"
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
import { PersonPayments } from "@/pages/payments"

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
          <div className="flex flex-col gap-4">
            <PageHead title={t("steward.people.person")} />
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
export function personSearch(raw: Record<string, unknown>): { tab?: PersonTab; entry?: string } {
  const tab = isPersonTab(raw.tab) && raw.tab !== "periods" ? raw.tab : undefined
  const entry =
    tab === "journal" &&
    typeof raw.entry === "string" &&
    /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i.test(raw.entry)
      ? raw.entry
      : undefined
  return { tab, entry }
}

function PersonView({ detail }: { detail: PersonDetail }) {
  const { person } = detail
  const now = useNow()
  const [tab, setTab] = useRouteTab(PERSON_TABS, {
    fallback: "periods",
    available: person.minecraftUuid ? PERSON_TABS : PERSON_TABS.filter((each) => each !== "inventories"),
  })
  const { entry } = useSearch({ from: "/users/$id" })
  const payments = usePersonPayments(person.discordId)
  const fromUsers = useListBack("/users")
  const fromPayments = useListBack("/payments")
  const back = fromPayments.search === undefined ? fromUsers : fromPayments
  const backPath = fromPayments.search === undefined ? "/users" : "/payments"

  const backLabel = t(backPath === "/users" ? "steward.people.back" : "steward.payments.title")

  return (
    <PageTabs value={tab} onValueChange={setTab} className={`flex flex-col ${PAGE_GAP.standard}`}>
      <PageHead
        title={personName(person)}
        back={
          <Hint tip={backLabel}>
            <Button asChild variant="ghost" size="icon">
              <Link to={backPath} search={back.search} onClick={back.onClick} aria-label={backLabel}>
                <ArrowLeftIcon aria-hidden />
              </Link>
            </Button>
          </Hint>
        }
        state={<AccessBadge person={person} />}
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

      <PersonStats detail={detail} />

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
          {(list) => <PersonPayments payments={list} now={now} />}
        </QueryState>
      </TabsContent>

      <TabsContent value="journal" className="mt-0">
        {entry ? (
          <Button asChild variant="ghost">
            <Link
              to="/users/$id"
              params={{ id: person.discordId }}
              search={{ tab: "journal" }}
              state={(state) => state}
            >
              {t("steward.journal.title")}
            </Link>
          </Button>
        ) : null}
        <JournalStream
          q={entry ? `${person.discordId} ${entry}` : person.discordId}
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
    <span className="inline-flex max-w-full min-w-0 items-center gap-1">
      <span className="truncate">{value}</span>
      <Hint tip={label}>
        <Button
          type="button"
          variant="ghost"
          size="icon-xs"
          aria-label={label}
          onClick={onEdit}
          className="shrink-0 tap-target text-muted-foreground hover:text-foreground"
        >
          <PencilSimpleIcon aria-hidden className="size-3" />
        </Button>
      </Hint>
    </span>
  )
}

function PersonStats({ detail }: { detail?: PersonDetail }) {
  const person = detail?.person
  const [editing, setEditing] = useState<"playtime" | "aura" | "spins" | null>(null)
  const close = (open: boolean) => {
    if (!open) setEditing(null)
  }
  const statClass = "text-body font-medium tnum"
  const discordName = person?.discordDisplayName || person?.discordUsername
  return (
    <div className="flex flex-col gap-3 rounded-lg border border-border bg-card px-4 py-3">
      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
        <section className="min-w-0">
          <h2 className="text-heading text-foreground">{t("steward.people.discord")}</h2>
          {person ? (
            <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
              <Entity id={person.discordId} kind="discord" person={person} interactive={false} />
              {person.discordUsername && discordName !== person.discordUsername ? (
                <span className="text-caption text-muted-foreground wrap-anywhere">@{person.discordUsername}</span>
              ) : null}
              <RoleBadges
                person={person}
                granterName={detail?.adminGrantedByName}
                packExemptByName={detail?.packExemptByName}
                showEmpty={false}
              />
              {person.memberState !== "MEMBER" ? <MemberBadge state={person.memberState} /> : null}
              <CopyIdentity
                value={person.discordId}
                label={t("steward.people.copy-discord-id")}
                copied={t("steward.people.discord-id-copied")}
              />
            </div>
          ) : (
            <Skeleton className="h-5 w-32" />
          )}
        </section>
        <section className="min-w-0">
          <h2 className="text-heading text-foreground">{t("steward.people.minecraft")}</h2>
          {person?.minecraftUuid ? (
            <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
              <Entity id={person.minecraftUuid} kind="minecraft" person={person} interactive={false} />
              {person.linked ? (
                <span className="text-caption text-muted-foreground">
                  {t("steward.people.linked-at", { at: person.linked })}
                </span>
              ) : null}
              <CopyIdentity
                value={person.minecraftUuid}
                label={t("steward.people.copy-minecraft-uuid")}
                copied={t("steward.people.minecraft-uuid-copied")}
              />
            </div>
          ) : person ? (
            <LinkBadge person={person} />
          ) : (
            <Skeleton className="h-5 w-32" />
          )}
        </section>
      </div>
      <div className="grid grid-cols-1 gap-3 border-t border-border pt-3 sm:grid-cols-2">
        <div className="grid grid-cols-2 gap-x-3 gap-y-3 sm:grid-cols-3 sm:gap-x-2">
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
            valueClassName={statClass}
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
            valueClassName={statClass}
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
            valueClassName={statClass}
          />
        </div>
        <div className="grid grid-cols-3 gap-x-2">
          <Stat
            label={t("steward.people.language")}
            value={
              person ? (
                <span className="flex flex-col">
                  <span>{languageName(person.locale)}</span>
                  <span className="text-caption text-muted-foreground">
                    {t(person.localeChosen ? "steward.people.chosen-in-discord" : "steward.people.language-default")}
                  </span>
                </span>
              ) : undefined
            }
          />
          <Stat
            label={t("steward.people.country")}
            value={person ? (person.country ? regionName(person.country) : t("steward.people.not-chosen")) : undefined}
          />
          <Stat
            label={t("steward.people.time-zone")}
            value={
              person ? (
                person.timeZone ? (
                  person.timeZone
                ) : (
                  <span className="flex flex-col">
                    <span>{t("steward.people.language-default")}</span>
                  </span>
                )
              ) : undefined
            }
          />
        </div>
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
                  <span className="font-mono text-caption">
                    {row.paymentReference ? (
                      <Link
                        to="/payments"
                        search={{ q: row.paymentReference }}
                        className="inline-flex items-center underline-offset-4 tap-target hover:underline"
                      >
                        {row.paymentReference}
                      </Link>
                    ) : (
                      <Tip content={row.paymentRequestId}>{shortId(row.paymentRequestId!)}</Tip>
                    )}
                  </span>
                ) : (
                  <Hint tip={t("steward.people.request-gone", { source: choice(row.source) })}>
                    <span className="text-caption text-muted-foreground">{NO_VALUE}</span>
                  </Hint>
                ),
            },
          ]}
        />
      )}
    </QueryState>
  )
}
