import { TERM_ICON } from "@/components/steward/term-icons"
import { Link, useNavigate } from "@tanstack/react-router"
import { useRef, useState, type ReactNode } from "react"

import type { Me, Person } from "@/lib/api"
import { count, dateTime } from "@/lib/format"
import { Hint, StatusBadge, Tip } from "@/components/steward/status"
import { span, t } from "@/lib/texts"
import { listSearch, useCursorRecovery, useListState } from "@/lib/list-state"
import { useListReturn } from "@/lib/list-return"
import { useNow } from "@/lib/use-now"
import { cutOff } from "@/lib/utils"
import { useMe, usePeoplePage } from "@/lib/queries"
import { Entity } from "@/components/steward/entity"
import { DataTable, type Column, type Sort } from "@/components/steward/data-table"
import { FilterBar, FilterChoice, FilterMenu, FilterOption, SearchField } from "@/components/steward/filter-bar"
import { ListPagination, ListPosition } from "@/components/steward/list-pagination"
import { PageHead } from "@/components/steward/page-head"
import { Empty, QueryState, Skeleton, SkeletonText } from "@/components/steward/query-state"
import { AccessBadge, LinkBadge, MemberBadge, PersonActions, RoleBadges, hasRole } from "@/pages/access-person"

const PEOPLE_PAGE_SIZE = 20

/** The roster's switches, each a filter key in the URL beside `link`. */
const SWITCHES = ["admin", "supporter"] as const
const PEOPLE_FILTERS = ["access", ...SWITCHES, "link"] as const

export function accessSearch(raw: Record<string, unknown>) {
  return listSearch(raw, PEOPLE_FILTERS)
}

const BY_SEEN: Sort = { key: "seen", descending: true }

/** Online, or when the person was last online, or never. */
function lastSeen(person: Person): ReactNode {
  if (person.online) return t("steward.people.online")
  if (person.lastSeen)
    return <Tip content={dateTime(person.lastSeen)}>{t("steward.people.seen-at", { at: person.lastSeen })}</Tip>
  return t("steward.people.never-seen")
}

/** One plain-text figure of a row. Its icon names it on a phone, which draws no heading. */
function PlainFigure({ term, children }: { term: "playtime" | "aura" | "spins"; children: ReactNode }) {
  const Icon = TERM_ICON[term]
  return (
    <span className="inline-flex items-center gap-1 text-body text-foreground tnum">
      <Icon
        className="size-3 shrink-0 text-muted-foreground @rows:hidden"
        role="img"
        aria-label={t(`steward.people.${term}`)}
      />
      {children}
    </span>
  )
}

/**
 * The roster's columns. A phone's card holds the person on its first line, access on its second and the three
 * figures on its third.
 */
function peopleColumns(
  adminNames: Record<string, string>,
  revocableBranchSizes: Record<string, number>,
  now: number,
  openPaymentDeadlines: Record<string, string>,
  account?: Me,
  returning?: ReturnType<typeof useListReturn>,
): Column<Person>[] {
  return [
    {
      head: t("steward.people.person"),
      phone: { line: 1, side: "wide" },
      waiting: (
        <div className="flex items-center gap-2">
          <Skeleton className="size-8 shrink-0 rounded-full" />
          <SkeletonText width="full" className="max-w-52" />
        </div>
      ),
      render: (person) => (
        <div className="flex min-w-0 max-w-person flex-col gap-1 py-1 @rows:max-w-none @rows:flex-row @rows:items-center @rows:gap-2 @rows:py-0">
          <PersonLink
            person={person}
            sessionName={account?.id === person.discordId ? account.name : undefined}
            returning={returning}
          />
          <div className="flex flex-wrap items-center gap-x-2 gap-y-0.5 empty:hidden @rows:flex-nowrap">
            {person.memberState !== "MEMBER" ? <MemberBadge state={person.memberState} /> : null}
            {!person.minecraftUuid && (person.accessActive || person.accessStatus === "SCHEDULED") ? (
              <LinkBadge person={person} />
            ) : null}
            {openPaymentDeadlines[person.discordId] ? (
              <Link
                to="/users/$id"
                params={{ id: person.discordId }}
                search={{ tab: "payments" }}
                state={returning?.state}
                onClick={(event) => returning?.onLink(person.discordId, event)}
              >
                {Date.parse(openPaymentDeadlines[person.discordId]) <= now ? (
                  <StatusBadge tone="warn">{t("steward.payments.overdue")}</StatusBadge>
                ) : (
                  <StatusBadge tone="idle">{t("steward.people.payment-open")}</StatusBadge>
                )}
              </Link>
            ) : null}
            {hasRole(person) ? (
              <RoleBadges
                person={person}
                includeAdmin={false}
                showEmpty={false}
                granterName={person.adminGrantedBy ? adminNames[person.adminGrantedBy] : undefined}
                packExemptByName={person.packExemptBy ? adminNames[person.packExemptBy] : undefined}
              />
            ) : null}
          </div>
          <span className="inline-flex items-center gap-1.5 text-caption text-muted-foreground @rows:hidden">
            <span>{t("steward.people.last-seen")}</span>
            <span className={person.online ? "font-medium text-foreground" : undefined}>{lastSeen(person)}</span>
          </span>
        </div>
      ),
    },
    {
      head: t("steward.people.access"),
      sortKey: "access",
      phone: { line: 2, side: "start" },
      waiting: <Skeleton className="h-5 w-40 max-w-full rounded-full" />,
      render: (person) => <AccessBadge person={person} />,
    },
    {
      head: t("steward.people.playtime"),
      end: true,
      sortKey: "playtime",
      phone: { line: 3, side: "wide" },
      waiting: <SkeletonText width="medium" className="min-w-12" />,
      render: (person) => (
        <div className="flex flex-wrap items-center gap-3 @rows:justify-end">
          <PlainFigure term="playtime">{span(person.playtimeSeconds, "minutes")}</PlainFigure>
          <span className="contents @rows:hidden">
            <PlainFigure term="aura">{count(person.aura)}</PlainFigure>
            <PlainFigure term="spins">{count(person.spins)}</PlainFigure>
          </span>
        </div>
      ),
    },
    {
      head: t("steward.people.aura"),
      end: true,
      sortKey: "aura",
      phone: null,
      waiting: <SkeletonText width="short" className="min-w-8" />,
      render: (person) => <span className="tnum">{count(person.aura)}</span>,
    },
    {
      head: t("steward.people.spins"),
      end: true,
      sortKey: "spins",
      phone: null,
      waiting: <SkeletonText width="short" className="min-w-8" />,
      render: (person) => <span className="tnum">{count(person.spins)}</span>,
    },
    {
      head: t("steward.people.last-seen"),
      sortKey: "seen",
      phone: null,
      className: "text-muted-foreground",
      render: (person) => (
        <span className={person.online ? "font-medium text-foreground" : undefined}>{lastSeen(person)}</span>
      ),
    },
    {
      head: "",
      phone: "action",
      render: (person) => (
        <PersonActions
          person={person}
          menu
          detail={{
            canRevokeAdmin: Object.hasOwn(revocableBranchSizes, person.discordId),
            adminBranchSize: revocableBranchSizes[person.discordId] ?? 0,
          }}
        />
      ),
    },
  ]
}

/** The person as one element that opens their page. A name cut off by the width shows in full in the tip. */
function PersonLink({
  person,
  sessionName,
  returning,
}: {
  person: Person
  sessionName?: string
  returning?: ReturnType<typeof useListReturn>
}) {
  const [cut, setCut] = useState(false)
  const cachedName = person.discordDisplayName || person.discordUsername
  const fallbackName = cachedName ? undefined : sessionName
  const discordName = cachedName || fallbackName
  return (
    <Hint
      tip={
        cut ? (
          <span className="flex flex-col">
            {discordName ? <span>{discordName}</span> : null}
            {person.mcName ? <span className="text-muted-foreground">{person.mcName}</span> : null}
          </span>
        ) : undefined
      }
    >
      <Link
        to="/users/$id"
        params={{ id: person.discordId }}
        data-list-row={person.discordId}
        state={returning?.state}
        onClick={(event) => returning?.onLink(person.discordId, event)}
        onPointerEnter={(event) => setCut(cutOff(event.currentTarget))}
        onFocus={(event) => setCut(cutOff(event.currentTarget))}
        className="flex min-w-0 max-w-full rounded-sm underline-offset-4 tap-target hover:underline"
      >
        <Entity
          id={person.discordId}
          kind="discord"
          face="both"
          nameMarker={
            person.admin ? (
              <TERM_ICON.admin
                className="size-3 shrink-0 text-muted-foreground"
                role="img"
                aria-label={t("steward.people.admin")}
              />
            ) : null
          }
          interactive={false}
          person={person}
          fallbackName={fallbackName}
        />
      </Link>
    </Hint>
  )
}

/**
 * The roster: everyone the bot knows, filtered, sorted and paginated on the server.
 */
export function AccessPage() {
  const navigate = useNavigate()
  const { data: account } = useMe()
  const searchRef = useRef<HTMLInputElement>(null)
  const list = useListState({ filters: PEOPLE_FILTERS, sort: BY_SEEN })
  const now = useNow()

  const { pageIndex, sort } = list
  const link = list.filter("link")
  const access = list.filter("access")
  const accessOptions = [
    { value: "active", label: t("steward.people.access-active-choice") },
    { value: "active-or-scheduled", label: t("steward.people.access-remaining-choice") },
    { value: "scheduled", label: t("steward.people.access-scheduled-choice") },
    { value: "revoked-or-expired", label: t("steward.people.access-ended-choice") },
    { value: "no-access", label: t("steward.people.no-access") },
  ]
  const accessValue = access === "1" ? "active" : access
  const filters: string[] = SWITCHES.filter((key) => list.filter(key) !== "")
  if (accessOptions.some((option) => option.value === accessValue)) filters.push(accessValue)
  if (link === "linked" || link === "unlinked") filters.push(link)

  const people = usePeoplePage({
    q: list.settled,
    filters,
    sort: sort.key,
    dir: sort.descending ? "desc" : "asc",
    after: list.after,
    limit: PEOPLE_PAGE_SIZE,
  })

  const { recovering, recovered } = useCursorRecovery(list, people)
  const returning = useListReturn(!recovering && !people.isFetching && !people.isPlaceholderData)

  const toggle = (key: (typeof SWITCHES)[number]) => (pressed: boolean) => list.setFilter(key, pressed ? "1" : "")

  return (
    <div className="flex flex-col gap-4">
      <PageHead title={t("steward.people.title")} />

      <div ref={returning.root} tabIndex={-1} className="flex flex-col gap-3">
        <FilterBar>
          <SearchField
            value={list.q}
            onValueChange={list.setQ}
            inputRef={searchRef}
            shortcut="/"
            placeholder={t("steward.people.filter")}
            label={t("steward.people.filter-name")}
          />
          <FilterMenu active={list.active} onClear={list.clearFilters}>
            <div className="flex flex-col">
              <FilterOption
                icon={TERM_ICON.admin}
                pressed={list.filter("admin") !== ""}
                onPressedChange={toggle("admin")}
              >
                {t("steward.people.admins")}
              </FilterOption>
              <FilterOption
                icon={TERM_ICON.supporter}
                pressed={list.filter("supporter") !== ""}
                onPressedChange={toggle("supporter")}
              >
                {t("steward.people.supporters")}
              </FilterOption>
            </div>
            <FilterChoice
              label={t("steward.people.access")}
              value={accessValue}
              onValueChange={(value) => list.setFilter("access", value)}
              options={accessOptions}
            />
            <FilterChoice
              label={t("steward.people.minecraft")}
              value={link}
              onValueChange={(value) => list.setFilter("link", value)}
              options={[
                { value: "linked", label: t("steward.people.only-linked"), icon: TERM_ICON.link },
                { value: "unlinked", label: t("steward.people.only-unlinked"), icon: TERM_ICON.unlink },
              ]}
            />
          </FilterMenu>
        </FilterBar>

        <ListPosition recovered={recovered} />
        {recovering ? null : (
          <QueryState
            query={people}
            empty={{ title: t("steward.people.nobody") }}
            isEmpty={(page) => !list.narrowed && page.total === 0}
          >
            {(page) => {
              if (page === undefined) {
                return (
                  <>
                    <DataTable columns={peopleColumns({}, {}, now, {})} rows={undefined} rowKey={() => ""} />
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <SkeletonText className="w-40 text-caption" />
                    </div>
                  </>
                )
              }
              if (page.items.length === 0) {
                return <Empty title={t("steward.people.no-match")} />
              }
              const from = pageIndex * PEOPLE_PAGE_SIZE + 1
              const to = pageIndex * PEOPLE_PAGE_SIZE + page.items.length
              const paged = pageIndex > 0 || page.next !== undefined
              return (
                <>
                  <DataTable
                    columns={peopleColumns(
                      page.adminNames,
                      page.revocableBranchSizes,
                      now,
                      page.openPaymentDeadlines ?? {},
                      account,
                      returning,
                    )}
                    rows={page.items}
                    rowKey={(person) => person.discordId}
                    onRowClick={(person) => {
                      returning.mark(person.discordId)
                      void navigate({ to: "/users/$id", params: { id: person.discordId }, state: returning.state })
                    }}
                    keyboard={{ searchRef }}
                    sort={sort}
                    onSortChange={list.setSort}
                  />
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <p className="text-caption text-muted-foreground tnum">
                      {paged
                        ? t("steward.people.range", { from, to, total: page.total })
                        : t("steward.people.count", { count: page.total })}
                    </p>
                    <ListPagination list={list} next={page.next} waiting={people.isPlaceholderData} />
                  </div>
                </>
              )
            }}
          </QueryState>
        )}
      </div>
    </div>
  )
}
