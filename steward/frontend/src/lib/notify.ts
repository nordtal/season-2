import { toast } from "sonner"

import { errorMessage } from "@/lib/api"

/** The toasts that report a save or a failure, so every page words and shapes them alike. */
export const notify = {
  /** A change that took effect, named by `title`, with an optional note on how it applies. */
  saved(title: string, description?: string) {
    if (description === undefined) toast.success(title)
    else toast.success(title, { description })
  },
  /** An action that failed: the error's message, below `title` when the action has a name. */
  failed(error: unknown, title?: string) {
    if (title === undefined) toast.error(errorMessage(error))
    else toast.error(title, { description: errorMessage(error) })
  },
}
