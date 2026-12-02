import { TERM_ICON } from "@/components/steward/term-icons"
import { Link, useNavigate } from "@tanstack/react-router"
import { useRef, useState, type ReactNode } from "react"

import type { Me, Person } from "@/lib/api"
import { count, dateTime } from "@/lib/format"
import { Hint, StatusBadge, Tip } from "@/components/steward/status"
import { span, t } from "@/lib/texts"
import { useDebounced } from "@/lib/use-debounced"
import { useNow } from "@/lib/use-now"
import { cutOff } from "@/lib/utils"
import { useMe, usePeoplePage } from "@/lib/queries"
import { Entity } from "@/components/steward/entity"
import { DataTable, type Column, type Sort } from "@/components/steward/data-table"
import {
  FilterBar,
  FilterChoice,
  FilterMenu,
  FilterOption,
  SEARCH_DELAY_MS,
  SearchField,
} from "@/components/steward/filter-bar"
import { PageHead } from "@/components/steward/page-head"
import { Empty, QueryState, Skeleton, SkeletonText } from "@/components/steward/query-state"
import { Button } from "@/components/ui/button"
import { AccessBadge, LinkBadge, MemberBadge, PersonActions, RoleBadges, hasRole } from "@/pages/access-person"

const PEOPLE_PAGE_SIZE = 20

type LinkFilter = "" | "linked" | "unlinked"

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
        className="size-3.5 shrink-0 text-muted-foreground @rows:hidden"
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
        <div className="flex min-w-0 max-w-person flex-col gap-1 py-1">
          <PersonLink person={person} sessionName={account?.id === person.discordId ? account.name : undefined} />
          <div className="flex flex-wrap items-center gap-x-2.5 gap-y-1 empty:hidden">
            {person.memberState !== "MEMBER" ? <MemberBadge state={person.memberState} /> : null}
            {!person.minecraftUuid && person.accessActive ? <LinkBadge person={person} /> : null}
            {openPaymentDeadlines[person.discordId] ? (
              <Link to="/users/$id" params={{ id: person.discordId }} search={{ tab: "payments" }}>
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
                granterName={person.adminGrantedBy ? adminNames[person.adminGrantedBy] : undefined}
                packExemptByName={person.packExemptBy ? adminNames[person.packExemptBy] : undefined}
              />
            ) : null}
          </div>
          <span className="inline-flex items-center gap-1.5 text-xs text-muted-foreground @rows:hidden">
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
      render: (person) => <AccessBadge person={person} now={now} />,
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
function PersonLink({ person, sessionName }: { person: Person; sessionName?: string }) {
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
        onPointerEnter={(event) => setCut(cutOff(event.currentTarget))}
        onFocus={(event) => setCut(cutOff(event.currentTarget))}
        className="flex min-w-0 max-w-full rounded-sm underline-offset-4 tap-target hover:underline"
      >
        <Entity
          id={person.discordId}
          kind="discord"
          face="both"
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
  const [needle, setNeedle] = useState("")
  const [onlyWithAccess, setOnlyWithAccess] = useState(false)
  const [onlyAdmins, setOnlyAdmins] = useState(false)
  const [onlySupporters, setOnlySupporters] = useState(false)
  const [link, setLink] = useState<LinkFilter>("")
  const [sort, setSort] = useState<Sort>(BY_SEEN)
  const [cursors, setCursors] = useState<string[]>([""])
  const now = useNow()

  const debouncedNeedle = useDebounced(needle, SEARCH_DELAY_MS)
  const pageIndex = cursors.length - 1
  const after = cursors[pageIndex] || undefined
  const filters: string[] = []
  if (onlyWithAccess) filters.push("access")
  if (onlyAdmins) filters.push("admin")
  if (onlySupporters) filters.push("supporter")
  if (link !== "") filters.push(link)

  const people = usePeoplePage({
    q: debouncedNeedle,
    filters,
    sort: sort.key,
    dir: sort.descending ? "desc" : "asc",
    after,
    limit: PEOPLE_PAGE_SIZE,
  })

  function resetPaging() {
    setCursors([""])
  }

  function changeNeedle(value: string) {
    setNeedle(value)
    resetPaging()
  }

  function refilter<V>(set: (value: V) => void): (value: V) => void {
    return (value) => {
      set(value)
      resetPaging()
    }
  }

  const active = filters.length
  const hasFilters = active > 0 || needle.trim() !== ""

  return (
    <div className="flex flex-col gap-6">
      <PageHead title={t("steward.people.title")} />

      <div className="flex flex-col gap-3">
        <FilterBar>
          <SearchField
            value={needle}
            onValueChange={changeNeedle}
            inputRef={searchRef}
            shortcut="/"
            placeholder={t("steward.people.filter")}
            label={t("steward.people.filter-name")}
          />
          <FilterMenu active={active}>
            <div className="flex flex-col">
              <FilterOption
                icon={TERM_ICON.grantAccess}
                pressed={onlyWithAccess}
                onPressedChange={refilter(setOnlyWithAccess)}
              >
                {t("steward.people.with-access")}
              </FilterOption>
              <FilterOption icon={TERM_ICON.admin} pressed={onlyAdmins} onPressedChange={refilter(setOnlyAdmins)}>
                {t("steward.people.admins")}
              </FilterOption>
              <FilterOption
                icon={TERM_ICON.supporter}
                pressed={onlySupporters}
                onPressedChange={refilter(setOnlySupporters)}
              >
                {t("steward.people.supporters")}
              </FilterOption>
            </div>
            <FilterChoice
              label={t("steward.people.minecraft")}
              value={link}
              onValueChange={refilter((value: string) =>
                setLink(value === "linked" || value === "unlinked" ? value : ""),
              )}
              options={[
                { value: "linked", label: t("steward.people.only-linked"), icon: TERM_ICON.link },
                { value: "unlinked", label: t("steward.people.only-unlinked"), icon: TERM_ICON.unlink },
              ]}
            />
          </FilterMenu>
        </FilterBar>

        <QueryState
          query={people}
          empty={{ title: t("steward.people.nobody") }}
          isEmpty={(page) => !hasFilters && page.total === 0}
        >
          {(page) => {
            if (page === undefined) {
              return (
                <>
                  <DataTable columns={peopleColumns({}, {}, now, {})} rows={undefined} rowKey={() => ""} />
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <SkeletonText className="w-40 text-xs" />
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
                  )}
                  rows={page.items}
                  rowKey={(person) => person.discordId}
                  onRowClick={(person) => navigate({ to: "/users/$id", params: { id: person.discordId } })}
                  keyboard={{ searchRef }}
                  sort={sort}
                  onSortChange={(next) => {
                    setSort(next)
                    resetPaging()
                  }}
                />
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <p className="text-xs text-muted-foreground tnum">
                    {paged
                      ? t("steward.people.range", { from, to, total: page.total })
                      : t("steward.people.count", { count: page.total })}
                  </p>
                  {paged ? (
                    <div className="flex items-center gap-2">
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
              </>
            )
          }}
        </QueryState>
      </div>
    </div>
  )
}
