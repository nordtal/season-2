import type { ReactNode } from "react"

import type { ProxyPresence } from "@/lib/api"
import { useAvatarBaseUrl, useGateStatus, useService, useServices } from "@/lib/queries"
import { parseDeadline, useDeadlineClock } from "@/lib/use-expiry"
import { count, dateTime, NO_VALUE } from "@/lib/format"
import { MinecraftHead } from "@/components/steward/identity"
import { Skeleton, SkeletonText } from "@/components/steward/query-state"
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip"
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover"
import { Button } from "@/components/ui/button"
import { TERM_ICON } from "@/components/steward/term-icons"
import { t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"

/** An unknown count is a dash and never `0`, so `players ?? 0` must not appear here. */

export type OnlinePlayer = { uuid?: string; name?: string }

const SERVERS = ["limbo", "limbo-standby", "hunger-games", "smp"] as const

export type Online = {
  /** `undefined` means that nobody has reported a single authoritative total. */
  total?: number
  mode?: "exact" | "transfer" | "unavailable"
  proxies?: readonly ProxyPresence[]
  servers: Array<{ service: string; players: number }>
  roster: OnlinePlayer[]
  pending: boolean
}

/** Uses scoped proxy presence with 30s client expiry, falling back to the `proxy` service row when gate is absent. */
export function useOnline(roster?: OnlinePlayer[]): Online {
  const services = useServices()
  const gate = useGateStatus()
  const rows = services.data?.services ?? []
  const proxy = rows.find((row) => row.service === "proxy")
  const presence = gate.data?.presence
  const serverDeadlines = SERVERS.map((name) => rows.find((row) => row.service === name)?.playersExpiresAt)
  const now = useDeadlineClock([presence?.expiresAt, proxy?.playersExpiresAt, ...serverDeadlines])

  if (presence) {
    const exp = parseDeadline(presence.expiresAt)
    const fresh = exp !== null && now < exp
    if (presence.state === "TRANSFER" && fresh) {
      return {
        total: undefined,
        mode: "transfer",
        proxies: presence.proxies,
        servers: [],
        roster: [],
        pending: services.isPending && gate.isPending,
      }
    }
    if (presence.state === "EXACT" && fresh) {
      return {
        total: presence.total,
        mode: "exact",
        proxies: presence.proxies,
        servers: SERVERS.flatMap((name) => {
          const countFor = presence.serverCounts[name]
          return countFor === undefined ? [] : [{ service: name, players: countFor }]
        }),
        roster: roster ?? presence.roster,
        pending: services.isPending && gate.isPending,
      }
    }
    return {
      total: undefined,
      mode: "unavailable",
      proxies: presence.proxies,
      servers: [],
      roster: [],
      pending: services.isPending && gate.isPending,
    }
  }

  const proxyExp = parseDeadline(proxy?.playersExpiresAt)
  const proxyFresh = proxyExp === null || now < proxyExp
  return {
    total: proxyFresh ? proxy?.players : undefined,
    mode: proxyFresh && proxy?.players !== undefined ? "exact" : "unavailable",
    servers: proxyFresh
      ? SERVERS.flatMap((name) => {
          const row = rows.find((service) => service.service === name)
          const rowExp = parseDeadline(row?.playersExpiresAt)
          if (rowExp !== null && now >= rowExp) return []
          return row?.players === undefined ? [] : [{ service: name, players: row.players }]
        })
      : [],
    roster: proxyFresh ? (roster ?? proxy?.roster ?? []) : [],
    pending: services.isPending,
  }
}

function said(total: number | undefined): { number: string; word: string } {
  return {
    number: total === undefined ? NO_VALUE : count(total),
    word: t("steward.network.players-online", { count: total ?? 0 }),
  }
}

function Stack({ online, size = "size-8", base }: { online: Online; size?: string; base: string | undefined }) {
  const shown = online.roster.slice(0, 3)
  /** With no roster the overflow is the whole count. */
  const rest = Math.max((online.total ?? 0) - shown.length, 0)

  /**
   * While pending it draws a single circle, because more circles would guess how busy the server is.
   */
  if (online.pending) {
    return (
      <ul className="flex shrink-0 items-center -space-x-2">
        <li className="rounded-md ring-2 ring-background">
          <Skeleton className={`${size} rounded-md`} />
        </li>
      </ul>
    )
  }
  if (online.total === undefined || online.total === 0) return null

  return (
    <ul className="flex shrink-0 items-center -space-x-2">
      {shown.map((player, index) => (
        <li key={player.uuid ?? player.name ?? index} className="rounded-md ring-2 ring-background">
          <Tooltip>
            <TooltipTrigger asChild>
              <span>
                <MinecraftHead mcUuid={player.uuid ?? ""} baseUrl={base} size={size} rounded="rounded-md" />
              </span>
            </TooltipTrigger>
            <TooltipContent>{player.name ?? t("steward.network.no-name")}</TooltipContent>
          </Tooltip>
        </li>
      ))}
      {rest > 0 ? (
        <li
          className={`${size} flex items-center justify-center rounded-md bg-secondary text-xs font-medium tabular-nums text-foreground ring-2 ring-background`}
          role="img"
          aria-label={t("steward.network.more", { count: rest })}
        >
          +{count(rest)}
        </li>
      ) : null}
    </ul>
  )
}

function Where({ online, className }: { online: Online; className?: string }) {
  if (online.pending) {
    return (
      <div className={`flex items-center gap-3 ${className ?? ""}`}>
        <SkeletonText className="w-14 text-xs" />
        <SkeletonText className="w-20 text-xs" />
      </div>
    )
  }
  if (online.servers.length === 0) return null
  return (
    <ul className={`flex flex-wrap items-center gap-x-3 gap-y-0.5 text-xs text-muted-foreground ${className ?? ""}`}>
      {online.servers.map((row) => (
        <li key={row.service} className="flex items-center gap-1">
          <span className="font-medium text-foreground tnum">{count(row.players)}</span>
          <span>{serviceTitle(row.service)}</span>
        </li>
      ))}
    </ul>
  )
}

/** Faces, overflow and count on one line, without a pill, because nothing here is tappable. */
export function OnlineLine({ online }: { online: Online }) {
  const base = useAvatarBaseUrl().data
  const { number, word } = said(online.total)
  return (
    <Heading>
      <div className="flex min-w-0 flex-wrap items-center gap-x-3 gap-y-1">
        <Stack online={online} base={base} />
        {online.pending ? (
          <p className="flex items-baseline gap-1.5">
            <SkeletonText className="w-10 text-figure" />
            <SkeletonText className="w-24 text-sm" />
          </p>
        ) : (
          <p className="flex items-baseline gap-1.5">
            <span className="text-figure font-semibold tnum">{number}</span>
            <span className="text-sm text-muted-foreground">{word}</span>
          </p>
        )}
      </div>
      <Where online={online} />
    </Heading>
  )
}

export function OnlineCluster({ online }: { online: Online }) {
  const base = useAvatarBaseUrl().data
  const { number, word } = said(online.total)
  const shown = online.roster.slice(0, 3)
  const rest = Math.max((online.total ?? 0) - shown.length, 0)
  const anybody = (online.total ?? 0) > 0

  return (
    <Heading>
      <div className="flex items-center gap-3">
        {anybody ? (
          <div className="relative size-11 shrink-0" aria-hidden={shown.length === 0}>
            {shown[0] ? (
              <span className="absolute left-1/2 top-0 -translate-x-1/2 rounded-md ring-2 ring-background">
                <MinecraftHead mcUuid={shown[0].uuid ?? ""} baseUrl={base} size="size-6" rounded="rounded-md" />
              </span>
            ) : null}
            {shown[1] ? (
              <span className="absolute bottom-0 left-0 rounded-md ring-2 ring-background">
                <MinecraftHead mcUuid={shown[1].uuid ?? ""} baseUrl={base} size="size-6" rounded="rounded-md" />
              </span>
            ) : null}
            {shown[2] ? (
              <span className="absolute bottom-0 right-0 rounded-md ring-2 ring-background">
                <MinecraftHead mcUuid={shown[2].uuid ?? ""} baseUrl={base} size="size-6" rounded="rounded-md" />
              </span>
            ) : null}
            {rest > 0 ? (
              <span
                className="absolute bottom-0 right-0 flex size-6 translate-x-1.5 translate-y-1 items-center justify-center rounded-md bg-secondary text-badge font-medium tabular-nums text-foreground ring-2 ring-background"
                role="img"
                aria-label={t("steward.network.more", { count: rest })}
              >
                +{count(rest)}
              </span>
            ) : null}
          </div>
        ) : null}
        <p className="flex items-baseline gap-1.5">
          <span className="text-figure font-semibold tnum">{number}</span>
          <span className="text-sm text-muted-foreground">{word}</span>
        </p>
      </div>
      <Where online={online} />
    </Heading>
  )
}

export function OnlineFigure({ online }: { online: Online }) {
  const base = useAvatarBaseUrl().data
  const { number, word } = said(online.total)
  return (
    <Heading>
      <div className="flex min-w-0 items-end gap-3">
        <p className="flex flex-col">
          <span className="text-figure leading-none font-semibold tnum">{number}</span>
          <span className="mt-1 text-sm text-muted-foreground">{word}</span>
        </p>
        <div className="flex flex-col items-start gap-1 pb-0.5">
          <Stack online={online} base={base} size="size-6" />
          <Where online={online} />
        </div>
      </div>
    </Heading>
  )
}

function Heading({ children }: { children: ReactNode }) {
  return <header className="flex flex-col gap-1.5">{children}</header>
}

/** Touch- and keyboard-operable popover showing dated per-proxy counts during a proxy transfer. */
export function TransferPlayersPopover({
  proxies,
  icon = false,
}: {
  proxies: readonly ProxyPresence[]
  icon?: boolean
}) {
  if (proxies.length === 0) {
    return (
      <span className="inline-flex items-center gap-1.5 text-caption text-muted-foreground">
        {icon ? <TERM_ICON.people aria-hidden className="size-3.5" /> : null}
        {t("steward.overview.players-transferring")}
      </span>
    )
  }
  return (
    <Popover>
      <PopoverTrigger asChild>
        <Button
          type="button"
          variant="ghost"
          size="sm"
          data-service-players=""
          data-transfer-players=""
          className="text-caption font-normal text-muted-foreground"
        >
          {icon ? <TERM_ICON.people aria-hidden className="text-muted-foreground" /> : null}
          <span>{t("steward.overview.players-transferring")}</span>
        </Button>
      </PopoverTrigger>
      <PopoverContent align="end" className="flex w-72 flex-col gap-2 p-3">
        <ul className="flex flex-col gap-1.5 text-caption">
          {proxies.map((entry) => (
            <li key={entry.service} className="flex flex-col gap-0.5">
              <div className="flex items-center justify-between gap-3">
                <span className="text-muted-foreground">{serviceTitle(entry.service)}</span>
                <span className="font-medium text-foreground tnum">
                  {count(entry.players)} ({dateTime(entry.observedAt)})
                </span>
              </div>
              {entry.pendingHandshakes > 0 ? (
                <span className="text-badge text-muted-foreground">
                  {t("steward.router.pending-handshakes", { count: entry.pendingHandshakes })}
                </span>
              ) : null}
            </li>
          ))}
        </ul>
      </PopoverContent>
    </Popover>
  )
}

/**
 * The service's player count beside its title. It opens the players and, for the proxy, the count per server.
 * A service that reports no players shows nothing, and Network or expired player-carrying services show unavailable.
 */
export function ServicePlayers({ name }: { name: string }) {
  const service = useService(name)
  const network = useOnline()
  const base = useAvatarBaseUrl().data
  const proxy = name === "proxy"
  const now = useDeadlineClock([service.data?.playersExpiresAt])

  if (proxy) {
    if (network.pending && service.isPending) return <SkeletonText className="w-16 text-caption" />
    if (network.mode === "transfer") {
      return <TransferPlayersPopover proxies={network.proxies ?? []} icon />
    }
    if (network.total === undefined) {
      return (
        <span className="inline-flex items-center gap-1.5 text-caption text-muted-foreground">
          <TERM_ICON.people aria-hidden className="size-3.5" />
          {t("steward.overview.players-unreported")}
        </span>
      )
    }
    return <ServicePlayersPopover total={network.total} servers={network.servers} roster={network.roster} base={base} />
  }

  if (service.isPending) return <SkeletonText className="w-16 text-caption" />
  const rawTotal = service.data?.players
  const exp = parseDeadline(service.data?.playersExpiresAt)
  const expired = exp !== null && now >= exp
  if (rawTotal === undefined) return null
  if (expired) {
    return (
      <span className="inline-flex items-center gap-1.5 text-caption text-muted-foreground">
        <TERM_ICON.people aria-hidden className="size-3.5" />
        {t("steward.overview.players-unreported")}
      </span>
    )
  }
  return <ServicePlayersPopover total={rawTotal} servers={[]} roster={service.data?.roster ?? []} base={base} />
}

function ServicePlayersPopover({
  total,
  servers,
  roster,
  base,
}: {
  total: number
  servers: Array<{ service: string; players: number }>
  roster: OnlinePlayer[]
  base: string | undefined
}) {
  const word = t("steward.network.players-online", { count: total })
  return (
    <Popover>
      <PopoverTrigger asChild>
        <Button
          type="button"
          variant="ghost"
          size="sm"
          data-service-players=""
          className="text-label font-medium text-foreground"
        >
          <TERM_ICON.people aria-hidden className="text-muted-foreground" />
          <span className="tnum">{count(total)}</span>
          <span className="font-normal text-muted-foreground">{word}</span>
        </Button>
      </PopoverTrigger>
      <PopoverContent align="start" className="flex w-64 flex-col gap-3 p-3">
        {servers.length > 0 ? (
          <ul className="flex flex-col gap-1 text-caption">
            {servers.map((row) => (
              <li key={row.service} className="flex items-center justify-between gap-3">
                <span className="text-muted-foreground">{serviceTitle(row.service)}</span>
                <span className="font-medium text-foreground tnum">{count(row.players)}</span>
              </li>
            ))}
          </ul>
        ) : null}
        {roster.length > 0 ? (
          <ul className="flex max-h-60 flex-col gap-1.5 overflow-y-auto">
            {roster.map((player, index) => (
              <li key={player.uuid ?? player.name ?? index} className="flex min-w-0 items-center gap-2 text-label">
                <MinecraftHead mcUuid={player.uuid ?? ""} baseUrl={base} size="size-5" rounded="rounded-sm" />
                <span className="truncate">{player.name ?? t("steward.network.no-name")}</span>
              </li>
            ))}
          </ul>
        ) : (
          <p className="text-caption text-muted-foreground">
            {total === 0 ? t("steward.router.nobody") : t("steward.network.no-roster")}
          </p>
        )}
      </PopoverContent>
    </Popover>
  )
}
