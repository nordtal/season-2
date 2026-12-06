export const RUN_KIND_SEARCH_TERMS: Record<string, string[]> = {
  /**
   * "archive" is also a search word of the static Backup page entry, so a backup run and the page answer to the same words.
   */
  BACKUP: ["backup", "dump", "report", "archive"],
  UPDATE: ["update"],
  RESTART: ["restart"],
  DOWN: ["down", "take down", "put down", "stop", "stopped", "hold", "held"],
  START: ["start", "started", "up", "release"],
}
