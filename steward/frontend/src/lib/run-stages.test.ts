import { describe, expect, it } from "vitest"

import { bytes, time } from "@/lib/format"
import { pillsOf, type RailStep, stageName, stagesOf } from "@/lib/run-stages"

function step(over: Partial<RailStep> & { step: string }): RailStep {
  return { started: "2026-10-01T04:00:00Z", finished: "2026-10-01T04:00:10Z", outcome: "DONE", lines: [], ...over }
}

function archive(size: number) {
  return { volume: "nordtal-s2_mc-smp", file: "smp.tar.zst", bytes: size, tookMillis: 1000, stopVerified: true }
}

const texts = (steps: RailStep[]) => stagesOf(steps).map((stage) => pillsOf(stage).map((pill) => pill.text))

describe("stagesOf - a run's steps gathered into the rail's stages", () => {
  it("puts the stages in the order a run reaches them, whatever order the steps came in", () => {
    const stages = stagesOf([
      step({ step: "START", service: "smp" }),
      step({ step: "RESOLVE" }),
      step({ step: "STOP", service: "smp" }),
      step({ step: "PLAYERS_BACK" }),
      step({ step: "PLAYERS_MOVED" }),
    ])
    expect(stages.map((stage) => stage.key)).toEqual(["RESOLVE", "PLAYERS", "STOP", "STARTING"])
    expect(stages[1].steps.map((held) => held.step)).toEqual(["PLAYERS_BACK", "PLAYERS_MOVED"])
  })

  it("judges a stage by its worst step, and calls one of skipped steps alone skipped", () => {
    const verdicts = stagesOf([
      step({ step: "STOP", service: "smp" }),
      step({ step: "STOP", service: "proxy", outcome: "WARNING" }),
      step({ step: "INSTALL", service: "smp", outcome: "FAILED" }),
      step({ step: "INSTALL", service: "proxy", outcome: undefined, finished: undefined }),
      step({ step: "OFFSITE_COPY", outcome: "SKIPPED" }),
      step({ step: "CLEANUP", outcome: undefined, finished: undefined }),
      step({ step: "MIGRATE", outcome: undefined, started: undefined, finished: undefined }),
    ]).map((stage) => [stage.key, stage.verdict])
    expect(verdicts).toEqual([
      ["STOP", "warning"],
      ["MIGRATE", "planned"],
      ["INSTALL", "failed"],
      ["CLEANUP", "running"],
      ["OFFSITE", "skipped"],
    ])
  })
})

describe("pillsOf - a stage's coarse facts, each from a typed value", () => {
  it("names a few services and counts many", () => {
    const few = ["smp", "proxy"].map((service) => step({ step: "STOP", service }))
    const many = ["smp", "proxy", "limbo", "bot"].map((service) => step({ step: "START", service }))
    expect(texts([...few, ...many])).toEqual([["smp", "proxy"], ["4 services"]])
  })

  it("gives each installed service its own version jump once, and the release on resolve", () => {
    expect(
      texts([
        step({ step: "RESOLVE", changes: [{ artefact: "release", from: "0.63.2", to: "0.64.0" }] }),
        step({ step: "INSTALL", service: "smp", changes: [{ artefact: "smp", from: "1.0", to: "1.1" }] }),
        step({ step: "INSTALL", service: "smp", changes: [{ artefact: "chunky" }] }),
        step({ step: "INSTALL", service: "proxy", changes: [] }),
      ]),
    ).toEqual([["release 0.63.2 → 0.64.0"], ["smp 1.0 → 1.1", "proxy"]])
  })

  it("names on resolve the services it found changes for as install does when no release changed, and nothing only for a run with nothing to do", () => {
    const found = stagesOf([
      step({ step: "RESOLVE" }),
      step({ step: "RESOLVE", service: "smp", changes: [{ artefact: "smp", from: "248", to: "249" }] }),
      step({ step: "RESOLVE", service: "limbo", changes: [{ artefact: "paper", from: "248", to: "249" }] }),
      step({ step: "RESOLVE", service: "proxy", changes: [{ artefact: "image", image: "PULLED" }] }),
      step({ step: "RESOLVE", service: "bot", outcome: "WARNING", reason: "MISSING_SECRET", changes: [] }),
    ])
    expect(found.map((stage) => pillsOf(stage, "DONE"))).toEqual([
      [
        { text: "smp 248 → 249", service: "smp" },
        { text: "limbo", service: "limbo" },
        { text: "proxy", service: "proxy" },
        { text: "A secret is missing. Run ./nordtal.sh update on the host.", tone: "warn" },
      ],
    ])
    const [idle] = stagesOf([step({ step: "RESOLVE" })])
    expect(pillsOf(idle, "NOTHING_TO_DO")).toEqual([{ text: "nothing" }])
    expect(pillsOf(idle, "DONE")).toEqual([])
  })

  it("counts players moved and back, archives saved with their size, and archives pruned", () => {
    expect(
      texts([
        step({ step: "PLAYERS_MOVED", players: [{ from: "smp", to: "limbo", moved: 3, returned: 0 }] }),
        step({ step: "PLAYERS_BACK", players: [{ from: "smp", to: "limbo", moved: 0, returned: 2 }] }),
        step({ step: "PRUNE", pruned: [archive(10), archive(10)] }),
        step({ step: "SAVE_VOLUME", service: "smp", saved: [archive(1_000_000_000), archive(500_000_000)] }),
      ]),
    ).toEqual([
      ["3 players moved to limbo", "2 players returned"],
      ["2 archives saved", bytes(1_500_000_000), "2 pruned"],
    ])
  })

  it("names each standby with the times it came up and went down", () => {
    const [stage] = stagesOf([
      step({ step: "STANDBY_UP", service: "proxy-standby", finished: "2026-10-01T04:01:00Z" }),
      step({ step: "STANDBY_DOWN", service: "proxy-standby", finished: "2026-10-01T04:06:00Z" }),
    ])
    expect(pillsOf(stage).map((pill) => pill.text)).toEqual([
      "proxy-standby",
      `Ready at ${time("2026-10-01T04:01:00Z")}`,
      `Stopped at ${time("2026-10-01T04:06:00Z")}`,
    ])
  })

  it("counts images removed and the space freed, and what offsite added", () => {
    expect(
      texts([
        step({ step: "CLEANUP", imagesRemoved: [{ image: "a", bytes: 1_000_000_000 }], cacheFreed: 500_000_000 }),
        step({ step: "OFFSITE_COPY", offsite: { snapshot: "ab12", bytesAdded: 240_000_000 } }),
      ]),
    ).toEqual([["1 image removed", `${bytes(1_500_000_000)} freed`], [`${bytes(240_000_000)} added`]])
  })

  it("gives a stage that did nothing a pill that says so, and a left-out one its reason", () => {
    const stages = stagesOf([
      step({ step: "CLEANUP" }),
      step({ step: "OFFSITE_COPY", outcome: "SKIPPED", reason: "NO_REPOSITORY" }),
    ])
    expect(stages.map((stage) => pillsOf(stage))).toEqual([
      [{ text: "nothing" }],
      [{ text: "There is no offsite repository.", tone: "idle" }],
    ])
  })

  it("says no one was to move when the players step found nobody, and leaves a failed one to its reason", () => {
    expect(texts([step({ step: "PLAYERS_MOVED", players: [] }), step({ step: "PLAYERS_BACK" })])).toEqual([
      ["No players to move"],
    ])
    expect(texts([step({ step: "PLAYERS_MOVED", outcome: "FAILED", reason: "TOOL_FAILED" })])).toEqual([
      ["The tool failed."],
    ])
  })

  it("words a change as the server does: a fingerprint by its first eight, an unchanged version as unchanged", () => {
    const sha = "0123456789abcdef0123456789abcdef01234567"
    expect(
      texts([
        step({ step: "INSTALL", service: "proxy", changes: [{ artefact: "proxy", from: sha, to: "ffff" }] }),
        step({ step: "INSTALL", service: "smp", changes: [{ artefact: "smp", from: "1.0", to: "1.0" }] }),
      ]),
    ).toEqual([["proxy 01234567 → ffff", "smp 1.0, unchanged"]])
  })

  it("says a stage left out without a reason was skipped", () => {
    const [stage] = stagesOf([step({ step: "OFFSITE_COPY", outcome: "SKIPPED" })])
    expect(pillsOf(stage)).toEqual([{ text: "skipped", tone: "idle" }])
  })
})

describe("stageName - resolves stage labels by run kind", () => {
  it("uses Version lookup only for update runs and Preparation for other run kinds", () => {
    expect(stageName("RESOLVE", "UPDATE")).toBe("Version lookup")
    expect(stageName("RESOLVE", "BACKUP")).toBe("Preparation")
    expect(stageName("RESOLVE", "RESTORE")).toBe("Preparation")
    expect(stageName("RESOLVE", "RESTART")).toBe("Preparation")
    expect(stageName("RESOLVE")).toBe("Preparation")
  })
})
