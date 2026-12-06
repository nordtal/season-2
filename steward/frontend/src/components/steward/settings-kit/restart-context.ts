import { createContext } from "react"

import type { SettingOwner } from "@/lib/settings-registry"

/** True inside a workspace or form section that already displays a single section-level restart or live badge. */
export const RestartHoistedContext = createContext(false)

/** True inside a workspace that already displays a single workspace-level security-key or read-only badge. */
export const StepUpHoistedContext = createContext(false)

/** Non-Steward owner already displayed at the workspace header, so individual fields inside do not repeat it. */
export const OwnerHoistedContext = createContext<SettingOwner>("steward")
