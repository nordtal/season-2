import { useRef, useState } from "react"

import { Button } from "@/components/ui/button"
import { PlusIcon, XIcon } from "@/components/ui/icons"
import { Input } from "@/components/ui/input"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

/** Edits a list of strings with wrapping chips and a named input. */
export function StringListInput({
  id,
  label,
  values,
  disabled,
  invalid,
  normalize = (text) => text.trim(),
  onChange,
  "aria-describedby": describedBy,
}: {
  id: string
  label: string
  values: string[]
  disabled: boolean
  invalid: boolean
  normalize?: (text: string) => string
  onChange: (values: string[]) => void
  "aria-describedby"?: string
}) {
  const [draft, setDraft] = useState("")
  const [duplicate, setDuplicate] = useState(-1)
  const input = useRef<HTMLInputElement>(null)
  const entry = normalize(draft)
  const problemId = duplicate === -1 ? undefined : `${id}-duplicate`
  const commit = () => {
    if (entry === "") return
    const index = values.findIndex((value) => normalize(value) === entry)
    if (index === -1) {
      onChange([...values, entry])
      setDraft("")
    }
    setDuplicate(index)
    input.current?.focus()
  }

  return (
    <div className="min-w-0">
      <div className="flex min-w-0 flex-wrap items-center gap-1.5 rounded-lg border border-input bg-control p-1.5">
        {values.length > 0 ? (
          <ul role="list" aria-label={label} className="contents">
            {values.map((value, index) => (
              <li
                key={`${value}-${index}`}
                className={cn(
                  "inline-flex max-w-full min-w-0 items-center gap-1 rounded-md border border-border py-0.5 pr-1 pl-2 text-sm",
                  duplicate === index && "border-destructive",
                )}
              >
                <span className="min-w-0 wrap-anywhere">{value}</span>
                <Button
                  type="button"
                  variant="ghost"
                  size="icon-sm"
                  disabled={disabled}
                  aria-label={t("steward.form.remove-named", { name: value })}
                  onClick={() => {
                    input.current?.focus()
                    onChange(values.filter((_, at) => at !== index))
                    setDuplicate(-1)
                  }}
                >
                  <XIcon aria-hidden />
                </Button>
              </li>
            ))}
          </ul>
        ) : null}
        <div className="flex min-w-field-sm flex-1 items-center gap-1.5">
          <Input
            ref={input}
            id={id}
            placeholder={t("steward.settings.add-entry")}
            value={draft}
            disabled={disabled}
            autoComplete="off"
            spellCheck={false}
            aria-invalid={invalid || duplicate !== -1}
            aria-describedby={[describedBy, problemId].filter(Boolean).join(" ") || undefined}
            className="flex-1 border-transparent"
            onChange={(event) => {
              setDraft(event.target.value)
              setDuplicate(-1)
            }}
            onKeyDown={(event) => {
              if (event.key === "Enter" && !event.nativeEvent.isComposing) {
                event.preventDefault()
                commit()
              }
            }}
          />
          <Button type="button" variant="ghost" size="sm" disabled={disabled || entry === ""} onClick={commit}>
            <PlusIcon aria-hidden />
            {t("steward.settings.add")}
          </Button>
        </div>
      </div>
      {duplicate === -1 ? null : (
        <p id={problemId} role="alert" className="mt-1 text-caption text-destructive">
          {t("steward.settings-kit.duplicate-entry")}
        </p>
      )}
    </div>
  )
}
