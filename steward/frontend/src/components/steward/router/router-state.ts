import type { GateStatus, PathProof, Router } from "@/lib/api"
import { parseDeadline } from "@/lib/use-expiry"
import { choice, span, t } from "@/lib/texts"
import type { Tone } from "@/components/steward/status"

/** The waiting room's service, where the proxy holds players while the gate is shut. */
export const LIMBO = "limbo"

/** Returns whether a proxy gate status reading is still within its freshness deadline at `now`. */
export function isGateFresh(gateStatus: GateStatus | undefined, now: number): boolean {
  if (!gateStatus) return false
  const exp = parseDeadline(gateStatus.expiresAt)
  return exp !== null && now < exp
}

/** Returns whether one separated gate path proof is confirmed and unexpired at `now`. */
export function isPathFresh(path: PathProof | undefined, now: number): boolean {
  if (!path || path.state !== "CONFIRMED") return false
  const exp = parseDeadline(path.expiresAt)
  return exp === null || now < exp
}

/** Returns the concrete unavailable reason for a gate status at `now`. */
export function gateUnavailableText(gateStatus: GateStatus, now: number): string {
  const cause =
    gateStatus.proof !== "UNAVAILABLE" && !isGateFresh(gateStatus, now)
      ? "expired"
      : choice(gateStatus.detail ?? "proxy_unreported")
  return t("steward.router.gate-unavailable", { cause })
}

/** Returns a short statement of a verified hold when the release path is still fresh at `now`. */
export function observedHoldText(gateStatus: GateStatus | undefined, now: number): string | undefined {
  if (!isPathFresh(gateStatus?.paths?.release, now)) return undefined
  const hold = gateStatus?.observedHold
  if (!hold || hold === "LIVE") return undefined
  return t("steward.router.observed-hold", { hold: choice(hold) })
}

export type NowWord = "closed" | "countdown" | "waiting" | "updating" | "unavailable" | "SMP"

/**
 * The status line: where members land now, the gate in a word, why, and what holds for members without access.
 *
 * `tone` colours the gate's word, and the large word too where the gate holds members.
 */
export type Gate = {
  now: NowWord
  tone: Tone
  state?: "closed" | "wait" | "open"
  why?: string
  except: string[]
}

export function gateOf(router: Router, now: number, gateStatus?: GateStatus): Gate {
  if (gateStatus !== undefined) {
    const fresh = isGateFresh(gateStatus, now)
    if (!fresh || gateStatus.proof === "UNAVAILABLE") {
      const hold = gateStatus.proof === "UNAVAILABLE" ? observedHoldText(gateStatus, now) : undefined
      return {
        now: "unavailable",
        tone: hold ? "warn" : "idle",
        why: gateUnavailableText(gateStatus, now),
        except: hold ? [hold] : [],
      }
    }
    if (gateStatus.proof === "UPDATING") {
      return {
        now: "updating",
        tone: "warn",
        why: gateStatus.cachedPolicy ? t("steward.router.gate-cached") : t("steward.router.gate-updating"),
        except: [],
      }
    }
  }
  const confirmed = gateStatus !== undefined && gateStatus.proof === "CONFIRMED" ? gateStatus.effectiveGate : undefined
  if (confirmed === "CLOSED" || (confirmed === undefined && router.opening === "CLOSED")) {
    return {
      now: "closed",
      tone: "idle",
      why: t("steward.router.no-launch-date"),
      except: [],
    }
  }
  if (confirmed === "COUNTDOWN" || (confirmed === undefined && router.opening === "COUNTDOWN")) {
    return {
      now: "countdown",
      tone: "idle",
      state: "closed",
      why: t("steward.router.opens-at", { at: router.launch ?? "" }),
      except: [],
    }
  }
  if (confirmed === "MAINTENANCE" || (confirmed === undefined && router.maintenance)) {
    const on = router.lastMaintenance?.on
    const seconds = on ? Math.max(0, (now - new Date(on).getTime()) / 1000) : 0
    return {
      now: "waiting",
      tone: "warn",
      state: "wait",
      why: t("steward.router.maintenance-for", { length: seconds }),
      except: [],
    }
  }
  return {
    now: "SMP",
    tone: "ok",
    state: "open",
    except: [t("steward.router.no-access")],
  }
}

/**
 * The gate as Overview names it, read in the proxy's order: launch first, maintenance only once confirmed applied,
 * or updating/unavailable when proxy proof is unconfirmed or expired.
 */
export type GateWord = "closed" | "countdown" | "maintenance" | "live" | "updating" | "unavailable"

export function gateWord(
  router: Pick<Router, "opening" | "maintenance">,
  gateStatus?: GateStatus,
  now = Date.now(),
): GateWord {
  if (gateStatus !== undefined) {
    if (!isGateFresh(gateStatus, now) || gateStatus.proof === "UNAVAILABLE") return "unavailable"
    if (gateStatus.proof === "UPDATING") return "updating"
    switch (gateStatus.effectiveGate) {
      case "CLOSED":
        return "closed"
      case "COUNTDOWN":
        return "countdown"
      case "MAINTENANCE":
        return "maintenance"
      case "LIVE":
        return "live"
      default:
        return "unavailable"
    }
  }
  if (router.opening === "CLOSED") return "closed"
  if (router.opening === "COUNTDOWN") return "countdown"
  if (router.maintenance) return "maintenance"
  return "live"
}

/** Maintenance as its panel shows it: off, switched on before the launch and waiting for it, or in effect. */
export type MaintenanceState = "off" | "armed" | "on"

export function maintenanceState(router: Pick<Router, "opening" | "maintenance">): MaintenanceState {
  if (!router.maintenance) return "off"
  return router.opening === "LAUNCHED" ? "on" : "armed"
}

/** Returns the seconds between two instants, or since the first while the second is missing. */
export function secondsBetween(from: string | undefined, to: string | undefined, now: number): number {
  if (!from) return 0
  return Math.max(0, ((to ? new Date(to).getTime() : now) - new Date(from).getTime()) / 1000)
}

/** Returns a span in words, as the cards print a length. */
export function lengthOf(seconds: number): string {
  return span(seconds)
}
