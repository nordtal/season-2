import { toast } from "sonner"

import type { ReloadOutcome } from "@/lib/api"
import { markRestartPending } from "@/lib/restart-pending"
import { message } from "@/lib/texts"

/**
 * Tells how a save applies: at once as a success, otherwise as a note on what it waits for. A save that waits for
 * `service` to restart marks the service, whose page then offers the restart.
 */
export function announceSave(label: string, reload: ReloadOutcome, service?: string) {
  if (reload.status === "RESTART_REQUIRED" && service !== undefined) markRestartPending(service)
  if (reload.status === "APPLIED") {
    toast.success(label, { description: message(reload.message) })
    return
  }
  toast.info(label, { description: message(reload.message) })
}
