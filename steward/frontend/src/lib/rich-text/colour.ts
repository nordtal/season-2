import type { Style } from "./types"

export const NAMED_COLOURS: Record<string, string> = {
  black: "#000000",
  dark_blue: "#0000AA",
  dark_green: "#00AA00",
  dark_aqua: "#00AAAA",
  dark_red: "#AA0000",
  dark_purple: "#AA00AA",
  gold: "#FFAA00",
  gray: "#AAAAAA",
  grey: "#AAAAAA",
  dark_gray: "#555555",
  dark_grey: "#555555",
  blue: "#5555FF",
  green: "#55FF55",
  aqua: "#55FFFF",
  red: "#FF5555",
  light_purple: "#FF55FF",
  yellow: "#FFFF55",
  white: "#FFFFFF",
}

export const HEX = /^#[0-9a-fA-F]{6}$/

export function isColour(value: string): boolean {
  return HEX.test(value) || value.toLowerCase() in NAMED_COLOURS
}

export function hexOf(colour: string): string {
  return HEX.test(colour) ? colour : (NAMED_COLOURS[colour.toLowerCase()] ?? "#FFFFFF")
}

function channels(hex: string): [number, number, number] {
  const value = Number.parseInt(hex.slice(1), 16)
  return [(value >> 16) & 255, (value >> 8) & 255, value & 255]
}

/**
 * Returns the colour `t` of the way along a gradient, as Adventure spreads it: evenly between the stops.
 */
export function gradientAt(colours: string[], t: number): string {
  if (colours.length === 1) return hexOf(colours[0])
  const scaled = Math.min(Math.max(t, 0), 1) * (colours.length - 1)
  const at = Math.min(Math.floor(scaled), colours.length - 2)
  const local = scaled - at
  const [a, b] = [channels(hexOf(colours[at])), channels(hexOf(colours[at + 1]))]
  const mixed = a.map((channel, index) => Math.round(channel + (b[index] - channel) * local))
  return (
    "#" +
    mixed
      .map((channel) => channel.toString(16).padStart(2, "0"))
      .join("")
      .toUpperCase()
  )
}

/** Minecraft's text shadow: the same colour at a quarter of its brightness. */
export function shadowOf(hex: string): string {
  const [r, g, b] = channels(hexOf(hex))
  return `rgb(${r >> 2}, ${g >> 2}, ${b >> 2})`
}

/** Returns the colour that a run's style draws in: its colour, else its tone, else `base`. */
export function colourOf(style: Style, tones: Record<string, string>, base: string): string {
  if (style.colour) return hexOf(style.colour)
  if (style.tone && tones[style.tone]) return tones[style.tone]
  return base
}
