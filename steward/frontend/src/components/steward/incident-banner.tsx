import { Link, useNavigate } from "@tanstack/react-router"

import { AskThenAct } from "@/components/steward/ask-then-act"
import { QueryState } from "@/components/steward/query-state"
import { RecreateButton } from "@/components/steward/recreate"
import { Hint } from "@/components/steward/status"
import { TERM_ICON } from "@/components/steward/term-icons"
import { Button } from "@/components/ui/button"
import { alertParts } from "@/lib/alerts"
import type { Alert } from "@/lib/api"
import { useRollback, useServiceIncident } from "@/lib/queries"
import { useRunLock } from "@/lib/run-lock"
import { runPath } from "@/lib/run-path"
import { message, t } from "@/lib/texts"
import { useLogStream } from "@/lib/use-log-stream"
import { serviceTitle } from "@/lib/words"
import { AskButton } from "@/pages/operations"

export function IncidentBanner({
  name,
  alerts,
  compact = false,
  operationalLabel,
  onOpenOperational,
}: {
  name: string
  alerts: Alert[]
  compact?: boolean
  operationalLabel?: string
  onOpenOperational?: () => void
}) {
  if (compact) {
    return (
      <CompactIncidentSummary
        alerts={alerts}
        operationalLabel={operationalLabel}
        onOpenOperational={onOpenOperational}
      />
    )
  }
  return <FullIncidentBanner name={name} alerts={alerts} />
}

function CompactIncidentSummary({
  alerts,
  operationalLabel,
  onOpenOperational,
}: {
  alerts: Alert[]
  operationalLabel?: string
  onOpenOperational?: () => void
}) {
  const first = alerts[0] ? alertParts(alerts[0]).title : undefined
  return (
    <section
      aria-label={t("steward.service-page.incident")}
      data-incident-summary="compact"
      className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-warning/40 bg-card px-3 py-2 text-sm"
    >
      <div className="flex min-w-0 flex-wrap items-center gap-x-2 gap-y-0.5">
        <TERM_ICON.warning className="size-4 shrink-0 text-warning" aria-hidden />
        <span className="font-semibold">{t("steward.service-page.incident")}</span>
        {first ? <span className="min-w-0 truncate text-muted-foreground">{first}</span> : null}
      </div>
      {onOpenOperational ? (
        <Button type="button" variant="outline" size="xs" onClick={onOpenOperational}>
          {operationalLabel ?? t("steward.service-page.console")}
        </Button>
      ) : null}
    </section>
  )
}

function FullIncidentBanner({ name, alerts }: { name: string; alerts: Alert[] }) {
  const incident = useServiceIncident(name)
  const failed = incident.data?.failed
  const versions = incident.data?.rollback ?? []
  const diagnostics =
    failed?.steps
      .filter((step) => step.outcome === "FAILED" && (step.service === name || !step.service))
      .flatMap((step) => step.lines.map((line) => message(line)))
      .slice(-12) ?? []
  const logs = useLogStream(name, 12, false)
  const tail = [...diagnostics, ...logs.entries.filter((entry) => entry.kind === "line").map((entry) => entry.text)]
  const rollback = useRollback()
  const navigate = useNavigate()
  const lock = useRunLock()

  return (
    <section
      aria-label={t("steward.service-page.incident")}
      className="flex flex-col gap-3 rounded-md border border-warning/40 bg-card p-4"
    >
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <h2 className="flex items-center gap-2 font-semibold">
            <TERM_ICON.warning className="size-4 text-warning" aria-hidden />
            {t("steward.service-page.incident")}
          </h2>
          {alerts.map((alert) => {
            const { title, detail } = alertParts(alert)
            return (
              <div key={`${alert.type}:${alert.subject}:${alert.title.key}`} className="text-sm">
                <p>{title}</p>
                {detail ? <p className="text-muted-foreground">{detail}</p> : null}
              </div>
            )
          })}
        </div>
        <div className="flex flex-wrap gap-2">
          <AskButton kind="START" services={[name]} variant="default" size="sm" />
          {failed && versions.length > 0 ? (
            <AskThenAct
              trigger={
                <Hint tip={lock.title}>
                  <Button size="sm" variant="outline" disabled={lock.locked}>
                    {t("steward.service-page.rollback")}
                  </Button>
                </Hint>
              }
              title={t("steward.service-page.rollback")}
              description={t("steward.service-page.rollback-warning", { service: serviceTitle(name) })}
              action={t("steward.service-page.rollback")}
              act={async () => {
                const run = await rollback.mutateAsync({ run: failed.id, service: name })
                await navigate(runPath(run))
              }}
            >
              <ul className="text-sm text-muted-foreground">
                {versions.map((change) => (
                  <li key={change.artefact}>
                    {change.artefact} {change.to} → {change.from}
                  </li>
                ))}
              </ul>
            </AskThenAct>
          ) : incident.isPending ? null : (
            <RecreateButton service={name} size="sm" />
          )}
        </div>
      </div>
      <QueryState query={incident} rows={1}>
        {({ failed: run }) =>
          run ? (
            <p className="text-sm">
              {t("steward.service-page.last-failed-run")}{" "}
              <Link className="underline underline-offset-2" {...runPath(run)}>
                {t("steward.operations.run", { id: String(run.id) })}
              </Link>
            </p>
          ) : null
        }
      </QueryState>
      <div>
        <h3 className="text-sm font-medium">{t("steward.service-page.diagnostic-tail")}</h3>
        {tail.length ? (
          <pre className="max-h-40 overflow-auto whitespace-pre-wrap break-words rounded bg-muted p-2 text-xs">
            {tail.join("\n")}
          </pre>
        ) : (
          <p className="text-sm text-muted-foreground">{t("steward.service-page.diagnostic-unavailable")}</p>
        )}
      </div>
    </section>
  )
}
