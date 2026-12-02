import type { Dialogue, Words } from "@/lib/api"
import { useDrawLine } from "@/components/steward/message-editor/examples"
import type { Language } from "@/lib/npc"

export type DialogueWords = (text: string, language: Language) => string

/** Resolves building blocks in labels and dialogue without changing the editable source. */
export function useDialogueWords(): DialogueWords {
  const draw = useDrawLine()
  return (text, language) =>
    text.includes("{@") ? draw(text, "PLAIN", [], language, "npc").replace(/\{@[^{}]*\}/g, "") : text
}

export function displayWords(words: Words, draw: DialogueWords): Words {
  return { en: draw(words.en, "en"), de: draw(words.de, "de") }
}

export function displayDialogueWords(dialogue: Dialogue, draw: DialogueWords): Dialogue {
  return {
    ...dialogue,
    steps: dialogue.steps.map((step) => ({
      ...step,
      pages: step.pages.map((page) => displayWords(page, draw)),
      answers: step.answers.map((answer) => ({ ...answer, text: displayWords(answer.text, draw) })),
    })),
  }
}

/** Resolves a content impact link to the dialogue field the editor should open. */
export function dialogueFieldTarget(search: string) {
  const params = new URLSearchParams(search)
  const field = params.get("field")
  const language = params.get("lang") === "de" ? "de" : "en"
  if (field === "name")
    return { tab: "character", field: `npc-name:${language}`, language, step: undefined, page: undefined } as const
  const match = field?.match(/^steps\/([^/]+)\/(pages|answers)\/(\d+)$/)
  if (!match) return undefined
  const [, step, group, index] = match
  return {
    tab: "dialogue",
    step,
    page: group === "pages" ? Number(index) : 0,
    field: `${group === "pages" ? "step" : "answer"}-text:${step}:${index}:${language}`,
    language,
  } as const
}
