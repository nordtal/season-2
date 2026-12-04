import { useEffect, useId, useLayoutEffect, useRef, useState, type KeyboardEvent } from "react"

import type { Fill } from "@/components/steward/message-editor/examples"
import { CaretDownIcon, CheckIcon } from "@/components/ui/icons"
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

type Mode = "closed" | "hover" | "pinned"

export function ValueFormatChip({
  name,
  kind,
  value,
  styles,
  fill,
  onChange,
  onResume,
}: {
  name: string
  kind: string
  value: string | undefined
  styles: readonly string[]
  fill: Fill
  onChange: (style: string | undefined) => void
  onResume: () => void
}) {
  const titleId = useId()
  const trigger = useRef<HTMLButtonElement>(null)
  const list = useRef<HTMLDivElement>(null)
  const timer = useRef<number | undefined>(undefined)
  const [mode, setMode] = useState<Mode>("closed")
  const [active, setActive] = useState(0)
  const options = [undefined, ...styles]
  const selected = Math.max(0, options.indexOf(value))

  useEffect(() => () => window.clearTimeout(timer.current), [])
  useLayoutEffect(() => {
    if (mode === "pinned") list.current?.querySelectorAll<HTMLButtonElement>('[role="option"]')[active]?.focus()
  }, [active, mode])

  function openPinned() {
    window.clearTimeout(timer.current)
    setActive(selected)
    setMode("pinned")
  }

  function hover(next: "hover" | "closed", delay: number, pointer: string) {
    if (pointer !== "mouse" || mode === "pinned") return
    window.clearTimeout(timer.current)
    timer.current = window.setTimeout(() => setMode(next), delay)
  }

  function choose(style: string | undefined) {
    setMode("closed")
    if (style === value) onResume()
    else onChange(style)
  }

  function onOptionKey(event: KeyboardEvent, index: number) {
    switch (event.key) {
      case "ArrowDown":
        setActive((index + 1) % options.length)
        break
      case "ArrowUp":
        setActive((index + options.length - 1) % options.length)
        break
      case "Home":
        setActive(0)
        break
      case "End":
        setActive(options.length - 1)
        break
      case "Enter":
      case " ":
        choose(options[index])
        break
      case "Tab":
        setMode("closed")
        if (event.shiftKey) trigger.current?.focus()
        else onResume()
        break
      default:
        return
    }
    event.preventDefault()
    event.stopPropagation()
  }

  return (
    <Popover
      open={mode !== "closed"}
      onOpenChange={(open) => {
        if (open) openPinned()
        else {
          window.clearTimeout(timer.current)
          setMode("closed")
        }
      }}
    >
      <PopoverTrigger asChild>
        <button
          ref={trigger}
          type="button"
          data-chip-trigger
          aria-label={name}
          aria-haspopup="dialog"
          className="group mx-px inline-flex items-center gap-1 rounded-full border border-input bg-control px-1.5 align-middle text-inline leading-normal whitespace-nowrap text-mark focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none pointer-coarse:min-h-control pointer-coarse:px-2"
          style={{ textShadow: "none" }}
          onPointerEnter={(event) => hover("hover", 150, event.pointerType)}
          onPointerLeave={(event) => hover("closed", 200, event.pointerType)}
          onClick={(event) => {
            if (mode !== "hover") return
            event.preventDefault()
            openPinned()
          }}
          onKeyDown={(event) => {
            if (event.key !== "ArrowDown" && event.key !== "Enter" && event.key !== " ") return
            event.preventDefault()
            event.stopPropagation()
            openPinned()
          }}
        >
          {name}
          {value === undefined ? (
            <CaretDownIcon
              aria-hidden
              className="size-2.5 shrink-0 text-muted-foreground opacity-60 group-hover:opacity-100"
            />
          ) : (
            <span className="rounded-full bg-control-hover px-1 text-caption text-primary-text">{value}</span>
          )}
        </button>
      </PopoverTrigger>
      <PopoverContent
        role={mode === "hover" ? "group" : "dialog"}
        aria-labelledby={titleId}
        align="start"
        collisionPadding={8}
        className="w-64 max-w-[calc(100vw-(--spacing(4)))] p-1"
        onOpenAutoFocus={(event) => {
          event.preventDefault()
          if (mode === "pinned") list.current?.querySelector<HTMLButtonElement>('[tabindex="0"]')?.focus()
        }}
        onCloseAutoFocus={(event) => event.preventDefault()}
        onEscapeKeyDown={() => {
          if (mode === "pinned") trigger.current?.focus()
        }}
        onPointerEnter={() => window.clearTimeout(timer.current)}
        onPointerLeave={(event) => hover("closed", 200, event.pointerType)}
      >
        <div id={titleId} className="flex items-center justify-between gap-2 px-2 py-1 text-caption">
          <span>{name}</span>
          <span className="text-muted-foreground">{kind}</span>
        </div>
        <div ref={list} role="listbox" aria-labelledby={titleId}>
          {options.map((style, index) => (
            <button
              key={style ?? ""}
              type="button"
              role="option"
              aria-selected={value === style}
              tabIndex={mode === "pinned" && index === active ? 0 : -1}
              className={cn(
                "flex min-h-control w-full items-center gap-2 rounded-md px-2 text-start text-caption hover:bg-accent focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none",
                value === style && "bg-accent",
              )}
              onKeyDown={(event) => onOptionKey(event, index)}
              onClick={() => choose(style)}
            >
              <CheckIcon aria-hidden className={cn("size-3 shrink-0", value !== style && "invisible")} />
              <span>{style ?? t("steward.message-editor.default-style")}</span>
              <span className="ms-auto text-end text-muted-foreground">{fill(name, style)}</span>
            </button>
          ))}
        </div>
      </PopoverContent>
    </Popover>
  )
}
