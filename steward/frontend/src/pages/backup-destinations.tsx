import { useEffect, useRef } from "react"
import { useNavigate, useSearch } from "@tanstack/react-router"
import { toast } from "sonner"

import { type BackupAccount, type BackupDestinations, type BackupSeries } from "@/lib/api"
import { notify } from "@/lib/notify"
import { bytes } from "@/lib/format"
import {
  useAlerts,
  useBackupDestinations,
  useChooseBackupAccount,
  useConnectGoogle,
  useDisconnectBackupAccount,
  useRecoveryFile,
} from "@/lib/queries"
import { alertsForBackups, currentAlerts } from "@/lib/alerts"
import { t } from "@/lib/texts"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { Panel } from "@/components/steward/panel"
import { Empty, QueryState, SkeletonText } from "@/components/steward/query-state"
import { AlertCue, StatusBadge } from "@/components/steward/status"
import { When } from "@/components/steward/when"
import { Button } from "@/components/ui/button"
import { Label } from "@/components/ui/label"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"

/** The select's value for no account, because a select item cannot have an empty value. */
const NONE = "none"

const RESULTS = ["connected", "declined", "expired", "unconfigured", "failed"] as const

/**
 * The Google accounts the backups copy to, and where each series copies. A secret is never drawn.
 */
export function BackupDestinationsPanel() {
  const destinations = useBackupDestinations()
  const alerts = useAlerts()
  const offsiteAlerts = alertsForBackups(currentAlerts(alerts), "offsite")
  useGoogleResult()

  return (
    <Panel
      title={t("steward.backups.copies")}
      action={offsiteAlerts.length > 0 ? <AlertCue alerts={offsiteAlerts} /> : undefined}
    >
      <QueryState query={destinations}>
        {(answer) =>
          !answer ? (
            <SkeletonText width="long" />
          ) : !answer.offered ? (
            <Empty
              title={t("steward.backups.copies-unconfigured")}
              note={t("steward.backups.copies-unconfigured-note")}
            />
          ) : (
            <Destinations destinations={answer} />
          )
        }
      </QueryState>
    </Panel>
  )
}

/** Names the outcome of a consent the callback sent back, once, and drops it from the address. */
function useGoogleResult() {
  const search: { google?: unknown } = useSearch({ strict: false })
  const navigate = useNavigate()
  const shown = useRef(false)
  const result = RESULTS.find((known) => known === search.google)

  useEffect(() => {
    if (!result || shown.current) return
    shown.current = true
    const text = t("steward.backups.google-result", { result })
    if (result === "connected") toast.success(text)
    else toast.error(text)
    void navigate({ to: "/operations", search: { tab: "storage" }, replace: true })
  }, [result, navigate])
}

function Destinations({ destinations }: { destinations: BackupDestinations }) {
  const connected = destinations.accounts.filter((account) => account.connected)
  const showSeries =
    connected.length > 0 ||
    destinations.series.some((series) => series.accountId !== undefined || series.lastError !== undefined)
  return (
    <div className="flex flex-col gap-6">
      {showSeries ? (
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          {destinations.series.map((series) => (
            <SeriesCopy key={series.series} series={series} accounts={connected} />
          ))}
        </div>
      ) : null}
      <Accounts destinations={destinations} />
    </div>
  )
}

function SeriesCopy({ series, accounts }: { series: BackupSeries; accounts: BackupAccount[] }) {
  const choose = useChooseBackupAccount()
  const id = `copy-${series.series}`

  return (
    <div className="flex flex-col gap-2">
      <Label htmlFor={id}>{t("steward.backups.series", { series: series.series })}</Label>
      <Select
        value={series.accountId ?? NONE}
        disabled={choose.isPending}
        onValueChange={(value) =>
          choose
            .mutateAsync({ series: series.series, accountId: value === NONE ? null : value })
            .then(() => notify.saved(t("steward.backups.destination-saved")))
            .catch((failure: unknown) => notify.failed(failure))
        }
      >
        <SelectTrigger id={id} className="w-full">
          <SelectValue />
        </SelectTrigger>
        <SelectContent>
          <SelectItem value={NONE}>{t("steward.backups.no-account")}</SelectItem>
          {accounts.map((account) => (
            <SelectItem key={account.id} value={account.id}>
              {account.email}
            </SelectItem>
          ))}
        </SelectContent>
      </Select>
      <CopyState series={series} />
    </div>
  )
}

function CopyState({ series }: { series: BackupSeries }) {
  if (!series.accountId) return null
  const verified = series.verified
  return (
    <div className="flex flex-col gap-2 text-caption text-muted-foreground">
      <div className="flex flex-wrap items-center gap-2">
        {verified ? (
          <>
            <StatusBadge tone="ok">{t("steward.backups.drive-verified")}</StatusBadge>
            <When at={verified.verifiedAt} />
            <a
              href={`https://drive.google.com/drive/folders/${encodeURIComponent(verified.folderId)}`}
              target="_blank"
              rel="noopener noreferrer"
              className="text-primary-text underline-offset-4 hover:underline"
            >
              {t("steward.backups.open-drive-folder")}
            </a>
          </>
        ) : (
          <StatusBadge tone="idle">{t("steward.backups.drive-unverified")}</StatusBadge>
        )}
      </div>
      {verified && verified.files.length > 0 ? (
        <ul className="flex flex-col gap-1 border-t border-border pt-2">
          {verified.files.map((file) => (
            <li key={file.driveFileId} className="flex items-baseline justify-between gap-2">
              <code className="min-w-0 font-mono text-caption text-foreground break-all">{file.name}</code>
              <span className="shrink-0 tnum">{bytes(file.bytes)}</span>
            </li>
          ))}
        </ul>
      ) : null}
      {series.lastError ? (
        <p className="text-destructive-text">
          {t("steward.backups.copy-failed")} {series.lastFailedAt ? <When at={series.lastFailedAt} /> : null}:{" "}
          {series.lastError}
        </p>
      ) : null}
    </div>
  )
}

function Accounts({ destinations }: { destinations: BackupDestinations }) {
  const connect = useConnectGoogle()

  return (
    <div className="flex flex-col gap-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="text-subhead text-foreground">{t("steward.backups.accounts")}</h3>
        <Button
          variant="outline"
          disabled={connect.isPending}
          onClick={() =>
            connect
              .mutateAsync()
              .then((start) => window.location.assign(start.authorizeUrl))
              .catch((failure: unknown) => notify.failed(failure))
          }
        >
          {t("steward.backups.connect")}
        </Button>
      </div>
      {destinations.accounts.length === 0 ? (
        <p className="text-body text-muted-foreground">{t("steward.backups.no-accounts")}</p>
      ) : (
        <ul className="flex flex-col divide-y divide-border">
          {destinations.accounts.map((account) => (
            <Account key={account.id} account={account} destinations={destinations} />
          ))}
        </ul>
      )}
      <p className="text-caption text-muted-foreground">{t("steward.backups.recovery-note")}</p>
    </div>
  )
}

function Account({ account, destinations }: { account: BackupAccount; destinations: BackupDestinations }) {
  const repositories = destinations.repositories.filter((repository) => repository.accountId === account.id)

  return (
    <li className="flex flex-col gap-2 py-3 sm:flex-row sm:items-start sm:justify-between">
      <div className="flex min-w-0 flex-col gap-1">
        <p className="text-body font-medium break-all">{account.email}</p>
        <p className="text-caption text-muted-foreground">
          {account.connected
            ? t("steward.backups.account-folder", { folder: account.folderName })
            : t("steward.backups.account-disconnected")}
        </p>
        {repositories.map((repository) =>
          repository.recoveryDownloadedAt ? (
            <p key={repository.id} className="text-caption text-muted-foreground">
              {t("steward.backups.recovery-taken", { series: repository.series })}{" "}
              <When at={repository.recoveryDownloadedAt} />
            </p>
          ) : (
            <RecoveryButton key={repository.id} accountId={account.id} series={repository.series} />
          ),
        )}
      </div>
      {account.connected ? <Disconnect account={account} /> : null}
    </li>
  )
}

function RecoveryButton({ accountId, series }: { accountId: string; series: string }) {
  const recovery = useRecoveryFile()

  return (
    <Button
      variant="link"
      className="h-auto justify-start p-0 text-caption"
      disabled={recovery.isPending}
      onClick={() =>
        recovery
          .mutateAsync({ accountId, series })
          .then((file) => save(file.name, file.text))
          .catch((failure: unknown) => notify.failed(failure))
      }
    >
      {t("steward.backups.recovery", { series })}
    </Button>
  )
}

function Disconnect({ account }: { account: BackupAccount }) {
  const disconnect = useDisconnectBackupAccount()

  return (
    <AskThenAct
      trigger={<Button variant="outline">{t("steward.backups.disconnect")}</Button>}
      title={t("steward.backups.disconnect-title", { email: account.email })}
      description={t("steward.backups.disconnect-note")}
      action={t("steward.backups.disconnect")}
      destructive
      act={() => disconnect.mutateAsync(account.id).then(() => toast.success(t("steward.backups.disconnected")))}
    />
  )
}

/** Saves the text as a file. Nothing keeps it after the download starts. */
function save(name: string, text: string) {
  const url = URL.createObjectURL(new Blob([text], { type: "text/plain" }))
  const link = document.createElement("a")
  link.href = url
  link.download = name
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 0)
}
