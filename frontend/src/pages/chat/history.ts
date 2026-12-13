import { getHistory, type ChatItem, type Operation } from '../../api/chat'
import { HttpError, InvalidResponseError } from '../../api/client'

export type Timeline = {
  items: ChatItem[]
  before: string | null
  after: string
  latest: Operation | null
  updates: Record<string, string>
}

export function running(operation?: Operation | null) {
  return operation?.status === 'queued' || operation?.status === 'running'
}

export function mergeItems(current: ChatItem[], incoming: ChatItem[]) {
  const rows = new Map<string, ChatItem>()
  for (const item of [...current, ...incoming]) {
    if (item.kind !== 'digestUpdate') rows.set(item.id, item)
  }
  return [...rows.values()].sort((a, b) => Number(BigInt(a.sequence) - BigInt(b.sequence)))
}

export async function refreshHistory(session: string, signal: AbortSignal, previous?: Timeline): Promise<Timeline> {
  let after = previous?.after
  let before = previous?.before ?? null
  let items = previous?.items ?? []
  const updates = { ...previous?.updates }
  while (true) {
    const page = await getHistory(session, signal, after ? { afterSequence: after } : {})
      .catch(error => {
        if (after && error instanceof HttpError && error.error?.code === 'INVALID_CURSOR') return null
        throw error
      })
    if (!page) return refreshHistory(session, signal)
    if (!after) before = page.nextBeforeSequence
    if (!page.nextAfterSequence || (page.hasMore && BigInt(page.nextAfterSequence) <= BigInt(after ?? 0))) {
      throw new InvalidResponseError('Invalid history cursor')
    }
    after = page.nextAfterSequence
    for (const row of page.items) {
      if (row.kind === 'digestUpdate' && row.digest) updates[row.digest.id] = row.id
    }
    if (page.items.length) items = mergeItems(items, page.items)
    if (page.hasMore) continue

    return { items, before, after, latest: page.latestRequest, updates }
  }
}
