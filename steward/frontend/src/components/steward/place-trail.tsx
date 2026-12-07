import { placesOf } from "@/lib/settings-search"
import { cn } from "@/lib/utils"

/**
 * Lists the places above a hit, outermost first, each in an element of its own so that a gap and the tone of the
 * nearest place tell them apart and no separator character does.
 */
export function PlaceTrail({ places, className }: { places: ReadonlyArray<string | undefined>; className?: string }) {
  const shown = placesOf(places)
  return (
    <ol data-slot="place-trail" className={cn("flex min-w-0 gap-x-2 overflow-hidden text-caption", className)}>
      {shown.map((place, index) => (
        <li
          key={`${index}-${place}`}
          className={cn(
            "truncate",
            index === shown.length - 1 ? "min-w-0 font-medium text-muted-foreground" : "shrink-0 text-muted-foreground",
          )}
        >
          {place}
          {index < shown.length - 1 ? " " : null}
        </li>
      ))}
    </ol>
  )
}
