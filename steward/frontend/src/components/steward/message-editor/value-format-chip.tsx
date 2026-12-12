import { useId, useLayoutEffect, useRef, useState, type KeyboardEvent } from "react"

import type { Fill } from "@/components/steward/message-editor/examples"
import { Hint } from "@/components/steward/status"
import { CaretDownIcon, CheckIcon } from "@/components/ui/icons"
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover"
import { t } from "@/lib/texts"
import { cn } from "@/lib/utils"

export function ValueFormatChip({
  name,
  kind,
  value,
  styles,
  fill,
  selected: isSelected,
  onSelect,
  onChange,
  onResume,
}: {
  name: string
  kind: string
  value: string | undefined
  styles: readonly string[]
  fill: Fill
  selected?: boolean
  onSelect?: () => void
  onChange: (style: string | undefined) => void
  onResume: () => void
}) {
  const titleId = useId()
  const trigger = useRef<HTMLButtonElement>(null)
  const list = useRef<HTMLDivElement>(null)
  const [open, setOpen] = useState(false)
  const [active, setActive] = useState(0)
  const options = [undefined, ...styles]
  const current = Math.max(0, options.indexOf(value))

  useLayoutEffect(() => {
    if (open) list.current?.querySelectorAll<HTMLButtonElement>('[role="option"]')[active]?.focus()
  }, [active, open])

  function openMenu() {
    setActive(current)
    setOpen(true)
  }

  function choose(style: string | undefined) {
    setOpen(false)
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
        setOpen(false)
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
      open={open}
      onOpenChange={(next) => {
        if (next) openMenu()
        else setOpen(false)
      }}
    >
      <Hint tip={fill(name, value)}>
        <PopoverTrigger asChild>
          <button
            ref={trigger}
            type="button"
            data-chip-trigger
            data-chip-selected={isSelected || undefined}
            aria-label={name}
            aria-haspopup="dialog"
            className={cn(
              "group mx-px inline-flex cursor-pointer items-center gap-1 rounded-full border border-input bg-control px-1.5 align-baseline font-mono text-badge whitespace-nowrap text-mark transition-colors hover:bg-control-hover focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none",
              isSelected && "border-primary bg-primary/25 ring-2 ring-primary/50",
            )}
            style={{ textShadow: "none" }}
            onMouseDown={(event) => {
              event.preventDefault()
              onSelect?.()
            }}
            onKeyDown={(event) => {
              if (event.key !== "ArrowDown" && event.key !== "Enter" && event.key !== " ") return
              event.preventDefault()
              event.stopPropagation()
              openMenu()
            }}
          >
            {name}
            {value === undefined ? (
              <CaretDownIcon
                aria-hidden
                className="size-3 shrink-0 text-muted-foreground opacity-60 group-hover:opacity-100"
              />
            ) : (
              <span className="rounded-full bg-control-hover px-1 text-caption text-primary-text">{value}</span>
            )}
          </button>
        </PopoverTrigger>
      </Hint>
      <PopoverContent
        role="dialog"
        aria-labelledby={titleId}
        align="start"
        collisionPadding={8}
        className="w-64 max-w-[calc(100vw-(--spacing(4)))] p-1"
        onOpenAutoFocus={(event) => {
          event.preventDefault()
          list.current?.querySelector<HTMLButtonElement>('[tabindex="0"]')?.focus()
        }}
        onCloseAutoFocus={(event) => event.preventDefault()}
        onEscapeKeyDown={() => trigger.current?.focus()}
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
              tabIndex={open && index === active ? 0 : -1}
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
