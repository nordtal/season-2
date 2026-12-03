import { toast } from "sonner"

import type { ReloadOutcome } from "@/lib/api"
import { markRestartPending } from "@/lib/restart-pending"
import { message, type MessageRef } from "@/lib/texts"
import { serviceTitle } from "@/lib/words"

/** Renders a reload message with formatted service display names instead of raw container IDs. */
function formatReloadMessage(ref: MessageRef): string {
  const args = ref.args
  if (!args) return message(ref)
  const serviceArg = args.service
  if (serviceArg?.kind !== "text") return message(ref)
  return message({
    ...ref,
    args: { ...args, service: { kind: "text", value: serviceTitle(serviceArg.value) } },
  })
}

/**
 * Tells how a save applies: at once as a success, otherwise as a note on what it waits for. A save that waits for
 * `service` to restart marks the service, whose page then offers the restart.
 */
export function announceSave(label: string, reload: ReloadOutcome, service?: string) {
  if (reload.status === "RESTART_REQUIRED" && service !== undefined) markRestartPending(service)
  const description = formatReloadMessage(reload.message)
  if (reload.status === "APPLIED") {
    toast.success(label, { description })
    return
  }
  toast.info(label, { description })
}
