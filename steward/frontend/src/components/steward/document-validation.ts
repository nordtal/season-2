import type { Document, DocumentDeclaration, DocumentProblem } from "@/lib/api"
import { useDocumentDrawing } from "@/lib/queries"
import { useDebounced } from "@/lib/use-debounced"
import { PAUSE_MS } from "@/components/steward/message-editor/document-preview"

export function useDocumentValidation(
  declaration: DocumentDeclaration,
  draft: Document,
  language: string,
  enabled = true,
) {
  const settled = useDebounced(draft, PAUSE_MS)
  const drawing = useDocumentDrawing(declaration, settled, language, enabled)
  if (!enabled) {
    return { checking: false, failed: false, problems: undefined }
  }
  const checking = JSON.stringify(settled) !== JSON.stringify(draft) || drawing.isPlaceholderData || drawing.isPending
  return {
    checking,
    failed: drawing.isError,
    problems: checking ? undefined : drawing.data?.problems,
  }
}

export function firstBlockingProblem(problems: readonly DocumentProblem[], language: string) {
  const errors = problems.filter((problem) => problem.error)
  return (
    errors.find((problem) => problem.language === language) ??
    errors.find((problem) => problem.language !== undefined) ??
    errors[0]
  )
}
