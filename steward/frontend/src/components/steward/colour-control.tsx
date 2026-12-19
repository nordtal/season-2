import { useState } from "react"
import { EyeIcon, EyeSlashIcon, XIcon } from "@/components/ui/icons"
import { InputGroup, InputGroupAddon, InputGroupButton, InputGroupInput } from "@/components/ui/input-group"
import { t } from "@/lib/texts"

/** Minecraft's chat background: black at the default `textBackgroundOpacity` of 0.5. */
export const MINECRAFT_CHAT_BACKGROUND = "rgba(0, 0, 0, 0.5)"

export const DISCORD_ACCENT_SEED = "#5865f2"

/**
 * The word the preview paints. It is one word, so five tones side by side wrap to the same height.
 */
export const SAMPLE_TEXT = "Nordtal"

const HEX_COLOUR = /^#[0-9a-f]{6}$/i

function validHex(value: string): string | null {
  return HEX_COLOUR.test(value) ? value : null
}

export function ColourControl({
  id,
  value,
  disabled,
  onChange,
  optional,
  "aria-invalid": ariaInvalid,
  "aria-describedby": ariaDescribedBy,
}: {
  id: string
  value: string
  disabled?: boolean
  onChange: (value: string) => void
  optional?: { seed: string; clearLabel: string }
  "aria-invalid"?: boolean
  "aria-describedby"?: string
}) {
  const valid = validHex(value)
  const empty = optional !== undefined && value === ""
  const invalid = ariaInvalid === true || (!empty && valid === null)
  const [shown, setShown] = useState(false)

  return (
    <div className="flex flex-col gap-2">
      <div className="flex items-center gap-2">
        {/* The native picker accepts only `#rrggbb`, so it shows black for any other `value`. */}
        <input
          type="color"
          aria-label={t("steward.settings.pick-colour")}
          disabled={disabled}
          value={valid ?? optional?.seed ?? "#000000"}
          onChange={(event) => onChange(event.target.value)}
          className={`size-8 pointer-coarse:size-control shrink-0 cursor-pointer rounded-md border border-input bg-transparent p-0.5 disabled:cursor-not-allowed disabled:opacity-50 ${empty ? "[&::-webkit-color-swatch]:opacity-0 [&::-moz-color-swatch]:opacity-0" : ""}`}
        />
        {/* `h-8` matches the swatch's height. The eye button stays enabled while the field is disabled, because it writes nothing. */}
        <InputGroup className="h-8 min-w-0 flex-1">
          <InputGroupInput
            id={id}
            disabled={disabled}
            value={value}
            spellCheck={false}
            placeholder="#rrggbb"
            aria-invalid={invalid || undefined}
            aria-describedby={ariaDescribedBy}
            className="font-mono text-body max-md:text-base"
            onChange={(event) => onChange(event.target.value)}
          />
          <InputGroupAddon align="inline-end">
            {optional ? (
              <InputGroupButton
                size="icon-xs"
                disabled={disabled || empty}
                aria-label={optional.clearLabel}
                onClick={() => {
                  onChange("")
                  document.getElementById(id)?.focus()
                }}
              >
                <XIcon aria-hidden />
              </InputGroupButton>
            ) : (
              <InputGroupButton
                size="icon-xs"
                aria-pressed={shown}
                aria-label={t("steward.settings.preview", { shown })}
                onClick={() => setShown((it) => !it)}
              >
                {shown ? <EyeSlashIcon /> : <EyeIcon />}
              </InputGroupButton>
            )}
          </InputGroupAddon>
        </InputGroup>
      </div>
      {/* The box has the same size whether or not the digits are complete, so nothing below it moves while the admin types. */}
      {shown ? (
        <div
          role="img"
          aria-label={valid ? t("steward.settings.preview-on") : t("steward.settings.no-colour")}
          style={{ backgroundColor: MINECRAFT_CHAT_BACKGROUND }}
          className="w-full rounded-md px-2 py-1"
        >
          <span
            style={valid ? { color: valid } : undefined}
            className={`block truncate font-game text-body ${valid ? "" : "text-muted-foreground"}`}
          >
            {SAMPLE_TEXT}
          </span>
        </div>
      ) : null}
    </div>
  )
}
