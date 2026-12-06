import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react"
import { afterEach, describe, expect, it, vi } from "vitest"

import { AskButton } from "@/pages/operations"
import { TooltipProvider } from "@/components/ui/tooltip"
import type { UpdatePreview } from "@/lib/api"
import { keys } from "@/lib/query-keys"
import { asButton } from "@/lib/test-elements"
import { artifactWorkKey, imageWorkKey } from "@/lib/update-preview"

/** The confirmation before a run binds updates to the reviewed plan precondition and confirms local replacements. */

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

function preview(over: Partial<UpdatePreview> = {}): UpdatePreview {
  const now = new Date().toISOString()
  return {
    scope: ["smp"],
    evaluatedAt: now,
    resolvedAt: now,
    resolverRevision: "res-1",
    previewRevision: "prev-1",
    seasonPrerelease: false,
    coverage: "COMPLETE",
    hasWork: true,
    hasFailures: false,
    precondition: "precond-v1",
    items: [
      {
        workKey: artifactWorkKey("smp", "smp"),
        kind: "ARTIFACT",
        service: "smp",
        artifact: "smp",
        installed: "smp-0.17.0.jar",
        proposed: "0.18.0",
        proposedFileName: "smp-0.18.0.jar",
        disposition: "READY",
        blockingReasons: [],
        lookupStatus: "OUTDATED",
      },
    ],
    changes: [],
    findings: [],
    steps: [],
    localReplacements: [],
    ...over,
  }
}

function open(kind: "UPDATE" | "BACKUP" | "RESTART" | "DOWN" | "START") {
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string) => {
      if (url.startsWith("/api/updates/preview")) return Response.json(preview())
      return new Response("{}", { status: 200 })
    }),
  )
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <TooltipProvider>
        <AskButton kind={kind} services={["smp"]} label="Go" />
      </TooltipProvider>
    </QueryClientProvider>,
  )
  fireEvent.click(screen.getByRole("button", { name: "Go" }))
  return screen.getByRole("alertdialog")
}

describe("the run dialog", () => {
  const now = {
    UPDATE: "Update now",
    BACKUP: "Back up now",
    RESTART: "Restart now",
    DOWN: "Take down now",
    START: "Start now",
  }
  for (const kind of ["UPDATE", "BACKUP", "RESTART", "DOWN", "START"] as const) {
    it(`asks ${kind} as ${now[kind]} or Cancel, in two lines at most`, () => {
      const dialog = open(kind)
      const buttons = [...dialog.querySelectorAll("button")].map((button) => button.textContent?.trim())
      expect(buttons).toEqual(["Cancel", now[kind]])
      expect(dialog.textContent).toContain("for SMP")
      expect(dialog.textContent).not.toMatch(/tonight/i)
      expect(dialog.querySelectorAll("p").length).toBeLessThanOrEqual(2)
    })
  }
})

describe("precondition confirmation and local build replacement", () => {
  it("lists exact local replacements with digest, requires explicit confirmation and sends precondition", async () => {
    const posted: unknown[] = []
    const localPreview = preview({
      precondition: "precond-local-a",
      items: [
        {
          workKey: artifactWorkKey("smp", "smp"),
          kind: "ARTIFACT",
          service: "smp",
          artifact: "smp",
          installed: "smp-0.17.0.jar",
          installedDigest: "aaaa111122223333",
          proposed: "0.18.0",
          proposedFileName: "smp-0.18.0.jar",
          disposition: "NEEDS_REPLACEMENT_CONFIRMATION",
          blockingReasons: [],
          lookupStatus: "OUTDATED",
        },
        {
          workKey: imageWorkKey("smp"),
          kind: "IMAGE",
          service: "smp",
          artifact: "image",
          installed: "ghcr.io/nordtal/smp:0.17.0",
          installedDigest: "sha256:deadbeef12345678",
          proposed: "ghcr.io/nordtal/smp:0.17.0 (v0.18.0)",
          disposition: "NEEDS_REPLACEMENT_CONFIRMATION",
          blockingReasons: [],
        },
      ],
      localReplacements: [
        {
          targetKind: "JAR",
          service: "smp",
          artifact: "smp",
          installed: "smp-0.17.0.jar",
          installedDigest: "aaaa111122223333",
          proposed: "smp-0.18.0.jar",
          proposedDigest: "sha256:bbbb",
        },
        {
          targetKind: "IMAGE",
          service: "smp",
          artifact: "image",
          installed: "ghcr.io/nordtal/smp:0.17.0",
          installedDigest: "sha256:deadbeef12345678",
          proposed: "ghcr.io/nordtal/smp:0.17.0 (v0.18.0)",
        },
      ],
    })
    vi.stubGlobal(
      "fetch",
      vi.fn(async (url: string, init?: RequestInit) => {
        if (url.startsWith("/api/updates/preview")) return Response.json(localPreview)
        if (typeof init?.body === "string") posted.push(JSON.parse(init.body))
        return Response.json({ id: 7 })
      }),
    )
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={client}>
        <TooltipProvider>
          <AskButton kind="UPDATE" services={["smp"]} label="Go" />
        </TooltipProvider>
      </QueryClientProvider>,
    )

    fireEvent.click(screen.getByRole("button", { name: "Go" }))
    expect(await screen.findByText(/SMP: smp-0\.17\.0\.jar to smp-0\.18\.0\.jar/)).toBeTruthy()
    expect(screen.getByText(/SHA-256 aaaa11112222/)).toBeTruthy()
    // Full image reference is preserved intact (never sliced by shortDigest) while its sha256 digest is shortened.
    expect(
      screen.getByText(/SMP image: ghcr\.io\/nordtal\/smp:0\.17\.0 to ghcr\.io\/nordtal\/smp:0\.17\.0 \(v0\.18\.0\)/),
    ).toBeTruthy()
    expect(screen.getByText(/SHA-256 deadbeef1234/)).toBeTruthy()

    const confirmButton = asButton(screen.getByRole("button", { name: "Update now" }))
    expect(confirmButton.disabled).toBe(true)

    fireEvent.click(screen.getByRole("switch", { name: /Replace these local builds/ }))
    expect(confirmButton.disabled).toBe(false)

    fireEvent.click(confirmButton)
    await waitFor(() =>
      expect(posted).toEqual([
        { kind: "UPDATE", services: ["smp"], precondition: "precond-local-a", replaceLocal: true },
      ]),
    )
  })

  it("refreshes the preview and resets confirmation on a 409 precondition conflict", async () => {
    const posted: unknown[] = []
    let postCalls = 0
    const v1 = preview({ precondition: "precond-v1" })
    const v2 = preview({
      precondition: "precond-v2",
      localReplacements: [
        {
          targetKind: "JAR",
          service: "smp",
          artifact: "smp",
          installed: "smp-0.17.0.jar",
          installedDigest: "bbbb999988887777",
          proposed: "smp-0.18.0.jar",
        },
      ],
    })
    vi.stubGlobal(
      "fetch",
      vi.fn(async (url: string, init?: RequestInit) => {
        if (url.startsWith("/api/updates/preview")) return Response.json(v1)
        if (url === "/api/updates" && init?.method === "POST") {
          if (typeof init.body === "string") posted.push(JSON.parse(init.body))
          postCalls += 1
          if (postCalls === 1) {
            return Response.json(
              {
                error: "Local build changed.",
                code: "UPDATE_PRECONDITION_FAILED",
                conflictReason: "LOCAL_REPLACEMENT_CHANGED",
                preview: v2,
              },
              { status: 409 },
            )
          }
          return Response.json({ id: 9 })
        }
        return Response.json({})
      }),
    )
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={client}>
        <TooltipProvider>
          <AskButton kind="UPDATE" services={["smp"]} label="Go" />
        </TooltipProvider>
      </QueryClientProvider>,
    )

    fireEvent.click(screen.getByRole("button", { name: "Go" }))
    await screen.findByText(/1 update ready/)
    fireEvent.click(screen.getByRole("button", { name: "Update now" }))

    expect(await screen.findByText(/Confirm replacing the listed local builds/)).toBeTruthy()
    expect(await screen.findByText(/SHA-256 bbbb99998888/)).toBeTruthy()
    const submitAgain = asButton(screen.getByRole("button", { name: "Update now" }))
    expect(submitAgain.disabled).toBe(true)

    fireEvent.click(screen.getByRole("switch", { name: /Replace these local builds/ }))
    fireEvent.click(submitAgain)

    await waitFor(() =>
      expect(posted).toEqual([
        { kind: "UPDATE", services: ["smp"], precondition: "precond-v1" },
        { kind: "UPDATE", services: ["smp"], precondition: "precond-v2", replaceLocal: true },
      ]),
    )
  })

  it("sends no replaceLocal for a service with ready updates and no local replacements in scope", async () => {
    const posted: unknown[] = []
    const readyLimbo = preview({
      scope: ["limbo"],
      precondition: "precond-limbo",
      items: [
        {
          workKey: artifactWorkKey("limbo", "limbo"),
          kind: "ARTIFACT",
          service: "limbo",
          artifact: "limbo",
          installed: "limbo-0.17.0.jar",
          proposed: "0.18.0",
          proposedFileName: "limbo-0.18.0.jar",
          disposition: "READY",
          blockingReasons: [],
          lookupStatus: "OUTDATED",
        },
      ],
      localReplacements: [],
    })
    vi.stubGlobal(
      "fetch",
      vi.fn(async (url: string, init?: RequestInit) => {
        if (url.startsWith("/api/updates/preview")) return Response.json(readyLimbo)
        if (typeof init?.body === "string") posted.push(JSON.parse(init.body))
        return Response.json({ id: 7 })
      }),
    )
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={client}>
        <TooltipProvider>
          <AskButton kind="UPDATE" services={["limbo"]} label="Go" />
        </TooltipProvider>
      </QueryClientProvider>,
    )

    fireEvent.click(screen.getByRole("button", { name: "Go" }))
    await screen.findByText(/1 update ready/)
    fireEvent.click(screen.getByRole("button", { name: "Update now" }))
    await waitFor(() =>
      expect(posted).toEqual([{ kind: "UPDATE", services: ["limbo"], precondition: "precond-limbo" }]),
    )
  })

  it("disables Update now whenever no eligible updates exist regardless of local replacements", async () => {
    const cleanLimbo = preview({
      scope: ["limbo"],
      precondition: "precond-empty",
      hasWork: false,
      items: [],
      localReplacements: [],
    })
    vi.stubGlobal(
      "fetch",
      vi.fn(async (url: string) => {
        if (url.startsWith("/api/updates/preview")) return Response.json(cleanLimbo)
        return Response.json({})
      }),
    )
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={client}>
        <TooltipProvider>
          <AskButton kind="UPDATE" services={["limbo"]} label="Go" />
        </TooltipProvider>
      </QueryClientProvider>,
    )

    fireEvent.click(screen.getByRole("button", { name: "Go" }))
    await screen.findByText(/No updates are pending/)
    expect(asButton(screen.getByRole("button", { name: "Update now" })).disabled).toBe(true)
  })

  it("disables Update now while the update preview is pending or unavailable", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(
        () =>
          new Promise<Response>(() => {
            // Never resolves to keep the preview query pending.
          }),
      ),
    )
    const pendingClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={pendingClient}>
        <TooltipProvider>
          <AskButton kind="UPDATE" services={["smp"]} label="Go" />
        </TooltipProvider>
      </QueryClientProvider>,
    )
    fireEvent.click(screen.getByRole("button", { name: "Go" }))
    expect(screen.getByText(/Update information is not available yet/)).toBeTruthy()
    expect(asButton(screen.getByRole("button", { name: "Update now" })).disabled).toBe(true)

    cleanup()
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => new Response(JSON.stringify({ error: "Agent offline" }), { status: 503 })),
    )
    const errorClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={errorClient}>
        <TooltipProvider>
          <AskButton kind="UPDATE" services={["smp"]} label="Go" />
        </TooltipProvider>
      </QueryClientProvider>,
    )
    fireEvent.click(screen.getByRole("button", { name: "Go" }))
    expect(await screen.findByText(/Could not load the update status/)).toBeTruthy()
    expect(asButton(screen.getByRole("button", { name: "Update now" })).disabled).toBe(true)
  })

  it("does not overwrite the whole-stack preview cache on a 409 conflict for multi-service scope", async () => {
    const wholeStack = preview({
      scope: [],
      precondition: "precond-stack-v1",
      items: [
        {
          workKey: artifactWorkKey("smp", "smp"),
          kind: "ARTIFACT",
          service: "smp",
          artifact: "smp",
          installed: "smp-0.17.0.jar",
          proposed: "0.18.0",
          disposition: "READY",
          blockingReasons: [],
          lookupStatus: "OUTDATED",
        },
      ],
    })
    const partialConflict = preview({
      scope: ["smp", "limbo"],
      precondition: "precond-partial-conflict",
      items: [],
    })
    vi.stubGlobal(
      "fetch",
      vi.fn(async (url: string, init?: RequestInit) => {
        if (url.startsWith("/api/updates/preview")) return Response.json(wholeStack)
        if (url === "/api/updates" && init?.method === "POST") {
          return Response.json(
            {
              error: "Plan changed.",
              code: "UPDATE_PRECONDITION_FAILED",
              conflictReason: "PLAN_CHANGED",
              preview: partialConflict,
            },
            { status: 409 },
          )
        }
        return Response.json({})
      }),
    )
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    const setQueryDataSpy = vi.spyOn(client, "setQueryData")
    render(
      <QueryClientProvider client={client}>
        <TooltipProvider>
          <AskButton kind="UPDATE" services={["smp", "limbo"]} label="Go" />
        </TooltipProvider>
      </QueryClientProvider>,
    )

    fireEvent.click(screen.getByRole("button", { name: "Go" }))
    await screen.findByText(/1 update ready/)
    fireEvent.click(screen.getByRole("button", { name: "Update now" }))
    expect(await screen.findByText(/Plan changed/)).toBeTruthy()
    expect(setQueryDataSpy).not.toHaveBeenCalled()
    expect(client.getQueryData<UpdatePreview>(keys.updatePreview(undefined))?.precondition).toBe("precond-stack-v1")
  })
})
