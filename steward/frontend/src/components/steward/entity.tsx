import { QuestionIcon } from "@/components/ui/icons"
import type { ReactNode } from "react"
import { Link } from "@tanstack/react-router"
import { cn } from "@/lib/utils"

import { PersonIdentity } from "@/components/steward/identity"
import { Skeleton, SkeletonText } from "@/components/steward/query-state"
import type { ActorKind, PersonIdentity as ApiPersonIdentity } from "@/lib/api"
import { useAvatarBaseUrl, usePersonIdentity, useTopology } from "@/lib/queries"
import { t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"
import { ServiceIcon } from "@/components/steward/service-name"

export type EntityKind = "discord" | "minecraft" | "service"

const SNOWFLAKE = /^\d{17,20}$/
const UUID = /^[0-9a-f]{8}-?[0-9a-f]{4}-?[0-9a-f]{4}-?[0-9a-f]{4}-?[0-9a-f]{12}$/i

/** `unknown` is a valid result, not a failure. */
export function entityKind(id: string, services: readonly string[]): EntityKind | "unknown" {
  const trimmed = id.trim()
  if (SNOWFLAKE.test(trimmed)) return "discord"
  if (UUID.test(trimmed)) return "minecraft"
  if (services.includes(trimmed)) return "service"
  return "unknown"
}

export type EntityPerson = ApiPersonIdentity

export type EntityProps = {
  id?: string
  kind?: EntityKind
  /** Known person summary, or null when already looked up and absent, avoiding a lookup fetch. */
  person?: EntityPerson | null
  /** Server-resolved display name used when the lookup does not return this person. */
  fallbackName?: string
  /** Steward itself acted, such as the nightly clock. */
  system?: boolean
  interactive?: boolean
  face?: "both"
  nameMarker?: ReactNode
  className?: string
}

/** An unknown identifier shows a question mark and does not pass for a name. */
export function Entity({
  id,
  kind,
  person,
  fallbackName,
  system,
  interactive,
  face,
  nameMarker,
  className,
}: EntityProps) {
  /**
   * It looks the name up only when the identifier is neither a Discord id nor a UUID, the one case the shape cannot settle.
   */
  const byName = !system && kind === undefined && entityKind(id ?? "", []) === "unknown"
  const topology = useTopology(byName)
  const services = topology.data?.services.map((box) => box.name) ?? []
  const resolved: EntityKind | "unknown" = system ? "unknown" : (kind ?? entityKind(id ?? "", services))
  const isPerson = !system && (resolved === "discord" || resolved === "minecraft")
  const value = (id ?? "").trim()
  const lookup = usePersonIdentity(
    resolved === "minecraft" ? "minecraft" : "discord",
    value,
    isPerson && person === undefined,
  )
  const avatarBase = useAvatarBaseUrl(isPerson)

  if (system) return <PersonIdentity system className={className} />

  /**
   * While the map loads, the question mark would claim "no such service". So the component waits.
   */
  if (byName && topology.isPending) {
    return <SkeletonText width="medium" className={"text-body " + (className ?? "")} />
  }

  if (resolved === "discord" || resolved === "minecraft") {
    /**
     * While the identity lookup loads, the component would claim "nobody on record", a fact the page does not have. So it waits.
     */
    if ((person === undefined && lookup.isPending) || avatarBase.isPending) {
      return (
        <span className={"inline-flex min-w-0 items-center gap-2 " + (className ?? "")}>
          <Skeleton className="size-5 shrink-0 rounded-full" />
          <SkeletonText width="medium" className="text-body" />
        </span>
      )
    }
    const known = person !== undefined ? person : (lookup.data ?? undefined)
    return (
      <PersonIdentity
        face={face ?? (resolved === "minecraft" ? "minecraft" : "discord")}
        interactive={interactive}
        nameMarker={nameMarker}
        discordId={resolved === "discord" ? value : known?.discordId}
        discordUsername={known?.discordUsername}
        discordDisplayName={fallbackName ?? known?.discordDisplayName}
        discordAvatarUrl={known?.discordAvatarUrl}
        mcUuid={resolved === "minecraft" ? value : known?.minecraftUuid}
        mcName={known?.mcName}
        avatarBaseUrl={avatarBase.data}
        className={className}
      />
    )
  }

  if (resolved === "service") {
    const closed = (
      <>
        <ServiceIcon service={value} className="size-3 shrink-0 text-muted-foreground" />
        <span className="truncate text-body text-foreground">{serviceTitle(value)}</span>
      </>
    )
    const box = "inline-flex min-w-0 max-w-full items-center gap-1.5 " + (className ?? "")
    if (interactive === false) return <span className={box}>{closed}</span>
    return (
      <Link
        to="/services/$name"
        params={{ name: value }}
        className={box + " underline-offset-4 tap-target hover:text-primary hover:underline"}
      >
        {closed}
      </Link>
    )
  }

  return (
    <span className={"inline-flex min-w-0 max-w-full items-center gap-1.5 " + (className ?? "")} data-entity="unknown">
      <span className="inline-flex size-5 shrink-0 items-center justify-center rounded-full border border-border bg-secondary text-muted-foreground">
        <QuestionIcon aria-hidden className="size-3" />
      </span>
      <span className="truncate text-body text-muted-foreground">{value || "unknown"}</span>
    </span>
  )
}

export function Actor({
  kind,
  id,
  name,
  person,
  className,
}: {
  kind: ActorKind
  id: string
  name?: string
  person?: EntityPerson | null
  className?: string
}) {
  if (kind === "PERSON" && id)
    return <Entity id={id} kind="discord" person={person} fallbackName={name} className={className} />
  // Someone at the host's terminal, whom no record names.
  if (kind === "HOST") return <span className={cn("text-body", className)}>{t("steward.identity.host")}</span>
  if (kind === "BOT") return <Entity id="discord-bot" kind="service" className={className} />
  return <Entity system className={className} />
}
