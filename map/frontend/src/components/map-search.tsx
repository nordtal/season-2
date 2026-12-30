import type { KeyboardEvent, RefObject } from "react"
import { useEffect, useId, useMemo, useRef, useState } from "react"
import type { LivePlayer, NpcMarker, Point2, StationMarker } from "@/lib/types"
import { SYMBOL_INDEX, symbolStyle } from "@/lib/types"
import { PlayerHead } from "./player-head"

export type SearchResultItem =
  | { kind: "spawn"; id: string; name: string; x: number; z: number }
  | { kind: "npc"; id: string; name: string; x: number; z: number; npc: NpcMarker }
  | { kind: "station"; id: string; name: string; x: number; z: number; station: StationMarker }
  | { kind: "player"; id: string; name: string; x: number; z: number; player: LivePlayer }

export interface MapSearchProps {
  inputRef: RefObject<HTMLInputElement | null>
  spawn: Point2 | null
  npcs: NpcMarker[]
  stations: StationMarker[]
  players: LivePlayer[]
  onOpen?: () => void
  onSelect: (item: SearchResultItem) => void
}

/** Fixed-size map search combobox listing Spawn, NPCs, stations and online players. */
export function MapSearch({ inputRef, spawn, npcs, stations, players, onOpen, onSelect }: MapSearchProps) {
  const [query, setQuery] = useState("")
  const [open, setOpen] = useState(false)
  const [activeIndex, setActiveIndex] = useState(0)
  const [failedHeads, setFailedHeads] = useState<Set<string>>(() => new Set())
  const rowRefs = useRef<Map<number, HTMLDivElement>>(new Map())
  const keyboardNavRef = useRef(false)
  const listboxId = useId()

  const markHeadFailed = (url: string) => {
    setFailedHeads((prev) => {
      if (prev.has(url)) return prev
      const next = new Set(prev)
      next.add(url)
      return next
    })
  }

  const allItems = useMemo<SearchResultItem[]>(() => {
    const items: SearchResultItem[] = []
    if (spawn) {
      items.push({ kind: "spawn", id: "spawn", name: "Spawn", x: spawn.x, z: spawn.z })
    }
    for (const npc of npcs) {
      items.push({ kind: "npc", id: `npc:${npc.id}`, name: npc.name, x: npc.x, z: npc.z, npc })
    }
    for (const station of stations) {
      items.push({
        kind: "station",
        id: `station:${station.id}`,
        name: station.name,
        x: station.x,
        z: station.z,
        station,
      })
    }
    for (const player of players) {
      items.push({
        kind: "player",
        id: `player:${player.id}`,
        name: player.name,
        x: player.x,
        z: player.z,
        player,
      })
    }
    return items
  }, [spawn, npcs, stations, players])

  const filtered = useMemo(() => {
    const trimmed = query.trim().toLowerCase()
    if (!trimmed) return allItems
    return allItems.filter((item) => item.name.toLowerCase().includes(trimmed))
  }, [allItems, query])

  const clampedIndex = filtered.length > 0 ? Math.min(activeIndex, filtered.length - 1) : -1
  const activeOptionId = open && clampedIndex >= 0 ? `${listboxId}-opt-${clampedIndex}` : undefined

  useEffect(() => {
    if (!open || clampedIndex < 0 || !keyboardNavRef.current) return
    const row = rowRefs.current.get(clampedIndex)
    row?.scrollIntoView({ block: "nearest" })
  }, [open, clampedIndex])

  const openList = () => {
    if (!open) {
      onOpen?.()
    }
    setOpen(true)
  }

  const choose = (item: SearchResultItem) => {
    setOpen(false)
    setQuery("")
    inputRef.current?.blur()
    onSelect(item)
  }

  const handleKeyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    if (event.key === "ArrowDown") {
      event.preventDefault()
      keyboardNavRef.current = true
      openList()
      if (filtered.length > 0) {
        const base = clampedIndex >= 0 ? clampedIndex : -1
        setActiveIndex((base + 1) % filtered.length)
      }
      return
    }
    if (event.key === "ArrowUp") {
      event.preventDefault()
      keyboardNavRef.current = true
      openList()
      if (filtered.length > 0) {
        const base = clampedIndex >= 0 ? clampedIndex : 0
        setActiveIndex((base - 1 + filtered.length) % filtered.length)
      }
      return
    }
    if (event.key === "Enter") {
      if (open && clampedIndex >= 0) {
        event.preventDefault()
        choose(filtered[clampedIndex])
      }
      return
    }
    if (event.key === "Escape") {
      event.preventDefault()
      setOpen(false)
      inputRef.current?.blur()
    }
  }

  const filled = query.length > 0

  return (
    <div className="map-search-bar" data-testid="map-search">
      <div className="map-search-field">
        <span className="map-search-logo-slot">
          <img className="map-search-logo" src="/nordtal-logo.png" alt="Nordtal" width={22} height={22} />
        </span>
        <input
          ref={inputRef}
          type="text"
          role="combobox"
          className="map-search-input"
          placeholder="Suchen"
          aria-label="Suchen"
          aria-expanded={open}
          aria-controls={listboxId}
          aria-activedescendant={activeOptionId}
          aria-autocomplete="list"
          value={query}
          onFocus={() => {
            keyboardNavRef.current = false
            openList()
            setActiveIndex(0)
          }}
          onBlur={() => setOpen(false)}
          onChange={(event) => {
            keyboardNavRef.current = false
            setQuery(event.target.value)
            openList()
            setActiveIndex(0)
          }}
          onKeyDown={handleKeyDown}
        />
        <span className={filled ? "map-search-slot" : "map-search-slot empty"}>
          {filled ? (
            <button
              type="button"
              className="map-search-clear"
              aria-label="Suche leeren"
              onMouseDown={(event) => event.preventDefault()}
              onClick={() => {
                setQuery("")
                inputRef.current?.focus()
              }}
            >
              <svg width="12" height="12" viewBox="0 0 12 12" aria-hidden="true">
                <path
                  d="M2.5 2.5L9.5 9.5M9.5 2.5L2.5 9.5"
                  stroke="currentColor"
                  strokeWidth="1.5"
                  strokeLinecap="round"
                />
              </svg>
            </button>
          ) : (
            <kbd className="map-search-kbd">/</kbd>
          )}
        </span>
      </div>

      {open ? (
        <div id={listboxId} role="listbox" className="map-search-list">
          {filtered.length === 0 ? (
            <div className="map-search-empty">Keine Treffer</div>
          ) : (
            filtered.map((item, index) => {
              const selected = index === clampedIndex
              return (
                <div
                  key={item.id}
                  ref={(node) => {
                    if (node) {
                      rowRefs.current.set(index, node)
                    } else {
                      rowRefs.current.delete(index)
                    }
                  }}
                  id={`${listboxId}-opt-${index}`}
                  role="option"
                  aria-selected={selected}
                  className={selected ? "map-search-row active" : "map-search-row"}
                  onMouseEnter={() => {
                    keyboardNavRef.current = false
                    setActiveIndex(index)
                  }}
                  onMouseDown={(event) => {
                    event.preventDefault()
                    choose(item)
                  }}
                >
                  <span className="map-search-icon">
                    <ResultIcon item={item} failedHeads={failedHeads} onHeadError={markHeadFailed} />
                  </span>
                  <span className="map-search-name">{item.name}</span>
                  {item.kind === "player" && item.player.flag ? (
                    <img
                      className="map-flag ml-auto"
                      src={`/flags/${item.player.flag}.png`}
                      alt=""
                      width={15}
                      height={9}
                    />
                  ) : null}
                </div>
              )
            })
          )}
        </div>
      ) : null}
    </div>
  )
}

function ResultIcon({
  item,
  failedHeads,
  onHeadError,
}: {
  item: SearchResultItem
  failedHeads: Set<string>
  onHeadError: (url: string) => void
}) {
  if (item.kind === "spawn") {
    return (
      <span className="map-tile" style={{ "--tone": "var(--brand)" }}>
        <i className="map-sym" style={symbolStyle(SYMBOL_INDEX.PIN, 1)} />
      </span>
    )
  }
  if (item.kind === "station") {
    return (
      <span className="map-tile map-station">
        <i className="map-sym" style={symbolStyle(SYMBOL_INDEX.RAIL, 1)} />
      </span>
    )
  }
  if (item.kind === "npc") {
    if (item.npc.head && !failedHeads.has(item.npc.head)) {
      return (
        <img
          className="map-head"
          src={item.npc.head}
          alt=""
          width={16}
          height={16}
          onError={() => onHeadError(item.npc.head!)}
        />
      )
    }
    const idx = item.npc.symbol && item.npc.symbol in SYMBOL_INDEX ? SYMBOL_INDEX[item.npc.symbol] : SYMBOL_INDEX.STAR
    return (
      <span className="map-tile" style={{ "--tone": item.npc.colour }}>
        <i className="map-sym" style={symbolStyle(idx, 1)} />
      </span>
    )
  }
  return <PlayerHead player={item.player} size={16} />
}
