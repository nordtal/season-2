import { useEffect, useRef } from "react"
import { defaultKeymap, history, historyKeymap } from "@codemirror/commands"
import { json } from "@codemirror/lang-json"
import { yaml } from "@codemirror/lang-yaml"
import { ensureSyntaxTree, HighlightStyle, syntaxHighlighting, syntaxTree } from "@codemirror/language"
import { linter, lintGutter, type Diagnostic } from "@codemirror/lint"
import { Compartment, EditorState, type Extension } from "@codemirror/state"
import { EditorView, keymap, lineNumbers } from "@codemirror/view"
import { tags } from "@lezer/highlight"

import { atMost, useTier } from "@/lib/viewport"
import { t } from "@/lib/texts"

/** Whether the editor parses this file's syntax by extension. */
function isStructured(path: string): boolean {
  return /\.(?:ya?ml|json)$/i.test(path)
}

/** Collects parse-error nodes from the current syntax tree. */
function syntaxDiagnostics(state: EditorState): Diagnostic[] {
  const tree = ensureSyntaxTree(state, state.doc.length, 50) ?? syntaxTree(state)
  const found: Diagnostic[] = []
  tree.iterate({
    enter: (node) => {
      if (!node.type.isError) return
      found.push({
        from: node.from,
        to: Math.max(node.to, Math.min(node.from + 1, state.doc.length)),
        severity: "error",
        message: t("steward.settings.syntax-error"),
      })
    },
  })
  return found
}

/** The formats the editor reads, by a file's extension; any other file is plain text. */
function language(path: string, report: (count: number) => void): Extension[] {
  const syntaxErrors = linter((view) => {
    const found = syntaxDiagnostics(view.state)
    report(found.length)
    return found
  })
  if (/\.ya?ml$/i.test(path)) return [yaml(), syntaxErrors]
  if (/\.json$/i.test(path)) return [json(), syntaxErrors]
  return []
}

const highlight = HighlightStyle.define([
  { tag: [tags.propertyName, tags.definition(tags.propertyName)], color: "var(--mark)" },
  { tag: [tags.string, tags.special(tags.string)], color: "var(--success)" },
  { tag: [tags.number, tags.bool, tags.null, tags.atom], color: "var(--warning)" },
  { tag: [tags.comment, tags.meta], color: "var(--muted-foreground)" },
])

const theme = EditorView.theme({
  "&": { fontSize: "inherit" },
  "&.cm-focused": { outline: "none" },
  ".cm-scroller": { fontFamily: "inherit", lineHeight: "1.5rem" },
  ".cm-content": { caretColor: "var(--foreground)", padding: "0.5rem 0" },
  ".cm-gutters": { backgroundColor: "transparent", border: "none", color: "var(--muted-foreground)" },
  ".cm-lineNumbers .cm-gutterElement": { paddingLeft: "0.5rem", paddingRight: "0.5rem" },
  ".cm-lintRange-error": { backgroundImage: "none", textDecoration: "underline wavy var(--destructive)" },
  ".cm-tooltip": {
    backgroundColor: "var(--popover)",
    color: "var(--popover-foreground)",
    borderColor: "var(--border)",
  },
  "&.cm-focused .cm-selectionBackground, .cm-selectionBackground": { backgroundColor: "var(--accent)" },
})

/**
 * A file's text with its format's colours and its syntax errors marked. The text stays the parent's: a change outside, such as a discard, replaces the document.
 */
export function CodeEditor({
  path,
  value,
  onChange,
  onErrors,
  readOnly,
  lineWrap,
  label,
}: {
  path: string
  value: string
  onChange: (text: string) => void
  onErrors?: (count: number) => void
  readOnly: boolean
  lineWrap?: boolean
  label: string
}) {
  const host = useRef<HTMLDivElement>(null)
  const view = useRef<EditorView>(null)
  const wrap = useRef(new Compartment())
  const wide = !atMost(useTier(), "tablet")
  const wrapping = lineWrap ?? !wide
  // The editor is made once per file and reads these at its own pace, so neither recreates it.
  const latest = useRef({ value, onChange, onErrors, wrapping })

  useEffect(() => {
    latest.current.onChange = onChange
    latest.current.onErrors = onErrors
    latest.current.wrapping = wrapping
  }, [onChange, onErrors, wrapping])

  useEffect(() => {
    const structured = isStructured(path)
    const report = (count: number) => latest.current.onErrors?.(count)
    const editor = new EditorView({
      parent: host.current!,
      state: EditorState.create({
        doc: latest.current.value,
        extensions: [
          history(),
          keymap.of([...defaultKeymap, ...historyKeymap]),
          language(path, report),
          lineNumbers(),
          lintGutter(),
          syntaxHighlighting(highlight),
          theme,
          wrap.current.of(latest.current.wrapping ? EditorView.lineWrapping : []),
          EditorState.readOnly.of(readOnly),
          EditorView.contentAttributes.of({ "aria-label": label, spellcheck: "false" }),
          EditorView.updateListener.of((update) => {
            if (update.docChanged) {
              latest.current.onChange(update.state.doc.toString())
              report(structured ? syntaxDiagnostics(update.state).length : 0)
            }
          }),
        ],
      }),
    })
    view.current = editor
    report(structured ? syntaxDiagnostics(editor.state).length : 0)
    return () => editor.destroy()
  }, [path, readOnly, label])

  useEffect(() => {
    const editor = view.current
    if (!editor) return
    editor.dispatch({ effects: wrap.current.reconfigure(wrapping ? EditorView.lineWrapping : []) })
  }, [wrapping])

  useEffect(() => {
    latest.current.value = value
    const editor = view.current
    if (!editor || editor.state.doc.toString() === value) return
    editor.dispatch({ changes: { from: 0, to: editor.state.doc.length, insert: value } })
  }, [value])

  return (
    <div
      ref={host}
      className="min-h-64 w-full shrink-0 overflow-hidden rounded-lg border border-input bg-card font-mono text-caption focus-within:border-ring focus-within:ring-3 focus-within:ring-ring/50 max-md:text-base"
    />
  )
}
