import { Panel } from "@/components/steward/panel"
import { QueryState } from "@/components/steward/query-state"
import { StatusBadge } from "@/components/steward/status"
import type { SystemEnvironment } from "@/lib/api"
import { useSystemEnvironment } from "@/lib/queries"
import { t } from "@/lib/texts"

const SECRET_ROWS: readonly { key: keyof SystemEnvironment; label: () => string; required?: boolean }[] = [
  {
    key: "discordClientSecretConfigured",
    label: () => t("steward.settings-kit.secret-discord-client"),
    required: true,
  },
  { key: "totpKeyConfigured", label: () => t("steward.settings-kit.secret-authenticator"), required: true },
  { key: "backupKeyConfigured", label: () => t("steward.settings-kit.secret-backup") },
  { key: "planeBackupTokenConfigured", label: () => t("steward.settings-kit.secret-plane-backup") },
  { key: "googleDriveClientSecretConfigured", label: () => t("steward.settings-kit.secret-google-drive") },
  { key: "webPushPrivateKeyConfigured", label: () => t("steward.settings-kit.secret-web-push") },
  { key: "agentTokenConfigured", label: () => t("steward.settings-kit.secret-agent"), required: true },
  { key: "bunqTokenConfigured", label: () => t("steward.settings-kit.secret-bunq") },
]

/** Read-only deploy constants and configured status for environment-only secrets. */
export function SystemEnvironmentCard() {
  const query = useSystemEnvironment()
  return (
    <Panel title={t("steward.settings-kit.environment")}>
      <QueryState query={query} rows={4}>
        {(env) =>
          env ? (
            <div className="flex flex-col gap-4">
              <dl className="grid grid-cols-1 gap-3 sm:grid-cols-3">
                <div className="flex flex-col gap-0.5">
                  <dt className="text-caption text-muted-foreground">{t("steward.settings-kit.environment-port")}</dt>
                  <dd className="font-mono text-label text-foreground tnum">{env.port}</dd>
                </div>
                <div className="flex flex-col gap-0.5">
                  <dt className="text-caption text-muted-foreground">{t("steward.settings-kit.environment-agent")}</dt>
                  <dd className="truncate font-mono text-label text-foreground">{env.agentUrl}</dd>
                </div>
                <div className="flex flex-col gap-0.5">
                  <dt className="text-caption text-muted-foreground">{t("steward.settings-kit.environment-bunq")}</dt>
                  <dd className="truncate font-mono text-label text-foreground">{env.bunqUrl}</dd>
                </div>
              </dl>
              <div className="grid grid-cols-1 gap-x-8 gap-y-2 border-t border-border pt-3 sm:grid-cols-2">
                {SECRET_ROWS.map((row) => {
                  const configured = env[row.key] === true
                  return (
                    <div key={row.key} className="flex items-center justify-between gap-2 text-label">
                      <span className="truncate text-foreground">{row.label()}</span>
                      <StatusBadge tone={configured ? "ok" : row.required ? "down" : "idle"}>
                        {configured
                          ? t("steward.settings-kit.secret-configured")
                          : t("steward.settings-kit.secret-not-set")}
                      </StatusBadge>
                    </div>
                  )
                })}
              </div>
            </div>
          ) : null
        }
      </QueryState>
    </Panel>
  )
}
