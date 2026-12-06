import type { AvailableChange } from "@/lib/api"

/** Returns the canonical UpdatePlanner work key for a service artefact or whole-stack artefact. */
export function artifactWorkKey(service: string | undefined, artifact: string): string {
  return service ? `artifact:${service}:${artifact}` : `stack:${artifact}`
}

/** Returns the canonical UpdatePlanner work key for a service container image. */
export function imageWorkKey(service: string): string {
  return `image:${service}`
}

/** Returns the canonical UpdatePlanner work key for a resolver change row. */
export function workKeyOfChange(change: Pick<AvailableChange, "service" | "artifact">): string {
  return artifactWorkKey(change.service, change.artifact)
}

/** Shortens a SHA-256 or hex content digest to 12 hex characters; returns undefined for non-digest references. */
export function shortHexDigest(value?: string): string | undefined {
  if (!value) return undefined
  const match = /^(?:sha256:)?([0-9a-f]{12,})$/i.exec(value.trim())
  return match ? match[1].slice(0, 12) : undefined
}
