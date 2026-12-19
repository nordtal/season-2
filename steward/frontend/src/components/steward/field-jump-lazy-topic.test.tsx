import { act, screen, waitFor } from "@testing-library/react"
import { lazy, Suspense, type ComponentType } from "react"
import { afterEach, describe, expect, it } from "vitest"

import { TOPIC_VIEWS, TopicSkeleton, type TopicViewProps } from "@/components/steward/settings-topics/topic-views"
import { backend, draw, resetTopics } from "@/components/steward/settings-topics/topic-fixtures"
import { requestFieldJump } from "@/lib/field-jump"
import { fieldId } from "@/lib/setting-groups"

afterEach(resetTopics)

describe("lazy settings topic field jumps", { timeout: 15_000 }, () => {
  it("focuses the target field after a lazy TOPIC_VIEWS chunk resolves", async () => {
    backend({ held: { "limbo/config": { "world-name": "limbo" } } })
    const targetId = fieldId("limbo/config", "world-name")
    const LimboView = TOPIC_VIEWS.limbo

    act(() => requestFieldJump())
    draw(
      <Suspense fallback={<TopicSkeleton />}>
        <LimboView title="Limbo" focus={targetId} />
      </Suspense>,
    )

    await waitFor(() => expect(document.activeElement?.id).toBe(targetId))
  })

  it("shows TopicSkeleton while a deferred topic chunk is pending, then focuses the target field", async () => {
    backend({ held: { "limbo/config": { "world-name": "limbo" } } })
    const targetId = fieldId("limbo/config", "world-name")

    let resolveChunk!: (mod: { default: ComponentType<TopicViewProps> }) => void
    const DeferredTopic = lazy(
      () =>
        new Promise<{ default: ComponentType<TopicViewProps> }>((resolve) => {
          resolveChunk = resolve
        }),
    )

    draw(
      <Suspense fallback={<TopicSkeleton />}>
        <DeferredTopic title="Limbo" focus={targetId} />
      </Suspense>,
    )

    expect(screen.getByRole("status").getAttribute("aria-busy")).toBe("true")
    act(() => requestFieldJump())

    const { LimboSettings } = await import("@/components/steward/settings-topics/limbo")
    act(() => resolveChunk({ default: LimboSettings }))

    await waitFor(() => expect(document.activeElement?.id).toBe(targetId))

    // A second jump after the lazy topic mounted still re-focuses the target control.
    const heading = screen.getByRole("heading", { name: "Limbo" })
    heading.tabIndex = -1
    heading.focus()
    expect(document.activeElement).toBe(heading)

    act(() => requestFieldJump())
    await waitFor(() => expect(document.activeElement?.id).toBe(targetId))
  })
})
