/** Discord bot and Steward platform settings topics. */
import type { SettingsTopic } from "@/lib/settings-registry/types"

/** Platform topics listed under a service Settings tab. */
export const PLATFORM_SERVICE_TOPICS: readonly SettingsTopic[] = [
  {
    id: "discord-access",
    service: "discord-bot",
    section: "service",
    title: "steward.settings-kit.topic-discord-access",
    source: "components/steward/settings-topics/discord-access.tsx",
    fieldOwners: {
      "discord-bot/bot": {
        "steward-url": "provisioning",
      },
    },
    fields: {
      "discord-bot/access": [
        "role-names.access",
        "role-names.donor",
        "role-names.admin",
        "channels.admin",
        "languages.*.tag",
        "languages.*.role-name",
        "languages.*.link-channel",
        "languages.*.hunger-games-channel",
        "languages.*.status-channel",
        "languages.*.announcement-channel",
        "languages.*.category",
        "languages.*.rules-channel",
        "languages.*.emoji",
        "payment.request-ttl-hours",
        "expiry-reminder-lead-days",
        "role-reconcile-interval-minutes",
        "link-code-attempts-per-hour",
      ],
      "discord-bot/bot": ["steward-url"],
    },
  },
  {
    id: "discord-onboarding",
    service: "discord-bot",
    section: "service",
    title: "steward.settings-kit.topic-discord-onboarding",
    source: "components/steward/settings-topics/discord-onboarding.tsx",
    fields: {
      "discord-bot/onboarding": [
        "channel",
        "change-language-channel",
        "lock",
        "lock-role",
        "countries.*.key",
        "countries.*.name",
        "countries.*.zone",
        "countries.*.language",
        "countries.*.emoji",
        "countries.*.glyph",
      ],
    },
  },
  {
    id: "steward-web",
    service: "steward",
    section: "service",
    owner: "provisioning",
    title: "steward.settings-kit.topic-steward-web",
    source: "components/steward/settings-topics/steward-web.tsx",
    fields: {
      "steward/web": [
        "public-url",
        "discord.client-id",
        "discord.guild-id",
        "discord.root-id",
        "session-days",
        "avatars.minecraft-head-base-url",
        "webauthn.relying-party-id",
        "web-push.public-key",
        "web-push.subject",
        "google-drive.client-id",
      ],
    },
  },
  {
    id: "steward-agent",
    service: "steward",
    section: "service",
    owner: "provisioning",
    title: "steward.settings-kit.topic-steward-agent",
    source: "components/steward/settings-topics/steward-agent.tsx",
    fields: {
      "steward/steward": ["http-timeout-seconds"],
      "steward-agent/runs": ["http-timeout-seconds", "download-timeout-seconds", "bootstrap", "mojang-assets"],
    },
  },
]

/** Platform topics hosted on their own operational pages. */
export const PLATFORM_HOME_TOPICS: readonly SettingsTopic[] = [
  {
    id: "backup-policy",
    service: "steward",
    section: "service",
    home: "backups",
    title: "steward.settings-kit.topic-backup-policy",
    source: "components/steward/settings-topics/backup-policy.tsx",
    fieldOwners: {
      "network/backup": {
        "database-service": "provisioning",
      },
    },
    fields: {
      "network/backup": [
        "at",
        "days",
        "retention.daily",
        "retention.weekly",
        "retention.monthly",
        "retention.collapse-after-days",
        "database-service",
        "budget-percent",
        "keep-free-percent",
        "patience-minutes",
      ],
    },
  },
  {
    id: "updates",
    service: "steward",
    section: "service",
    home: "updates",
    title: "steward.settings-kit.steward-updates",
    source: "components/steward/settings-topics/update-schedule.tsx",
    fields: {
      "steward/steward": ["update.at", "update.days"],
    },
  },
  {
    id: "alerts",
    service: "steward",
    section: "service",
    home: "journal",
    title: "steward.settings-kit.topic-alerts",
    source: "components/steward/settings-topics/alerts.tsx",
    fields: {
      "steward/alerts": ["disk-percent", "memory-percent", "backup-age-hours"],
    },
  },
]
