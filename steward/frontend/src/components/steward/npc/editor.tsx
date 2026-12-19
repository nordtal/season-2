import { ArrowLeftIcon } from "@/components/ui/icons"
import { Link, useLocation, useNavigate } from "@tanstack/react-router"
import { useMemo } from "react"
import { toast } from "sonner"

import type { Npc, NpcView } from "@/lib/api"
import { addStepAt, arranged, inReadingOrder, overlapping, placeStep, setStart, stepNumbers } from "@/lib/npc"
import { atMost, useTier } from "@/lib/viewport"
import { setNpcDraft, useNpcDraft } from "@/lib/npc-drafts"
import { NPCS_PATH } from "@/lib/npc-paths"
import { useNpc } from "@/lib/queries-npcs"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"
import { AskThenAct } from "@/components/steward/ask-then-act"
import { PageHead } from "@/components/steward/page-head"
import { StepCanvas } from "@/components/steward/npc/graph"
import { NpcEditorWaiting } from "@/components/steward/npc/inspector-chrome"
import { NpcHeaderActions, NpcStatus } from "@/components/steward/npc/header-actions"
import { dialogueFieldTarget, displayDialogueWords, useDialogueWords } from "@/components/steward/npc/dialogue-words"
import { DialoguePlaythrough } from "@/components/steward/npc/playthrough"
import { NpcSettings } from "@/components/steward/npc/settings"
import { NarrowDialogueView } from "@/components/steward/npc/step-list"
import { InspectorEmpty, InspectorHeader, InspectorPreview, StepPanel } from "@/components/steward/npc/step-panel"
import { NpcVersions } from "@/components/steward/npc/versions"
import { PublishAsk, PublishConflict } from "@/components/steward/npc/publish-ask"
import { useNpcEditorState } from "@/components/steward/npc/use-npc-editor"
import { QueryState } from "@/components/steward/query-state"
import { Hint } from "@/components/steward/status"
import { Button } from "@/components/ui/button"
import { ScrollArea } from "@/components/ui/scroll-area"
import { TabsContent } from "@/components/ui/tabs"
import { PageTabList, PageTabs, useRouteTab } from "@/components/steward/page-tabs"

export { npcTitle } from "@/lib/npc"

/**
 * The editor of one NPC. Every change goes into a browser draft with undo history; Publish sends the whole draft
 * against the version it was read at, and a draft that equals what is published is no draft.
 */

const NPC_TABS = ["dialogue", "character"] as const

/** The tab's earlier name, which old links still use. */
const NPC_TAB_ALIASES = { settings: "character" } as const

export function NpcEditor({ id }: { id: string }) {
  const search = useLocation({ select: (location) => location.searchStr })
  const linkedField = dialogueFieldTarget(search)
  const draft = useNpcDraft(id)
  // A draft that was never published lives in this browser alone, so asking the server for it only answers 404.
  const query = useNpc(id, draft?.base !== 0)
  // An NPC that was never published answers 404 and lives in its draft alone, so a draft shows whatever the read says.
  const shown = draft ? { published: query.data } : query.data ? { published: query.data } : undefined
  return (
    <QueryState
      query={{
        data: shown,
        error: draft ? null : query.error,
        isPending: shown === undefined && query.isPending,
        fetchStatus: query.fetchStatus,
        refetch: () => void query.refetch(),
      }}
    >
      {(open) => {
        const npc = draft?.npc ?? open?.published?.npc
        if (open === undefined || npc === undefined) return <NpcEditorWaiting />
        return (
          <Editor
            key={`${id}:${linkedField?.field ?? ""}`}
            linkedField={linkedField}
            npc={npc}
            base={draft?.base ?? open.published?.version ?? 0}
            published={open.published}
            dirty={draft !== undefined}
          />
        )
      }}
    </QueryState>
  )
}

function Editor({
  npc,
  base,
  published,
  dirty,
  linkedField,
}: {
  npc: Npc
  /** The version the draft was read at, 0 for an NPC that was never published. */
  base: number
  published: NpcView | undefined
  dirty: boolean
  linkedField: ReturnType<typeof dialogueFieldTarget>
}) {
  const navigate = useNavigate()
  const tier = useTier()
  /** A tablet uses the narrow step list instead of a cramped canvas. */
  const isDesktop = !atMost(tier, "tablet")
  const [tab, setTab] = useRouteTab(NPC_TABS, {
    fallback: linkedField?.tab ?? "dialogue",
    aliases: NPC_TAB_ALIASES,
  })

  const state = useNpcEditorState({ npc, base, published, dirty, linkedField, isDesktop, tab, setTab })
  const {
    following,
    setFollowing,
    menus,
    publish,
    remove,
    setPicked,
    selectedStep,
    selectedEdge,
    setSelectedEdge,
    mobileInspectorOpen,
    setMobileInspectorOpen,
    previewPage,
    setPreviewPage,
    previewOpen,
    togglePreview,
    language,
    setLanguage,
    problemsOpen,
    setProblemsOpen,
    versions,
    setVersions,
    discardOpen,
    setDiscardOpen,
    conflict,
    setConflict,
    publishAsk,
    setPublishAsk,
    playOnMe,
    fitSignal,
    setFitSignal,
    panSignal,
    setPanSignal,
    sizes,
    measuredSizes,
    bumpSizes,
    edit,
    applyEdit,
    undo,
    redo,
    clearHistory,
    canUndo,
    canRedo,
    title,
    focusField,
    measured,
    tooLong,
    problems,
    warnings,
    handleDeleteStep,
    handleLinkPort,
    addAndOpen,
    handleAddLinked,
    handleAddStepToolbar,
    handleQuickNext,
    handleSelectIssue,
    askPublish,
    send,
    startPlaying,
  } = state

  // Deterministic hierarchical DAG auto-layout is the default layout so cards never overlap or churn manual x/y.
  const words = useDialogueWords()
  const arrangedDialogue = useMemo(() => arranged(npc, measuredSizes).dialogue, [npc, measuredSizes])
  const displayDialogue = displayDialogueWords(arrangedDialogue, words)
  const outlineDialogue = displayDialogueWords(npc.dialogue, words)
  const live = published?.version ?? 0
  const selectedNumber = selectedStep ? (stepNumbers(npc.dialogue).get(selectedStep.id) ?? 1) : 1

  const inspectorBody = selectedStep ? (
    <div className="flex min-h-0 flex-1 flex-col overflow-hidden">
      <InspectorHeader
        npc={npc}
        step={selectedStep}
        number={selectedNumber}
        edit={edit}
        onDeleteStep={handleDeleteStep}
        onClose={isDesktop ? undefined : () => setMobileInspectorOpen(false)}
      />
      <ScrollArea
        className={cn(
          "min-h-0 flex-1",
          previewOpen &&
            "after:pointer-events-none after:absolute after:inset-x-0 after:bottom-0 after:h-4 after:bg-linear-to-t after:from-popover after:to-transparent",
        )}
      >
        <div className={cn("px-3 py-2.5", previewOpen && "pb-4")}>
          <StepPanel
            npc={npc}
            step={selectedStep}
            menus={menus.data ?? []}
            measured={measured}
            edit={edit}
            onSelectPage={setPreviewPage}
            onQuickNext={handleQuickNext}
            onAddLinked={handleAddLinked}
            onFocusField={focusField}
          />
        </div>
      </ScrollArea>
      <InspectorPreview
        npc={npc}
        step={selectedStep}
        pageIndex={previewPage}
        language={language}
        measured={measured}
        open={previewOpen}
        onToggle={togglePreview}
        onSelectPage={setPreviewPage}
      />
    </div>
  ) : (
    <InspectorEmpty npc={npc} />
  )

  return (
    <div
      data-viewport-frame={tab === "dialogue" ? "xl" : undefined}
      className={cn("flex flex-col", tab === "dialogue" && "xl:min-h-0 xl:flex-1")}
    >
      <PageTabs
        value={tab}
        onValueChange={setTab}
        className={cn("gap-3", tab === "dialogue" && "xl:flex xl:min-h-0 xl:flex-1 xl:flex-col")}
      >
        <PageHead
          title={title}
          state={<NpcStatus live={live} dirty={dirty} />}
          back={
            <Hint tip={t("steward.npcs.back")}>
              <Button asChild variant="ghost" size="icon">
                <Link {...NPCS_PATH} aria-label={t("steward.npcs.back")}>
                  <ArrowLeftIcon aria-hidden />
                </Link>
              </Button>
            </Hint>
          }
          actions={
            <NpcHeaderActions
              npc={npc}
              live={live}
              dirty={dirty}
              playing={playOnMe.playing}
              starting={playOnMe.starting}
              publishing={publish.isPending}
              problems={problems}
              warnings={warnings}
              problemsOpen={problemsOpen}
              onProblemsOpenChange={setProblemsOpen}
              onSelectIssue={handleSelectIssue}
              onDiscard={() => setDiscardOpen(true)}
              onVersions={() => setVersions(true)}
              onPlay={startPlaying}
              onCancelPlay={playOnMe.cancel}
              onFollow={() => setFollowing(true)}
              onPublish={askPublish}
            />
          }
          tabs={
            <PageTabList tabs={NPC_TABS.map((value) => ({ value, label: t("steward.npcs.tab", { tab: value }) }))} />
          }
        />

        <TabsContent value="dialogue" className="flex flex-col items-start gap-2 xl:min-h-0 xl:flex-1">
          {isDesktop ? (
            <div className="flex min-h-96 w-full flex-1 overflow-hidden rounded-lg border bg-background">
              <div className="relative min-w-0 flex-1 overflow-hidden">
                <StepCanvas
                  dialogue={displayDialogue}
                  menus={menus.data ?? []}
                  selected={selectedStep?.id ?? null}
                  selectedEdge={selectedEdge}
                  tooLong={tooLong}
                  language={language}
                  canUndo={canUndo}
                  canRedo={canRedo}
                  fitSignal={fitSignal}
                  panSignal={panSignal}
                  sizes={sizes}
                  onSizesChange={bumpSizes}
                  onSelect={(id) => {
                    setPicked(id)
                    setPreviewPage(0)
                    if (id !== null) setPanSignal((n) => n + 1)
                  }}
                  onSelectEdge={setSelectedEdge}
                  onFocusSelectedText={(id) => focusField(`step-text:${id}:0:en`)}
                  onPlace={(id, x, y) =>
                    edit((draft) =>
                      placeStep(overlapping(draft.dialogue, sizes) ? arranged(draft, sizes) : draft, id, x, y, sizes),
                    )
                  }
                  onLink={handleLinkPort}
                  onCreateFromPort={(sourceId, port, x, y) =>
                    addAndOpen((draft) => addStepAt(draft, x, y, sizes), { sourceId, port })
                  }
                  onAddLinked={handleAddLinked}
                  onCreateAt={(x, y) => addAndOpen((draft) => addStepAt(draft, x, y, sizes))}
                  onMoveStart={(targetId) => edit((draft) => setStart(draft, targetId))}
                  onAddStep={handleAddStepToolbar}
                  onArrange={() => {
                    edit((draft) => inReadingOrder(arranged(draft, sizes)))
                    setFitSignal({ fitAll: false })
                    toast(t("steward.npcs.arranged"), {
                      action: { label: t("steward.npcs.undo"), onClick: () => undo() },
                    })
                  }}
                  onUndo={undo}
                  onRedo={redo}
                  onLanguage={setLanguage}
                />
              </div>
              <aside
                aria-label={
                  selectedStep ? t("steward.npcs.step-number", { number: selectedNumber }) : t("steward.npcs.graph")
                }
                className="flex w-72 shrink-0 flex-col border-l border-border bg-card text-card-foreground xl:w-npc-inspector"
              >
                {inspectorBody}
              </aside>
            </div>
          ) : (
            <NarrowDialogueView
              dialogue={outlineDialogue}
              menus={menus.data ?? []}
              selected={selectedStep?.id ?? null}
              selectedNumber={selectedNumber}
              tooLong={tooLong}
              language={language}
              canUndo={canUndo}
              canRedo={canRedo}
              inspectorOpen={mobileInspectorOpen}
              inspectorBody={inspectorBody}
              onSelect={(id) => {
                setPicked(id)
                setPreviewPage(0)
                setMobileInspectorOpen(true)
              }}
              onInspectorOpenChange={setMobileInspectorOpen}
              onAddStep={handleAddStepToolbar}
              onUndo={undo}
              onRedo={redo}
              onLanguage={setLanguage}
            />
          )}
        </TabsContent>

        <TabsContent value="character" className="mt-4">
          <NpcSettings
            npc={npc}
            published={published?.npc}
            measured={measured}
            edit={edit}
            onDelete={async () => {
              if (published) await remove.mutateAsync({ id: npc.id, version: base })
              clearHistory()
              // Leaving first keeps the editor from reading an NPC that is gone.
              await navigate({ ...NPCS_PATH, replace: true })
              setNpcDraft(npc.id, undefined)
              toast.success(t("steward.npcs.deleted", { name: title }))
            }}
          />
        </TabsContent>
      </PageTabs>

      {following ? (
        <DialoguePlaythrough
          npc={npc}
          selected={selectedStep?.id}
          language={language}
          menus={menus.data ?? []}
          measured={measured}
          onClose={() => setFollowing(false)}
        />
      ) : null}
      {live > 0 ? (
        <NpcVersions
          id={npc.id}
          name={title}
          open={versions}
          onOpenChange={setVersions}
          onLoad={(version) => {
            const restored = version.npc ?? (version.dialogue ? { ...npc, dialogue: version.dialogue } : undefined)
            if (restored === undefined) return
            applyEdit(() => restored)
            setPicked(restored.dialogue.start)
            setSelectedEdge(null)
            setPreviewPage(0)
            setVersions(false)
            setFitSignal({ fitAll: true })
            toast.success(t("steward.npcs.loaded", { number: version.number }), {
              description: t("steward.npcs.loaded-undo"),
            })
          }}
        />
      ) : null}

      <AskThenAct
        open={discardOpen}
        onOpenChange={setDiscardOpen}
        title={t("steward.npcs.discard-ask", { name: title })}
        description={live > 0 ? t("steward.npcs.discard-note", { version: base }) : undefined}
        action={t("steward.npcs.discard")}
        destructive
        act={async () => {
          clearHistory()
          // An NPC that was never published has nothing left once its draft goes, so the list opens first.
          if (live === 0) await navigate({ ...NPCS_PATH, replace: true })
          setNpcDraft(npc.id, undefined)
        }}
      />

      <PublishAsk
        open={publishAsk}
        onOpenChange={setPublishAsk}
        npc={npc}
        name={title}
        published={published}
        menus={menus.data ?? []}
        onPublish={() => send(base)}
      />

      <PublishConflict
        open={conflict}
        onOpenChange={setConflict}
        name={title}
        live={live}
        base={base}
        overwriting={publish.isPending || live === base}
        onLoadLive={() => {
          clearHistory()
          setNpcDraft(npc.id, undefined)
        }}
        onOverwrite={() => send(live)}
      />
    </div>
  )
}
