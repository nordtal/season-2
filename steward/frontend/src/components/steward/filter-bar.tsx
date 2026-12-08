import { CheckIcon, FunnelSimpleIcon, MagnifyingGlassIcon, XIcon } from "@/components/ui/icons"
import type { Icon } from "@/components/ui/icons"
import { useState, type KeyboardEvent, type ReactNode, type Ref } from "react"
import { cn } from "@/lib/utils"

import { t } from "@/lib/texts"
import { Kbd } from "@/components/steward/kbd"
import { useScrollFade } from "@/components/steward/scroll-fade"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { InputGroup, InputGroupAddon, InputGroupButton, InputGroupInput } from "@/components/ui/input-group"
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover"

/** Standard debounce delay for live list search fields. */
export const SEARCH_DELAY_MS = 150

/**
 * The row wraps only when the controls do not fit on one line. The field is never narrower than half a phone.
 */
export function FilterBar({
  children,
  className,
  ref,
}: {
  children: ReactNode
  className?: string
  ref?: Ref<HTMLDivElement>
}) {
  return (
    <div ref={ref} data-slot="filter-bar" className={cn("flex flex-wrap items-center gap-2", className)}>
      {children}
    </div>
  )
}

/**
 * The one search field of every list, styled here alone. With `onSubmit` it filters on Enter only, as an exact match must.
 *
 * Clearing submits the empty value at once.
 */
export function SearchField({
  value,
  onValueChange,
  onSubmit,
  onKeyDown,
  inputRef,
  shortcut,
  label,
  placeholder = t("steward.settings.search"),
  inputMode,
  compact,
}: {
  value: string
  onValueChange: (value: string) => void
  onSubmit?: (value: string) => void
  onKeyDown?: (event: KeyboardEvent<HTMLInputElement>) => void
  inputRef?: Ref<HTMLInputElement>
  shortcut?: string
  inputMode?: "numeric"
  label: string
  placeholder?: string
  compact?: boolean
}) {
  const clear = () => {
    onValueChange("")
    onSubmit?.("")
  }
  // A basis of 0, so the row wraps on the field's minimum width and not on a wider wish.
  const field = (
    <InputGroup className={cn(!onSubmit && "flex-1 basis-0", !onSubmit && (compact ? "min-w-0" : "min-w-44"))}>
      <InputGroupAddon>
        <MagnifyingGlassIcon aria-hidden />
      </InputGroupAddon>
      <InputGroupInput
        ref={inputRef}
        type="search"
        enterKeyHint="search"
        inputMode={inputMode}
        aria-label={label}
        placeholder={placeholder}
        value={value}
        autoComplete="off"
        spellCheck={false}
        onChange={(event) => onValueChange(event.target.value)}
        onKeyDown={(event) => {
          onKeyDown?.(event)
          if (event.defaultPrevented || event.key !== "Escape") return
          if (value !== "") {
            event.preventDefault()
            clear()
          } else {
            event.currentTarget.blur()
          }
        }}
        className="[&::-webkit-search-cancel-button]:hidden"
      />
      {value !== "" ? (
        <InputGroupAddon align="inline-end">
          <InputGroupButton
            size="icon-xs"
            aria-label={t("steward.settings.clear-search")}
            onClick={(event) => {
              event.currentTarget.closest('[data-slot="input-group"]')?.querySelector("input")?.focus()
              clear()
            }}
          >
            <XIcon aria-hidden />
          </InputGroupButton>
        </InputGroupAddon>
      ) : shortcut ? (
        <InputGroupAddon align="inline-end" className="hidden sm:flex pointer-coarse:hidden">
          <Kbd>{shortcut}</Kbd>
        </InputGroupAddon>
      ) : null}
    </InputGroup>
  )
  if (!onSubmit) return field
  return (
    <form
      role="search"
      className="flex min-w-44 flex-1 basis-0"
      onSubmit={(event) => {
        event.preventDefault()
        onSubmit(value.trim())
      }}
    >
      {field}
    </form>
  )
}

/** The button that opens a list's filters. It is filled and counts them while any is active. */
export function FilterMenu({
  active,
  onClear,
  triggerRef,
  children,
}: {
  active: number
  onClear?: () => void
  triggerRef?: Ref<HTMLButtonElement>
  children: ReactNode
}) {
  const [open, setOpen] = useState(false)
  const [scrollNode, setScrollNode] = useState<HTMLDivElement | null>(null)
  const { fade, onScroll } = useScrollFade(scrollNode, "vertical", open)

  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger asChild>
        <Button ref={triggerRef} type="button" variant={active > 0 ? "secondary" : "outline"}>
          <FunnelSimpleIcon aria-hidden data-icon="inline-start" />
          {t("steward.settings.filters")}
          {/* The space makes the name "Filters 2" and not "Filters2". */}
          {active > 0 ? " " : null}
          {active > 0 ? (
            <Badge variant="default" className="tnum">
              {active}
            </Badge>
          ) : null}
        </Button>
      </PopoverTrigger>
      <PopoverContent align="end" collisionPadding={16} className="relative overflow-hidden p-0">
        <div
          ref={setScrollNode}
          onScroll={onScroll}
          className="flex max-h-(--radix-popover-content-available-height) flex-col gap-3 overflow-y-auto p-3"
        >
          {children}
          {onClear ? (
            <Button
              type="button"
              variant="outline"
              aria-disabled={active === 0}
              className="aria-disabled:opacity-50"
              onClick={() => {
                if (active > 0) onClear()
              }}
            >
              {t("steward.texts.clear-filters")}
            </Button>
          ) : null}
        </div>
        {fade.start ? (
          <div
            aria-hidden
            className="pointer-events-none absolute inset-x-0 top-0 h-4 bg-gradient-to-b from-popover to-transparent"
          />
        ) : null}
        {fade.end ? (
          <div
            aria-hidden
            className="pointer-events-none absolute inset-x-0 bottom-0 h-4 bg-gradient-to-t from-popover to-transparent"
          />
        ) : null}
      </PopoverContent>
    </Popover>
  )
}

/** One filter in the menu. Its icon stands before the label and its tick after it, so the label never moves. */
export function FilterOption({
  icon,
  pressed,
  onPressedChange,
  children,
}: {
  icon?: Icon
  pressed: boolean
  onPressedChange: (pressed: boolean) => void
  children: ReactNode
}) {
  const icons = { Icon: icon ?? null }
  return (
    <Button
      type="button"
      variant="ghost"
      aria-pressed={pressed}
      onClick={() => onPressedChange(!pressed)}
      className="justify-start font-normal aria-pressed:bg-control aria-pressed:text-foreground"
    >
      {icons.Icon ? <icons.Icon aria-hidden data-icon="inline-start" className="text-muted-foreground" /> : null}
      {children}
      <CheckIcon
        aria-hidden
        data-icon="inline-end"
        className={cn("ml-auto size-3 shrink-0 text-primary-text", !pressed && "invisible")}
      />
    </Button>
  )
}

/** A named group of options of which one at most applies. `""` is none, and pressing the chosen one again clears it. */
export function FilterChoice({
  label,
  value,
  onValueChange,
  options,
}: {
  label: string
  value: string
  onValueChange: (value: string) => void
  options: readonly { value: string; label: string; icon?: Icon }[]
}) {
  return (
    <div role="group" aria-label={label} className="flex flex-col">
      <span className="px-2.5 pb-1 text-caption font-medium text-muted-foreground">{label}</span>
      {options.map((option) => (
        <FilterOption
          key={option.value}
          icon={option.icon}
          pressed={value === option.value}
          onPressedChange={(pressed) => onValueChange(pressed ? option.value : "")}
        >
          {option.label}
        </FilterOption>
      ))}
    </div>
  )
}

/** An exact value in the menu, which applies on Enter. */
export function FilterField({
  label,
  value,
  onSubmit,
  inputMode,
}: {
  label: string
  value: string
  onSubmit: (value: string) => void
  inputMode?: "numeric"
}) {
  const [typed, setTyped] = useState(value)
  return (
    <div className="flex flex-col">
      <span className="px-2.5 pb-1 text-caption font-medium text-muted-foreground">{label}</span>
      {/* A row, so the field's flex basis is a width and not a height. */}
      <div className="flex">
        <SearchField
          value={typed}
          onValueChange={setTyped}
          onSubmit={onSubmit}
          label={label}
          placeholder=""
          inputMode={inputMode}
        />
      </div>
    </div>
  )
}

export function FilterContext({ children }: { children: ReactNode }) {
  return (
    <Badge variant="outline" className="h-6 text-muted-foreground">
      {children}
    </Badge>
  )
}

/** One removable active filter chip, naming its category and active value separated by space alone. */
export function FilterChip({
  label,
  value,
  onRemove,
  buttonRef,
}: {
  label: string
  value: string
  onRemove: () => void
  buttonRef?: Ref<HTMLButtonElement>
}) {
  return (
    <button
      ref={buttonRef}
      type="button"
      onClick={onRemove}
      aria-label={t("steward.operations.remove-filter", { label: value })}
      className="inline-flex h-8 items-center gap-1.5 rounded-md border border-border bg-secondary px-2.5 text-caption outline-none hover:bg-control-hover focus-visible:ring-2 focus-visible:ring-ring pointer-coarse:min-h-control"
    >
      <span className="text-muted-foreground">{label}</span>
      <span className="font-medium text-foreground">{value}</span>
      <XIcon aria-hidden className="size-3 text-muted-foreground" />
    </button>
  )
}
