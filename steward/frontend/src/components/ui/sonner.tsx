import { Toaster as Sonner, type ToasterProps } from "sonner"
import { CheckCircleIcon, InfoIcon, SpinnerIcon } from "@/components/ui/icons"
import { TERM_ICON } from "@/components/steward/term-icons"
import type { CSSVars } from "@/lib/utils"

/**
 * The interface has one theme, so this hard-codes dark and keeps toasts on the floating popover surface.
 */
const TOAST_VARS: CSSVars = {
  fontFamily: "var(--font-sans)",
  "--normal-bg": "var(--popover)",
  "--normal-text": "var(--popover-foreground)",
  "--normal-border": "var(--border)",
  "--border-radius": "var(--radius)",
}

const Toaster = ({ ...props }: ToasterProps) => {
  return (
    <Sonner
      theme="dark"
      className="toaster group font-sans"
      icons={{
        success: <CheckCircleIcon className="size-4 text-success" />,
        info: <InfoIcon className="size-4" />,
        warning: <TERM_ICON.warning className="size-4 text-warning" />,
        error: <TERM_ICON.failed className="size-4 text-destructive" />,
        loading: <SpinnerIcon className="size-4 animate-spin" />,
      }}
      style={TOAST_VARS}
      toastOptions={{
        classNames: {
          toast: "cn-toast font-sans",
          error: "border-destructive/50",
          description: "text-muted-foreground",
        },
      }}
      {...props}
    />
  )
}

export { Toaster }
