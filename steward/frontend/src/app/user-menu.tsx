import { GearIcon, LockOpenIcon, SignOutIcon } from "@/components/ui/icons"
import { Link } from "@tanstack/react-router"
import { useState } from "react"

import { api } from "@/lib/api"
import { setDraftAccount } from "@/lib/drafts"
import { useEndStepUp } from "@/lib/queries"
import { useNow } from "@/lib/use-now"
import type { Me } from "@/lib/api"
import { Button } from "@/components/ui/button"
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

/** Ends the current session and returns to the sign-in screen. */
export async function signOutSession(): Promise<void> {
  await api<void>("/auth/logout", { method: "POST" })
  setDraftAccount(undefined)
  window.location.assign("/")
}

export function UserAvatar({ me, url, className }: { me: Me | undefined; url?: string; className?: string }) {
  const [broken, setBroken] = useState(false)
  const size = className ?? "size-control"

  if (url && !broken) {
    return (
      // eslint-disable-next-line @next/next/no-img-element -- this is not Next.js
      <img src={url} alt="" onError={() => setBroken(true)} className={`${size} shrink-0 rounded-full object-cover`} />
    )
  }

  return (
    <span
      aria-hidden
      className={`${size} flex shrink-0 items-center justify-center rounded-full bg-secondary text-caption font-medium text-foreground`}
    >
      {initials(me?.name)}
    </span>
  )
}

export function initials(name: string | undefined): string {
  const words = (name ?? "").trim().split(/\s+/).filter(Boolean)
  if (words.length === 0) return "?"
  if (words.length === 1) return words[0].slice(0, 2)
  return words[0].slice(0, 1) + words[1].slice(0, 1)
}

/** The row disappears within one tick of `useNow` after the step-up runs out. */
export function StepUpHolding({ until }: { until: string | undefined }) {
  const end = useEndStepUp()
  const now = useNow()
  if (!until || Date.parse(until) <= now) return null
  return (
    <div className="flex flex-wrap items-center justify-between gap-2">
      <div className="flex min-w-0 items-center gap-2">
        <LockOpenIcon aria-hidden className="size-3 shrink-0 text-muted-foreground" />
        <span className="text-body">{t("steward.keys.step-up-holds", { until })}</span>
      </div>
      <Button type="button" variant="outline" disabled={end.isPending} onClick={() => end.mutate()}>
        {t("steward.keys.end-step-up")}
      </Button>
    </div>
  )
}

export function UserMenu({
  me,
  align = "end",
  showName,
}: {
  me: Me | undefined
  align?: "start" | "end"
  showName?: boolean
}) {
  const [open, setOpen] = useState(false)

  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger asChild>
        <button
          type="button"
          aria-label={me?.name ? t("steward.shell.account-of", { name: me.name }) : t("steward.shell.account")}
          className={cn(
            "flex h-control shrink-0 items-center overflow-hidden rounded-md transition-colors duration-(--duration-base) ease-out hover:bg-control focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none",
            showName !== undefined ? "w-full min-w-0 text-left" : "size-control justify-center",
          )}
        >
          <span className="flex size-control shrink-0 items-center justify-center">
            <UserAvatar me={me} url={me?.discordAvatarUrl} className="size-6" />
          </span>
          {showName !== undefined ? (
            <span
              aria-hidden={!showName || undefined}
              className={cn(
                "min-w-0 flex-1 truncate pr-2 text-body whitespace-nowrap text-foreground transition-opacity duration-(--duration-fast) ease-out",
                showName ? "opacity-100 delay-75" : "opacity-0",
              )}
            >
              {me?.name ?? t("steward.shell.account")}
            </span>
          ) : null}
        </button>
      </PopoverTrigger>

      <PopoverContent align={align} className="flex w-72 flex-col gap-3">
        <div className="flex items-center gap-2">
          <UserAvatar me={me} url={me?.discordAvatarUrl} className="size-8" />
          <span className="min-w-0 truncate text-body font-medium">{me?.name ?? t("steward.shell.account")}</span>
        </div>

        <StepUpHolding until={me?.stepUpUntil} />

        <div className="flex flex-col gap-1">
          <Button asChild variant="ghost" className="justify-start" onClick={() => setOpen(false)}>
            <Link to="/account">
              <GearIcon aria-hidden />
              {t("steward.account.open")}
            </Link>
          </Button>

          <Button type="button" variant="ghost" className="justify-start" onClick={() => void signOutSession()}>
            <SignOutIcon aria-hidden />
            {t("steward.shell.sign-out")}
          </Button>
        </div>
      </PopoverContent>
    </Popover>
  )
}
