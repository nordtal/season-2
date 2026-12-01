/** The values of every setting group as its spec declares them; written by `./gradlew :steward:generateApiTypes`. */
export type SettingValues = {
  "smp/worlds": {
    "world-nordtal": string
    "world-nether": string
    "world-end": string
    "extra-worlds": string[]
    "required-datapacks": string[]
  }
  "smp/distances": {
    "view-distance": number
    "simulation-distance": number
  }
  "smp/border": {
    "start-border-diameter": number
    "nether-border-diameter": number
    "end-border-diameter": number
    "border-centre": {
      x: number
      z: number
    }
    "border-expansion-blocks-per-second": number
  }
  "smp/custom-border": {
    worlds: {
      world: string
      enabled: boolean
      polygons: {
        name: string
        corners: {
          x: number
          z: number
        }[]
      }[]
    }[]
  }
  "smp/spawn": {
    "protected-areas": {
      name: string
      world: string
      "min-y": number
      "max-y": number
      corners: {
        x: number
        z: number
      }[]
    }[]
    "nordtal-spawn": {
      world: string
      x: number
      y: number
      z: number
      yaw: number
      pitch: number
    }
  }
  "smp/spawn-exceptions": {
    entries: {
      world: string
      x: number
      y: number
      z: number
      label: string
      kind: "DOOR" | "TRAPDOOR"
      facing: "NORTH" | "SOUTH" | "EAST" | "WEST"
      "default-state": "CLOSED" | "OPEN"
      "reset-mode": "STAY" | "AUTO_RESET"
      "reset-minutes": number
      "reset-seconds": number
      "icon-side": "BOTH" | "FRONT" | "BACK" | "NONE"
    }[]
  }
  "smp/milestones": {
    milestones: {
      key: string
      unlocks: "BORDER" | "NETHER" | "END" | "NOTHING"
      "border-regions": string[]
      "admin-unlocked": boolean
      objectives: {
        key: string
        type: "HAND_IN" | "STATISTIC" | "ADVANCEMENT"
        role: string
        target: number
        "aura-budget": number
        "spin-budget": number
        items: string[]
        statistic: string
        subjects: string[]
        advancement: string
        "reward-item": {
          item: string
          amount: number
          data: string
          structure: string
        }[]
      }[]
    }[]
  }
  "smp/advancement-awards": {
    "advancement-awards": {
      advancement: string
      aura: number
      spins: number
    }[]
  }
  "smp/wheel": {
    "wheel-blocks": {
      world: string
      x: number
      y: number
      z: number
    }[]
    "wheel-prizes": {
      item: string
      amount: number
      weight: number
      data: string
      structure: string
    }[]
  }
  "smp/duels": {
    "negotiation-area": {
      name: string
      world: string
      "min-y": number
      "max-y": number
      corners: {
        x: number
        z: number
      }[]
    }[]
    arena: {
      name: string
      world: string
      "min-y": number
      "max-y": number
      corners: {
        x: number
        z: number
      }[]
    }[]
    "fighter-start-first": {
      world: string
      x: number
      y: number
      z: number
      yaw: number
      pitch: number
    }
    "fighter-start-second": {
      world: string
      x: number
      y: number
      z: number
      yaw: number
      pitch: number
    }
    exit: {
      world: string
      x: number
      y: number
      z: number
      yaw: number
      pitch: number
    }
    "duel-kits": {
      name: string
      "name-de": string
      icon: string
      loadout: {
        item: string
        amount: number
        data: string
      }[]
    }[]
  }
  "smp/deaths-and-graves": {
    "death-penalty": number
    "death-penalty-listed": number
    "death-causes-listed": string[]
    "grave-max-age-hours": number
  }
  "smp/rails": {
    acceleration: number
    "top-speed": number
    "station-width": number
    "junction-switch": number
    "crawl-speed": number
    "spawn-station": {
      world: string
      x: number
      y: number
      z: number
    }[]
  }
  "smp/tunnel-miner": {
    "time-factor": number
  }
  "smp/boards": {
    boards: {
      kind: string
      world: string
      x: number
      y: number
      z: number
      yaw: number
    }[]
  }
  "smp/colours": {
    good: string
    bad: string
    warn: string
    neutral: string
    muted: string
    accent: string
    brand: string
    emphasis: string
    faint: string
  }
  "smp/sounds": {
    "small-success": {
      key: string
      volume: number
      pitch: number
    }
    "big-success": {
      key: string
      volume: number
      pitch: number
    }
    refused: {
      key: string
      volume: number
      pitch: number
    }
    loss: {
      key: string
      volume: number
      pitch: number
    }
    "surface-open": {
      key: string
      volume: number
      pitch: number
    }
    "surface-close": {
      key: string
      volume: number
      pitch: number
    }
    select: {
      key: string
      volume: number
      pitch: number
    }
    travel: {
      key: string
      volume: number
      pitch: number
    }
    "countdown-tick": {
      key: string
      volume: number
      pitch: number
    }
    "network-event": {
      key: string
      volume: number
      pitch: number
    }
    staging: {
      key: string
      volume: number
      pitch: number
    }
    reclaimed: {
      key: string
      volume: number
      pitch: number
    }
    switch: {
      key: string
      volume: number
      pitch: number
    }
    pop: {
      key: string
      volume: number
      pitch: number
    }
    departure: {
      key: string
      volume: number
      pitch: number
    }
  }
  "smp/nametags": {
    "show-to-self": boolean
    "update-interval": number
    "visibility-distance": number
    "text-shadow": boolean
    "see-through": "vanilla" | "true" | "false"
    "sneak-text-opacity": number
    "text-alignment": "left" | "right" | "center"
    background: string
    billboard: "fixed" | "vertical" | "horizontal" | "center"
    offset: {
      x: number
      y: number
      z: number
    }
    scale: {
      x: number
      y: number
      z: number
    }
  }
  "hunger-games/config": {
    "countdown-seconds": number
    "soft-minimum-participants": number
    "border-start-diameter": number
    "border-end-diameter": number
    "border-wall-speed-blocks-per-second": number
    "border-quiet-period-seconds": number
    "border-passive-shrink-blocks-per-hour": number
    "pvp-protection-seconds": number
    "spawn-tower-radius": number
    "spawn-tower-height": number
    "world-name": string
    lobby: {
      x: number
      y: number
      z: number
      "broadcast-interval-seconds": number
      "map-grid-columns": number
      "map-grid-rows": number
      "map-frame-origin-x": number
      "map-frame-origin-y": number
      "map-frame-origin-z": number
    }
    "loot-points": {
      label: string
      x: number
      y: number
      z: number
    }[]
    "refill-tiers": {
      "delay-minutes": number
      items: string[]
    }[]
  }
  "hunger-games/distances": {
    "view-distance": number
    "simulation-distance": number
  }
  "hunger-games/colours": {
    good: string
    bad: string
    warn: string
    neutral: string
    muted: string
    accent: string
    brand: string
    emphasis: string
    faint: string
  }
  "hunger-games/sounds": {
    "small-success": {
      key: string
      volume: number
      pitch: number
    }
    "big-success": {
      key: string
      volume: number
      pitch: number
    }
    refused: {
      key: string
      volume: number
      pitch: number
    }
    loss: {
      key: string
      volume: number
      pitch: number
    }
    "surface-open": {
      key: string
      volume: number
      pitch: number
    }
    "surface-close": {
      key: string
      volume: number
      pitch: number
    }
    select: {
      key: string
      volume: number
      pitch: number
    }
    travel: {
      key: string
      volume: number
      pitch: number
    }
    "countdown-tick": {
      key: string
      volume: number
      pitch: number
    }
    "network-event": {
      key: string
      volume: number
      pitch: number
    }
    staging: {
      key: string
      volume: number
      pitch: number
    }
    reclaimed: {
      key: string
      volume: number
      pitch: number
    }
    switch: {
      key: string
      volume: number
      pitch: number
    }
    pop: {
      key: string
      volume: number
      pitch: number
    }
    departure: {
      key: string
      volume: number
      pitch: number
    }
  }
  "limbo/config": {
    "world-name": string
    "spawn-y": number
    "title-refresh-seconds": number
    blindness: boolean
  }
  "limbo/distances": {
    "view-distance": number
    "simulation-distance": number
  }
  "limbo/colours": {
    good: string
    bad: string
    warn: string
    neutral: string
    muted: string
    accent: string
    brand: string
    emphasis: string
    faint: string
  }
  "proxy/queue": {
    "smp-interval-seconds": number
  }
  "network/players": {
    "max-players": number
    "command-allowlist": string[]
  }
  "network/season": {
    number: number
    name: string
    "server-address": string
    "discord-invite": string
  }
  "network/language-and-time": {
    "default-language": string
    languages: string[]
    "default-time-zone": string
  }
  "network/prestige": {
    admin: string
    hours: {
      "tier-01": number
      "tier-02": number
      "tier-03": number
      "tier-04": number
      "tier-05": number
      "tier-06": number
      "tier-07": number
      "tier-08": number
      "tier-09": number
      "tier-10": number
      "tier-11": number
      "tier-12": number
      "tier-13": number
    }
    colours: {
      "tier-01": string
      "tier-02": string
      "tier-03": string
      "tier-04": string
      "tier-05": string
      "tier-06": string
      "tier-07": string
      "tier-08": string
      "tier-09": string
      "tier-10": string
      "tier-11": string
      "tier-12": string
      "tier-13": string
    }
  }
  "proxy/gate": {
    "discord-invite-url": string
    "link-code-ttl-minutes": number
    "fallback-cache-window-minutes": number
    "expiry-warning-lead-minutes": number
    "playtime-flush-interval-seconds": number
    "server-limbo": string
    "server-hunger-games": string
    "server-smp": string
    "server-limbo-standby": string
    "limbo-sweep-interval-seconds": number
    "limbo-ready-grace-seconds": number
  }
  "proxy/network": {
    "public-address": string
    "standby-port": number
    standby: boolean
    "live-address": string
  }
  "proxy/pack": {
    enabled: boolean
    url: string
    sha1: string
    force: boolean
    "map-url": string
    "map-sha1": string
    "apply-timeout-seconds": number
  }
  "proxy/colours": {
    good: string
    bad: string
    warn: string
    neutral: string
    muted: string
    accent: string
    brand: string
    emphasis: string
    faint: string
  }
  "network/npc-dialogue": {
    "typing-speed": number
    zoom: number
    "end-distance": number
    "end-angle": number
    "tick-pitch": number
  }
  "network/prices": {
    tiers: {
      days: number
      "price-cents": number
    }[]
    "donation-cents": number
  }
  "discord-bot/access": {
    "guild-id": string
    "role-names": {
      access: string
      donor: string
      admin: string
    }
    channels: {
      admin: string
    }
    languages: {
      tag: string
      "role-name": string
      "link-channel": string
      "hunger-games-channel": string
      "status-channel": string
      "announcement-channel": string
      category: string
      "rules-channel": string
      emoji: string
    }[]
    payment: {
      "request-ttl-hours": number
    }
    "expiry-reminder-lead-days": number
    "role-reconcile-interval-minutes": number
    "link-code-attempts-per-hour": number
  }
  "discord-bot/onboarding": {
    channel: string
    "change-language-channel": string
    lock: boolean
    "lock-role": string
    countries: {
      key: string
      name: string
      zone: string
      language: string
      emoji: string
      glyph: string
    }[]
  }
  "discord-bot/bot": {
    "steward-url": string
  }
  "steward/steward": {
    "http-timeout-seconds": number
    bunq: {
      "poll-interval-seconds": number
      watermark: string
      "recent-payment-count": number
    }
    backup: {
      at: string
      days: string[]
    }
    agent: {}
    update: {
      at: string
      days: string[]
    }
  }
  "steward/alerts": {
    "disk-percent": number
    "memory-percent": number
    "backup-age-hours": number
  }
  "steward/web": {
    port: number
    "public-url": string
    discord: {
      "client-id": string
      "guild-id": string
      "root-id": string
    }
    "session-days": number
    avatars: {
      "minecraft-head-base-url": string
    }
    webauthn: {
      "relying-party-id": string
    }
    "web-push": {
      "public-key": string
      subject: string
    }
    "google-drive": {
      "client-id": string
    }
  }
  "steward-agent/runs": {
    "packetevents-project": string
    "voicechat-project": string
    "prism-project": string
    "nbtapi-project": string
    "volumes-root": string
    "http-timeout-seconds": number
    "download-timeout-seconds": number
    bootstrap: boolean
    "mojang-assets": boolean
    backup: {
      retention: {
        daily: number
        weekly: number
        monthly: number
        "collapse-after-days": number
      }
      "database-service": string
      "budget-percent": number
      "keep-free-percent": number
      "patience-minutes": number
    }
  }
}
