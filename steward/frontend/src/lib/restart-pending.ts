import { restingMode } from "@/components/steward/status"
import type { Run, Service } from "@/lib/api"
import { touches } from "@/lib/run-lock"

/** Why a service with pending restart marks cannot join a combined Recreate run. */
export type RecreateSkipReason = "agent" | "resting" | "locked"

/** One pending service excluded from a combined Recreate run together with its reason. */
export type SkippedRestartService = {
  service: Service
  reason: RecreateSkipReason
}

/** Whether `service` has at least one server-recorded change waiting for a restart. */
export function isRestartPending(service: Service | undefined): boolean {
  return service?.restartPending !== undefined
}

/** Returns every service row that currently waits for a container restart. */
export function pendingRestartServices(services: readonly Service[] | undefined): Service[] {
  return (services ?? []).filter((service) => service.restartPending !== undefined)
}

/**
 * Splits pending-restart services into those eligible for one combined Recreate run and those skipped because the
 * agent never recreates itself, the inactive mode's server rests, or an active run already owns the service.
 */
export function recreatablePendingServices(
  services: readonly Service[] | undefined,
  activeRun: Run | null,
): { eligible: Service[]; skipped: SkippedRestartService[] } {
  const eligible: Service[] = []
  const skipped: SkippedRestartService[] = []
  for (const service of pendingRestartServices(services)) {
    if (service.service === "steward-agent") {
      skipped.push({ service, reason: "agent" })
    } else if (restingMode(service)) {
      skipped.push({ service, reason: "resting" })
    } else if (activeRun !== null && touches(activeRun, service.service)) {
      skipped.push({ service, reason: "locked" })
    } else {
      eligible.push(service)
    }
  }
  return { eligible, skipped }
}
