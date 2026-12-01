import { GearIcon, SignOutIcon } from "@/components/ui/icons"
import { useState } from "react"
import { toast } from "sonner"

import { AuthenticatorAppDialogs, AuthenticatorAppRow, useAuthenticatorActions } from "@/app/authenticator-app"
import { NotificationsDialog, useNotificationActions } from "@/app/notifications"
import { SecurityKeyDialogs, SecurityKeyList, useSecurityKeyActions } from "@/app/security-keys"
import { StepUpHolding, UserAvatar, signOutSession } from "@/app/user-menu"
import { PageHead } from "@/components/steward/page-head"
import { Panel } from "@/components/steward/panel"
import { QueryState } from "@/components/steward/query-state"
import { Button } from "@/components/ui/button"
import { errorMessage } from "@/lib/api"
import { NO_VALUE } from "@/lib/format"
import { useMe } from "@/lib/queries"
import { t } from "@/lib/texts"

/** Account settings: signed-in identity, security keys, authenticator app, notifications and sign out. */
export function AccountPage() {
  const meQuery = useMe()
  const me = meQuery.data
  const keys = useSecurityKeyActions(me)
  const app = useAuthenticatorActions(me)
  const notifications = useNotificationActions()
  const [signingOut, setSigningOut] = useState(false)

  const signOut = async () => {
    setSigningOut(true)
    try {
      await signOutSession()
    } catch (error) {
      toast.error(errorMessage(error))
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
            <Panel title={t("steward.account.identity")}>
              <div className="flex flex-col gap-4">
                <div className="flex items-center gap-3">
                  <UserAvatar me={me} url={me?.discordAvatarUrl} className="size-10" />
                  <div className="flex min-w-0 flex-col">
                    <span className="truncate text-body font-medium text-foreground">
                      {me?.name ?? t("steward.shell.unknown")}
                    </span>
                    <span className="truncate text-caption text-muted-foreground tnum">
                      {t("steward.shell.discord", { id: me?.id ?? NO_VALUE })}
                    </span>
                  </div>
                </div>
                <StepUpHolding until={me?.stepUpUntil} />
              </div>
            </Panel>

            <Panel title={t("steward.account.notifications")}>
              <div className="flex items-center justify-between gap-3">
                <Button type="button" variant="secondary" size="sm" onClick={() => notifications.setOpen(true)}>
                  <GearIcon aria-hidden />
                  {t("steward.account.manage-notifications")}
                </Button>
              </div>
            </Panel>

            <Panel title={t("steward.account.security")} className="lg:col-span-2">
              <div className="flex flex-col gap-4">
                <SecurityKeyList state={keys} />
                <AuthenticatorAppRow state={app} />
              </div>
            </Panel>
          </div>
        )}
      </QueryState>

      <SecurityKeyDialogs state={keys} />
      <AuthenticatorAppDialogs state={app} />
      <NotificationsDialog state={notifications} />
    </div>
  )
}
