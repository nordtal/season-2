/** English run kind search aliases from RunSearchVocabulary; written by `./gradlew :steward:generateApiTypes`. */
import type { UpdateKind } from "@/lib/api.gen"

export const RUN_KIND_SEARCH_TERMS: Partial<Record<UpdateKind, readonly string[]>> = {
  UPDATE: ["update"],
  RESTART: ["restart"],
  BACKUP: ["backup", "dump", "report", "archive"],
  DOWN: ["down", "take down", "put down", "stop", "stopped", "hold", "held"],
  START: ["start", "started", "up", "release"],
}
