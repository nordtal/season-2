import { TERM_ICON, type Glyph } from "@/components/steward/term-icons"
import type { LinkProps } from "@tanstack/react-router"

import { serviceGlyph } from "@/components/steward/service-name"
import type { Service } from "@/lib/api"
import { useServices } from "@/lib/queries"
import { serviceTitle } from "@/lib/words"
import { t } from "@/lib/texts"

/** A route missing here is unreachable from the sidebar. */

export type NavEntry = {
  id: string
  label: string
  note: string
  icon: Glyph
  /** Compose service name when this entry shows a live health dot. */
  service?: string
  /** Two-key `g <letter>` navigation chord registered in the shortcut registry. */
  shortcut?: string
  keywords?: string[]
} & (
  | { to: "/services/$name"; params: { name: string } }
  | { to: Exclude<LinkProps["to"], undefined | "/services/$name">; params?: undefined }
)

export type NavGroup = {
  id: string
  label?: string
  entries: NavEntry[]
}

/** The task sidebar: top, Network (plus configured game modes), Content, People, System. */
export function navigation(services?: readonly Pick<Service, "service">[]): NavGroup[] {
  const hasHungerGames = services?.some((row) => row.service === "hunger-games") ?? false
  const hasDiscordBot = services === undefined || services.some((row) => row.service === "discord-bot")
  return [
    {
      id: "top",
      entries: [
        {
          id: "overview",
          label: t("steward.shell.page", { page: "overview" }),
          to: "/",
          note: t("steward.shell.note", { page: "overview" }),
          icon: TERM_ICON.overview,
          shortcut: "g o",
          keywords: ["home", "dashboard", "health", "overview", "status"],
        },
        {
          id: "journal",
          label: t("steward.shell.page", { page: "journal" }),
          to: "/journal",
          note: t("steward.shell.note", { page: "journal" }),
          icon: TERM_ICON.journal,
          shortcut: "g j",
          keywords: [
            "audit",
            "history",
            "trail",
            "log",
            "alert",
            "alerts",
            "thresholds",
            "issue",
            "problem",
            "warning",
            "down",
            "run",
          ],
        },
      ],
    },
    {
      id: "network",
      label: t("steward.shell.page", { page: "network" }),
      entries: [
        {
          id: "network",
          label: t("steward.shell.page", { page: "network" }),
          to: "/network",
          note: t("steward.shell.note", { page: "network" }),
          icon: serviceGlyph("proxy"),
          service: "proxy",
          shortcut: "g n",
          keywords: ["proxy", "gate", "router", "season", "launch", "maintenance", "game mode", "queue"],
        },
        {
          id: "service-smp",
          label: serviceTitle("smp"),
          to: "/services/$name",
          params: { name: "smp" },
          note: t("steward.shell.service-note", { name: serviceTitle("smp") }),
          icon: serviceGlyph("smp"),
          service: "smp",
          shortcut: "g m",
          keywords: ["smp", "survival", "console", "plugins", "settings"],
        },
        ...(hasHungerGames
          ? [
              {
                id: "service-hunger-games",
                label: serviceTitle("hunger-games"),
                to: "/services/$name" as const,
                params: { name: "hunger-games" },
                note: t("steward.shell.service-note", { name: serviceTitle("hunger-games") }),
                icon: serviceGlyph("hunger-games"),
                service: "hunger-games",
                shortcut: "g h",
                keywords: ["hunger games", "hunger-games", "hg", "event", "console", "plugins", "settings"],
              },
            ]
          : []),
        {
          id: "service-limbo",
          label: serviceTitle("limbo"),
          to: "/services/$name",
          params: { name: "limbo" },
          note: t("steward.shell.service-note", { name: serviceTitle("limbo") }),
          icon: serviceGlyph("limbo"),
          service: "limbo",
          shortcut: "g l",
          keywords: ["limbo", "waiting", "console", "plugins", "settings"],
        },
        ...(hasDiscordBot
          ? [
              {
                id: "service-discord-bot",
                label: serviceTitle("discord-bot"),
                to: "/services/$name" as const,
                params: { name: "discord-bot" },
                note: t("steward.shell.service-note", { name: serviceTitle("discord-bot") }),
                icon: serviceGlyph("discord-bot"),
                service: "discord-bot",
                shortcut: "g d",
                keywords: ["discord", "discord-bot", "bot", "console", "settings"],
              },
            ]
          : []),
      ],
    },
    {
      id: "content",
      label: t("steward.shell.page", { page: "content" }),
      entries: [
        {
          id: "npcs",
          label: t("steward.shell.page", { page: "npcs" }),
          to: "/npcs",
          note: t("steward.shell.note", { page: "npcs" }),
          icon: TERM_ICON.npc,
          shortcut: "g c",
          keywords: ["npc", "npcs", "dialogue", "figure", "skin", "character", "villager"],
        },
        {
          id: "translations",
          label: t("steward.shell.page", { page: "translations" }),
          to: "/translations",
          note: t("steward.shell.note", { page: "translations" }),
          icon: TERM_ICON.translations,
          shortcut: "g t",
          keywords: ["translations", "texts", "messages", "language", "wording", "german"],
        },
        {
          id: "announcements",
          label: t("steward.shell.page", { page: "announcements" }),
          to: "/announcements",
          note: t("steward.shell.note", { page: "announcements" }),
          icon: TERM_ICON.announcement,
          shortcut: "g w",
          keywords: ["announcements", "discord", "broadcast", "templates", "drafts", "schedule"],
        },
      ],
    },
    {
      id: "people",
      label: t("steward.shell.page", { page: "people" }),
      entries: [
        {
          id: "users",
          label: t("steward.shell.page", { page: "users" }),
          to: "/users",
          note: t("steward.shell.note", { page: "users" }),
          icon: TERM_ICON.people,
          shortcut: "g a",
          keywords: ["users", "access", "whitelist", "roles", "accounts", "players", "discord", "link"],
        },
        {
          id: "payments",
          label: t("steward.shell.page", { page: "payments" }),
          to: "/payments",
          note: t("steward.shell.note", { page: "payments" }),
          icon: TERM_ICON.payments,
          shortcut: "g p",
          keywords: ["bunq", "contribution", "money", "payments", "prices"],
        },
      ],
    },
    {
      id: "system",
      label: t("steward.shell.page", { page: "system" }),
      entries: [
        {
          id: "operations",
          label: t("steward.shell.page", { page: "operations" }),
          to: "/operations",
          note: t("steward.shell.note", { page: "operations" }),
          icon: TERM_ICON.update,
          shortcut: "g u",
          keywords: [
            "operations",
            "update",
            "runs",
            "drift",
            "restart",
            "backup",
            "archive",
            "retention",
            "schedule",
            "storage",
            "offsite",
            "restore",
          ],
        },
        {
          id: "system",
          label: t("steward.shell.page", { page: "system" }),
          to: "/system",
          note: t("steward.shell.note", { page: "system" }),
          icon: TERM_ICON.service,
          shortcut: "g s",
          keywords: ["system", "caddy", "steward", "steward-agent", "steward-bunq", "postgres", "settings", "index"],
        },
      ],
    },
  ]
}

export function useNavigation(): NavGroup[] {
  const services = useServices()
  return navigation(services.data?.services)
}

/** Resolves a TanStack Router path template and its params into a concrete pathname. */
export function resolveHref(to: string, params?: Record<string, string>): string {
  if (!params) return to
  return Object.entries(params).reduce((path, [key, value]) => path.replace(`$${key}`, encodeURIComponent(value)), to)
}

/** Returns true when `pathname` equals `href` or sits under `href/`. */
export function pathMatches(pathname: string, href: string): boolean {
  if (href === "/") return pathname === "/"
  return pathname === href || pathname.startsWith(`${href}/`)
}
