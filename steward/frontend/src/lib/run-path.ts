/** The canonical page of any run. */
export function runPath(run: { id: number; kind?: string }) {
  return { to: "/runs/$id", params: { id: String(run.id) } } as const
}
