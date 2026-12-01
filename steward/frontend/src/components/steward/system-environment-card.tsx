import { Panel } from "@/components/steward/panel"
import { QueryState } from "@/components/steward/query-state"
import { StatusBadge } from "@/components/steward/status"
import type { SystemEnvironment } from "@/lib/api"
import { useSystemEnvironment } from "@/lib/queries"

const SECRET_ROWS: readonly { key: keyof SystemEnvironment; label: string; required?: boolean }[] = [
  { key: "discordClientSecretConfigured", label: "Discord OAuth client secret", required: true },
  { key: "totpKeyConfigured", label: "Authenticator app key", required: true },
  { key: "backupKeyConfigured", label: "Backup encryption key" },
  { key: "planeBackupTokenConfigured", label: "Plane backup token" },
  { key: "googleDriveClientSecretConfigured", label: "Google Drive client secret" },
  { key: "webPushPrivateKeyConfigured", label: "Web Push private key" },
  { key: "agentTokenConfigured", label: "Steward agent token", required: true },
  { key: "bunqTokenConfigured", label: "bunq API token" },
]

/** Read-only deploy constants and configured status for environment-only secrets. */
export function SystemEnvironmentCard() {
  const query = useSystemEnvironment()
  return (
    <Panel title="Environment">
      <QueryState query={query} rows={4}>
        {(env) =>
          env ? (
            <div className="flex flex-col gap-4">
              <dl className="grid grid-cols-1 gap-3 sm:grid-cols-3">
                <div className="flex flex-col gap-0.5">
                  <dt className="text-caption text-muted-foreground">HTTP port</dt>
                  <dd className="font-mono text-label text-foreground tnum">{env.port}</dd>
                </div>
                <div className="flex flex-col gap-0.5">
                  <dt className="text-caption text-muted-foreground">Agent endpoint</dt>
                  <dd className="truncate font-mono text-label text-foreground">{env.agentUrl}</dd>
                </div>
                <div className="flex flex-col gap-0.5">
                  <dt className="text-caption text-muted-foreground">bunq endpoint</dt>
                  <dd className="truncate font-mono text-label text-foreground">{env.bunqUrl}</dd>
                </div>
              </dl>
              <div className="grid grid-cols-1 gap-x-8 gap-y-2 border-t border-border pt-3 sm:grid-cols-2">
                {SECRET_ROWS.map((row) => {
                  const configured = env[row.key] === true
                  return (
                    <div key={row.key} className="flex items-center justify-between gap-2 text-label">
                      <span className="truncate text-foreground">{row.label}</span>
                      <StatusBadge tone={configured ? "ok" : row.required ? "down" : "idle"}>
                        {configured ? "Configured" : "Not set"}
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
