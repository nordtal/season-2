import { lazy, type ComponentType, type LazyExoticComponent } from "react"

import { Skeleton, SkeletonText } from "@/components/steward/query-state"
import { t } from "@/lib/texts"

export type TopicViewProps = {
  title: string
  /** The id of the control a link opened the topic for. */
  focus?: string
  /** Draws the topic in the flow of its home page instead of the Settings tab's fixed frame. */
  embedded?: boolean
  /** Omits the workspace's own header when the hosting tab already names the topic. */
  hideHeader?: boolean
}

/** Wraps a named settings topic export in `React.lazy`. */
export function lazyTopic<K extends string, M extends Record<K, ComponentType<TopicViewProps>>>(
  load: () => Promise<M>,
  key: K,
): LazyExoticComponent<ComponentType<TopicViewProps>> {
  return lazy(() => load().then((mod) => ({ default: mod[key] })))
}

/** Placeholder rendered while a lazy settings topic chunk is loading. */
export function TopicSkeleton({ embedded = false }: { embedded?: boolean } = {}) {
  return (
    <div className={embedded ? "flex flex-col gap-4" : "flex flex-col gap-4 p-4"} role="status" aria-busy="true">
      <span className="sr-only">{t("steward.failure.loading")}</span>
      <SkeletonText className="text-heading" width="medium" />
      <Skeleton className="h-24 w-full rounded-lg" />
      <Skeleton className="h-24 w-full rounded-lg" />
    </div>
  )
}
