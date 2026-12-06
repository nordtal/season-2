import { CopyIcon, GearIcon, SignOutIcon } from "@/components/ui/icons"
import { useState } from "react"
import { toast } from "sonner"

import { AuthenticatorAppDialogs, AuthenticatorAppRow, useAuthenticatorActions } from "@/app/authenticator-app"
import { NotificationsDialog, useNotificationActions } from "@/app/notifications"
import { SecurityKeyDialogs, SecurityKeyList, useSecurityKeyActions } from "@/app/security-keys"
import { StepUpHolding, UserAvatar, signOutSession } from "@/app/user-menu"
import { PageHead } from "@/components/steward/page-head"
import { QueryState, SkeletonText } from "@/components/steward/query-state"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { notify } from "@/lib/notify"
import { useMe, useWebPushDevices } from "@/lib/queries"
import { t } from "@/lib/texts"

/** Account settings: signed-in identity, security keys, authenticator app, notifications and sign out. */
export function AccountPage() {
  const meQuery = useMe()
  const me = meQuery.data
  const keys = useSecurityKeyActions(me)
  const app = useAuthenticatorActions(me)
  const notifications = useNotificationActions()
  const devices = useWebPushDevices(Boolean(me))
  const [signingOut, setSigningOut] = useState(false)

  const signOut = async () => {
    setSigningOut(true)
    try {
      await signOutSession()
    } catch (error) {
      notify.failed(error)
    } finally {
      setSigningOut(false)
    }
  }

  return (
    <div className="flex flex-col gap-6">
      <PageHead
        title={t("steward.shell.page", { page: "account" })}
        actions={
          <Button type="button" variant="outline" size="sm" disabled={signingOut} onClick={() => void signOut()}>
            <SignOutIcon aria-hidden />
            {t("steward.shell.sign-out")}
          </Button>
        }
      />

      <QueryState query={meQuery} rows={4}>
        {() => (
          <div className="grid max-w-4xl grid-cols-1 gap-6 lg:grid-cols-2">
            <section className="flex flex-col gap-3">
              <h2 className="font-heading text-heading font-semibold text-foreground">
                {t("steward.account.identity")}
              </h2>
              <div className="flex flex-col gap-4">
                <div className="flex items-center gap-3">
                  <UserAvatar me={me} url={me?.discordAvatarUrl} className="size-10" />
                  <div className="flex min-w-0 items-center gap-1.5">
                    <span className="truncate text-body font-medium text-foreground">
                      {me?.name ?? t("steward.shell.unknown")}
                    </span>
                    {me?.id ? (
                      <Hint tip={t("steward.people.copy-discord-id")}>
                        <Button
                          type="button"
                          variant="ghost"
                          size="icon-xs"
                          aria-label={t("steward.people.copy-discord-id")}
                          onClick={() => {
                            if (!me?.id) return
                            void navigator.clipboard
                              ?.writeText(me.id)
                              .then(() => toast.success(t("steward.people.discord-id-copied")))
                          }}
                        >
                          <CopyIcon aria-hidden />
                        </Button>
                      </Hint>
                    ) : null}
                  </div>
                </div>
                <StepUpHolding until={me?.stepUpUntil} />
              </div>
            </section>

            <section className="flex flex-col gap-3">
              <h2 className="font-heading text-heading font-semibold text-foreground">
                {t("steward.account.notifications")}
              </h2>
              <div className="flex flex-wrap items-center justify-between gap-3">
                {devices.isPending ? (
                  <SkeletonText width="medium" className="text-sm" />
                ) : devices.data !== undefined ? (
                  <span className="text-sm text-muted-foreground tnum">
                    {devices.data.length === 0
                      ? t("steward.notifications.no-device")
                      : t("steward.account.devices-summary", { count: devices.data.length })}
                  </span>
                ) : null}
                <Button type="button" variant="secondary" size="sm" onClick={() => notifications.setOpen(true)}>
                  <GearIcon aria-hidden />
                  {t("steward.account.manage-notifications")}
                </Button>
              </div>
            </section>

            <section className="flex flex-col gap-4 lg:col-span-2">
              <h2 className="font-heading text-heading font-semibold text-foreground">
                {t("steward.account.security")}
              </h2>
              <div className="flex flex-col gap-5">
                <SecurityKeyList state={keys} />
                <div className="border-t border-border pt-4">
                  <AuthenticatorAppRow state={app} />
                </div>
              </div>
            </section>
          </div>
        )}
      </QueryState>

      <SecurityKeyDialogs state={keys} />
      <AuthenticatorAppDialogs state={app} />
      <NotificationsDialog state={notifications} />
    </div>
  )
}
