import { GearIcon, SignOutIcon } from "@/components/ui/icons"
import { useState } from "react"

import { AuthenticatorAppDialogs, AuthenticatorAppRow, useAuthenticatorActions } from "@/app/authenticator-app"
import { PAGE_GAP, PAGE_WIDTH, SECTION_GAP } from "@/app/frames"
import { NotificationsDialog, useNotificationActions } from "@/app/notifications"
import { SecurityKeyDialogs, SecurityKeyList, useSecurityKeyActions } from "@/app/security-keys"
import { StepUpHolding, UserAvatar, signOutSession } from "@/app/user-menu"
import { CopyIdentity } from "@/components/steward/identity"
import { PageHead } from "@/components/steward/page-head"
import { QueryState, SkeletonText } from "@/components/steward/query-state"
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
    <div className={`flex flex-col ${PAGE_GAP.standard}`}>
      <PageHead
        title={t("steward.shell.page", { page: "account" })}
        actions={
          <Button type="button" variant="outline" disabled={signingOut} onClick={() => void signOut()}>
            <SignOutIcon aria-hidden />
            {t("steward.shell.sign-out")}
          </Button>
        }
      />

      <QueryState query={meQuery} rows={4}>
        {() => (
          <div className={`grid grid-cols-1 lg:grid-cols-2 ${SECTION_GAP} ${PAGE_WIDTH.reading}`}>
            <section className="flex flex-col gap-3">
              <h2 className="text-heading font-semibold text-foreground">{t("steward.account.identity")}</h2>
              <div className="flex flex-col gap-4">
                <div className="flex items-center gap-3">
                  <UserAvatar me={me} url={me?.discordAvatarUrl} className="size-10" />
                  <div className="flex min-w-0 items-center gap-1.5">
                    <span className="truncate text-body font-medium text-foreground">
                      {me?.name ?? t("steward.shell.unknown")}
                    </span>
                    {me?.id ? (
                      <CopyIdentity
                        value={me.id}
                        label={t("steward.people.copy-discord-id")}
                        copied={t("steward.people.discord-id-copied")}
                      />
                    ) : null}
                  </div>
                </div>
                <StepUpHolding until={me?.stepUpUntil} />
              </div>
            </section>

            <section className="flex flex-col gap-3">
              <h2 className="text-heading font-semibold text-foreground">{t("steward.account.notifications")}</h2>
              <div className="flex flex-wrap items-center justify-between gap-3">
                {devices.isPending ? (
                  <SkeletonText width="medium" className="text-body" />
                ) : devices.data !== undefined ? (
                  <span className="text-body text-muted-foreground tnum">
                    {devices.data.length === 0
                      ? t("steward.notifications.no-device")
                      : t("steward.account.devices-summary", { count: devices.data.length })}
                  </span>
                ) : null}
                <Button type="button" variant="secondary" onClick={() => notifications.setOpen(true)}>
                  <GearIcon aria-hidden />
                  {t("steward.account.manage-notifications")}
                </Button>
              </div>
            </section>

            <section className="flex flex-col gap-4 lg:col-span-2">
              <h2 className="text-heading font-semibold text-foreground">{t("steward.account.security")}</h2>
              <div className="flex flex-col gap-5">
                <SecurityKeyList state={keys} />
                {app.app || app.offered ? (
                  <div className="border-t border-border pt-4">
                    <AuthenticatorAppRow state={app} />
                  </div>
                ) : null}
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
