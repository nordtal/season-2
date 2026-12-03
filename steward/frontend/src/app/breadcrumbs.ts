import { useRouterState } from "@tanstack/react-router"
import { useEffect } from "react"

import type { Person } from "@/lib/api"
import { useNpcDraft } from "@/lib/npc-drafts"
import { usePerson } from "@/lib/queries"
import { useNpcs } from "@/lib/queries-npcs"
import { t } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"
import { personName } from "@/pages/access-person"

export type Crumb = { label: string; href: string; search?: Record<string, string> }

/** Any segment outside this set is a service name, shown as the service is called below `services`. */
const SECTIONS = new Set([
  "network",
  "services",
  "npcs",
  "translations",
  "announcements",
  "users",
  "payments",
  "operations",
  "runs",
  "updates",
  "backups",
  "journal",
  "system",
  "account",
])

function readable(segment: string) {
  try {
    return decodeURIComponent(segment)
  } catch {
    return segment
  }
}

/** The Discord id a user's page carries in its path. */
function personId(pathname: string): string | undefined {
  return /^\/users\/([^/]+)$/.exec(pathname)?.[1]
}

/** The NPC id an editor page carries in its path. */
function npcId(pathname: string): string | undefined {
  return /^\/npcs\/([^/]+)$/.exec(pathname)?.[1]
}

/** How the page below a section that lists runs names the run in its path. */
function runLabel(section: string | undefined, segment: string): string | undefined {
  if (section === "runs" || section === "updates" || section === "backups")
    return t("steward.operations.run", { id: segment })
  return undefined
}

/**
 * A user's page is named after the user once `people` holds them, by the id in its path until then, and as nobody when
 * the loaded `people` lack the id.
 */
export function breadcrumbsFor(pathname: string, people?: Person[], npc?: string): Crumb[] {
  const segments = pathname.split("/").filter(Boolean)
  const crumbs: Crumb[] = [{ label: t("steward.shell.page", { page: "overview" }), href: "/" }]
  let href = ""
  let section: string | undefined
  for (const segment of segments) {
    href += `/${segment}`
    const known = SECTIONS.has(segment)
    if (segment === "runs" && href === "/runs") {
      crumbs.push({
        label: t("steward.shell.page", { page: "operations" }),
        href: "/operations",
        search: { tab: "runs" },
      })
      section = segment
      continue
    }
    crumbs.push({
      label: known
        ? t("steward.shell.page", { page: segment })
        : (runLabel(section, segment) ??
          (section === "services" ? serviceTitle(readable(segment)) : readable(segment))),
      href,
    })
    section = known ? segment : undefined
  }
  const id = personId(pathname)
  if (id !== undefined && people) {
    const person = people.find((candidate) => candidate.discordId === id)
    crumbs[crumbs.length - 1].label = person ? personName(person) : t("steward.people.unknown-person")
  }
  const openNpc = npcId(pathname)
  if (openNpc !== undefined) {
    crumbs[crumbs.length - 1].label = npc ?? t("steward.npcs.unnamed")
  }
  return crumbs
}

/** The name of the NPC a path opens: its draft's where the browser holds one, the published one's otherwise. */
function useNpcName(id: string | undefined): string | undefined {
  const draft = useNpcDraft(id ?? "")
  const npcs = useNpcs(id !== undefined)
  if (id === undefined) return undefined
  const npc = draft?.npc ?? npcs.data?.find((view) => view.npc.id === id)?.npc
  return npc === undefined ? undefined : npc.name.en.trim() || npc.name.de.trim() || t("steward.npcs.unnamed")
}

export function useCrumbs(): Crumb[] {
  const pathname = useRouterState({ select: (state) => state.location.pathname })
  const openPerson = personId(pathname)
  const person = usePerson(openPerson ?? "", openPerson !== undefined)
  const npc = useNpcName(npcId(pathname))
  const resolved = person.data === undefined ? undefined : person.data === null ? [] : [person.data.person]
  return breadcrumbsFor(pathname, resolved, npc)
}

/** The brand `index.html` names the tab with, which the overview keeps. */
const BRAND = document.title

/** Names the browser tab after the deepest crumb, so every open page reads apart. */
export function useDocumentTitle(crumbs: Crumb[]) {
  const title = crumbs.length > 1 ? crumbs[crumbs.length - 1].label : BRAND
  useEffect(() => {
    document.title = title
  }, [title])
}
