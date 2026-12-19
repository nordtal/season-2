import { TrashIcon } from "@/components/ui/icons"

import type { DocumentItem, DocumentLine, DocumentLineStyle, DocumentPart, DocumentValue } from "@/lib/api"
import { holdsRequired, newLink, newText, withLine } from "@/lib/document-edit"
import { choice, t } from "@/lib/texts"
import {
  AddButton,
  CodeMark,
  IconButton,
  ImageField,
  Labelled,
  Required,
  TextField,
  WhenField,
  type Context,
} from "@/components/steward/document-fields"
import { Input } from "@/components/ui/input"
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"

const STYLES: DocumentLineStyle[] = ["TITLE", "HEADING"]

/** Editable lines of a text, menu item or menu label document part. */
export function TextBlock({
  part,
  context,
  set,
}: {
  part: DocumentPart
  context: Context
  set: (change: (part: DocumentPart) => DocumentPart | undefined) => void
}) {
  const { view } = context
  const menu = part.type === "ITEM" || part.type === "LABEL"
  // An item or label drawn once per entry also names the entry's values.
  const entry = menu ? view.declaration.slots.find((slot) => slot.id === part.slot)?.values : undefined
  return (
    <>
      {(part.lines ?? []).map((line, index) => (
        <LineEditor
          key={index}
          line={line}
          context={context}
          styled={!view.game}
          entry={entry}
          removable={(part.lines?.length ?? 0) > 1 && !(line.list && holdsRequired(view.declaration, [line.list]))}
          onLine={(next) => set((it) => withLine(it, index, next))}
        />
      ))}
      {part.type === "LABEL" ? null : (
        <AddButton
          label={t("steward.document-editor.add-line")}
          onPress={() => set((it) => ({ ...it, lines: [...(it.lines ?? []), { text: newText(context.languages) }] }))}
        />
      )}
    </>
  )
}

/** One line of a document text block with optional Discord heading style and condition. */
export function LineEditor({
  line,
  context,
  styled,
  entry,
  removable,
  onLine,
}: {
  line: DocumentLine
  context: Context
  /** Whether the line offers a title or heading, which only Discord draws. */
  styled: boolean
  entry: Record<string, DocumentValue> | undefined
  removable: boolean
  onLine: (line: DocumentLine | undefined) => void
}) {
  const { view } = context
  const listed = line.list ? view.declaration.slots.find((slot) => slot.id === line.list)?.values : undefined
  const item = entry || listed ? { ...entry, ...listed } : undefined
  return (
    <div className="flex min-w-0 flex-col gap-1">
      <div className="flex min-w-0 flex-wrap items-center gap-1">
        {line.list ? (
          <CodeMark slot={line.list} />
        ) : !styled ? null : (
          <Select
            value={line.style ?? "PLAIN"}
            onValueChange={(next) => onLine({ ...line, style: STYLES.find((style) => style === next) })}
          >
            <SelectTrigger
              aria-label={t("steward.document-editor.style", { style: choice(line.style ?? "PLAIN") })}
              className="w-24"
            >
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {(["PLAIN", ...STYLES] as const).map((style) => (
                <SelectItem key={style} value={style}>
                  {t("steward.document-editor.style", { style: choice(style) })}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        )}
        <span className="flex-1" />
        <WhenField
          view={view}
          of="LINE"
          values={entry}
          globals={context.globals}
          when={line.when}
          onWhen={(when) => onLine({ ...line, when })}
        />
        {removable ? (
          <IconButton label={t("steward.document-editor.remove")} onPress={() => onLine(undefined)}>
            <TrashIcon aria-hidden />
          </IconButton>
        ) : null}
      </div>
      <TextField
        text={line.text}
        context={context}
        values={item}
        onText={(text) => onLine({ ...line, text })}
        multiline
      />
    </div>
  )
}

/** Editable button, link, select or modal field inside a document row or section. */
export function ItemEditor({
  item,
  context,
  onItem,
}: {
  item: DocumentItem
  context: Context
  onItem: (item: DocumentItem | undefined) => void
}) {
  const { view } = context
  const slot = item.slot ? view.declaration.slots.find((each) => each.id === item.slot) : undefined
  const locked = slot?.required === true
  return (
    <div className="flex min-w-0 flex-col gap-1">
      <div className="flex min-w-0 flex-wrap items-center gap-1">
        {item.slot ? (
          <CodeMark slot={item.slot} />
        ) : (
          <span className="text-caption">{t("steward.document-editor.link")}</span>
        )}
        <span className="flex-1" />
        <WhenField
          view={view}
          globals={context.globals}
          when={item.when}
          onWhen={(when) => onItem({ ...item, when })}
        />
        {locked ? (
          <Required />
        ) : (
          <IconButton label={t("steward.document-editor.remove")} onPress={() => onItem(undefined)}>
            <TrashIcon aria-hidden />
          </IconButton>
        )}
      </div>
      {item.slot === undefined ? (
        <Input
          aria-label={t("steward.document-editor.link")}
          value={item.link ?? ""}
          inputMode="url"
          onChange={(event) => onItem({ ...item, link: event.target.value })}
        />
      ) : null}
      {item.label !== undefined || item.slot === undefined || slot?.type === "BUTTON" || slot?.type === "INPUT" ? (
        <Labelled label={t("steward.document-editor.label")}>
          <TextField text={item.label} context={context} onText={(label) => onItem({ ...item, label })} />
        </Labelled>
      ) : null}
      {item.placeholder !== undefined || slot?.type === "SELECT" ? (
        <Labelled label={t("steward.document-editor.placeholder")}>
          <TextField
            text={item.placeholder}
            context={context}
            onText={(placeholder) => onItem({ ...item, placeholder })}
          />
        </Labelled>
      ) : null}
      {item.option !== undefined ? (
        <Labelled label={t("steward.document-editor.option")}>
          <TextField
            text={item.option}
            context={context}
            values={slot?.values}
            onText={(option) => onItem({ ...item, option })}
          />
        </Labelled>
      ) : null}
    </div>
  )
}

/** A section's button or thumbnail. A slot's button stays a button. */
export function SectionBeside({
  part,
  context,
  set,
}: {
  part: DocumentPart
  context: Context
  set: (change: (part: DocumentPart) => DocumentPart | undefined) => void
}) {
  const beside = part.button ? "BUTTON" : "THUMBNAIL"
  return (
    <div className="flex min-w-0 flex-col gap-1">
      <Select
        value={beside}
        disabled={part.button?.slot !== undefined}
        onValueChange={(next) =>
          set((it) =>
            next === "BUTTON"
              ? { ...it, button: newLink(context.languages), thumbnail: undefined }
              : { ...it, button: undefined, thumbnail: "" },
          )
        }
      >
        <SelectTrigger aria-label={t("steward.document-editor.beside", { part: choice(beside) })} className="w-36">
          <SelectValue />
        </SelectTrigger>
        <SelectContent>
          {(["BUTTON", "THUMBNAIL"] as const).map((each) => (
            <SelectItem key={each} value={each}>
              {t("steward.document-editor.beside", { part: choice(each) })}
            </SelectItem>
          ))}
        </SelectContent>
      </Select>
      {part.button ? (
        <ItemEditor
          item={part.button}
          context={context}
          onItem={(button) => set((it) => ({ ...it, button, thumbnail: button ? undefined : "" }))}
        />
      ) : (
        <ImageField address={part.thumbnail ?? ""} onAddress={(thumbnail) => set((it) => ({ ...it, thumbnail }))} />
      )}
    </div>
  )
}
