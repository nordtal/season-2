import { GameIcon } from "@/components/steward/game-icon"
import { ServiceName } from "@/components/steward/service-name"
import type { ContainedStack, GameIcons, InventoryStack, RemovalReceipt } from "@/lib/api"
import { dateTime } from "@/lib/format"
import { useGameData } from "@/lib/queries"
import { choice, t } from "@/lib/texts"

const ROMAN = ["", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"]

/** Vanilla enchantments whose maximum level is 1 and therefore carry no numeral in Minecraft. */
const SINGLE_LEVEL_ENCHANTMENTS = new Set([
  "minecraft:mending",
  "minecraft:silk_touch",
  "minecraft:infinity",
  "minecraft:flame",
  "minecraft:aqua_affinity",
  "minecraft:multishot",
  "minecraft:channeling",
  "minecraft:binding_curse",
  "minecraft:vanishing_curse",
])

function formatEnchantment(id: string, level: number, names: ReadonlyMap<string, string>): string {
  const label = names.get(id) ?? id
  if (level === 1 && SINGLE_LEVEL_ENCHANTMENTS.has(id)) return label
  const numeral = level >= 1 && level < ROMAN.length ? ROMAN[level] : String(level)
  return `${label} ${numeral}`
}

export type StackDetailsProps = {
  stack: InventoryStack
  icons: GameIcons | undefined
  nameOf: (item: string) => string
  enchantmentNames: ReadonlyMap<string, string>
}

/** The same item facts appear in slot preview, inspection and the Journal receipt. */
export function StackDetails({ stack, icons, nameOf, enchantmentNames }: StackDetailsProps) {
  const baseName = nameOf(stack.item)
  const title = stack.displayName ?? baseName
  const hasEnchants = stack.enchantments.length > 0
  const remaining =
    stack.damage !== undefined && stack.maxDamage !== undefined
      ? Math.max(0, stack.maxDamage - stack.damage)
      : undefined
  return (
    <div className="flex min-w-0 flex-col gap-2">
      <div className="flex flex-col gap-1.5">
        <div className="flex items-center gap-2.5">
          <div className="flex size-8 shrink-0 items-center justify-center rounded-sm border border-border bg-control">
            <GameIcon icons={icons} item={stack.item} size={24} />
          </div>
          <div className="flex min-w-0 flex-col gap-0.5">
            <span className="wrap-anywhere text-body font-medium text-foreground">{title}</span>
            {stack.displayName && stack.displayName !== baseName && baseName !== stack.item ? (
              <span className="wrap-anywhere text-caption text-muted-foreground">{baseName}</span>
            ) : null}
          </div>
        </div>
        <span className="break-all font-mono text-caption text-muted-foreground">{stack.item}</span>
      </div>

      <div className="flex flex-wrap items-center gap-3 text-caption text-muted-foreground tnum">
        <span>{t("steward.people.removal-position", { container: choice(stack.container), slot: stack.slot })}</span>
        <span>{t("steward.people.stack-amount", { amount: stack.amount })}</span>
      </div>

      {hasEnchants ? (
        <ul className="flex flex-col gap-0.5">
          {stack.enchantments.map((ench) => (
            <li key={ench.id} className="text-caption text-enchantment">
              {formatEnchantment(ench.id, ench.level, enchantmentNames)}
            </li>
          ))}
        </ul>
      ) : null}

      {stack.lore.length > 0 ? (
        <div className="flex flex-col gap-0.5 border-t border-border pt-2">
          {stack.lore.map((line, index) => (
            <p key={index} className="text-caption text-muted-foreground">
              {line}
            </p>
          ))}
        </div>
      ) : null}

      {remaining !== undefined && stack.maxDamage !== undefined ? (
        <div className="flex flex-col gap-1 border-t border-border pt-2">
          <span className="text-caption text-muted-foreground tnum">
            {t("steward.people.stack-durability", { remaining, max: stack.maxDamage })}
          </span>
        </div>
      ) : stack.damage !== undefined && stack.damage > 0 ? (
        <span className="border-t border-border pt-2 text-caption text-muted-foreground tnum">
          {t("steward.people.stack-damage", { damage: stack.damage })}
        </span>
      ) : null}

      {stack.contentsCount !== undefined ? (
        <span className="border-t border-border pt-2 text-caption text-muted-foreground tnum">
          {t("steward.people.stack-contents", { count: stack.contentsCount })}
        </span>
      ) : null}

      {stack.contents?.length ? <ContainedItems items={stack.contents} icons={icons} nameOf={nameOf} /> : null}
    </div>
  )
}

export function RemovedStack({ receipt }: { receipt: RemovalReceipt }) {
  const { data } = useGameData()
  const items = new Map((data?.registries.item ?? []).map((entry) => [entry.id, entry.text ?? entry.id]))
  const enchantments = new Map((data?.registries.enchantment ?? []).map((entry) => [entry.id, entry.text ?? entry.id]))
  return (
    <div className="flex flex-col gap-2">
      <div className="flex flex-wrap gap-2 text-caption text-muted-foreground">
        <ServiceName service={receipt.server} />
        <span>{t("steward.people.mode", { mode: choice(receipt.mode) })}</span>
        <span>{dateTime(receipt.settled)}</span>
      </div>
      <StackDetails
        stack={receipt.stack}
        icons={data?.icons}
        nameOf={(item) => items.get(item) ?? item}
        enchantmentNames={enchantments}
      />
    </div>
  )
}

function ContainedItems({
  items,
  icons,
  nameOf,
}: {
  items: ContainedStack[]
  icons?: GameIcons
  nameOf: (item: string) => string
}) {
  return (
    <ul className="flex flex-col gap-1 border-s border-border ps-2">
      {items.map((item, index) => (
        <li key={index}>
          <div className="flex items-center gap-2 text-caption">
            <GameIcon icons={icons} item={item.item} size={16} />
            <span>
              {t("steward.people.stack", { item: item.displayName ?? nameOf(item.item), amount: item.amount })}
            </span>
          </div>
          {item.contents?.length ? <ContainedItems items={item.contents} icons={icons} nameOf={nameOf} /> : null}
        </li>
      ))}
    </ul>
  )
}
