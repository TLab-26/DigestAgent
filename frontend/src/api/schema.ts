import { z } from 'zod'
import { InvalidResponseError, request } from './client'

export const id = z.string().regex(/^[1-9]\d*$/)
export const timestamp = z.iso.datetime()
const zones = new Set<string>()
export const timezone = z.string().refine(value => {
  if (zones.has(value)) return true
  try {
    new Intl.DateTimeFormat('ru', { timeZone: value })
    zones.add(value)
    return true
  } catch {
    return false
  }
})

export async function read<T>(schema: z.ZodType<T>, response: Promise<unknown>): Promise<T> {
  const result = schema.safeParse(await response)
  if (!result.success) throw new InvalidResponseError(result.error)
  return result.data
}

export function collection<T extends { id: string }>(path: `/${string}`, item: z.ZodType<T>) {
  const page = z.object({ items: z.array(item), nextCursor: z.string().min(1).nullable() })
  return async (signal: AbortSignal) => {
    const rows = new Map<string, T>()
    const cursors = new Set<string>()
    const query = new URLSearchParams({ limit: '100' })
    while (true) {
      const { items, nextCursor } = await read(page, request(path, { query, signal }))
      for (const row of items) rows.set(row.id, row)
      if (nextCursor === null) return [...rows.values()]
      if (cursors.has(nextCursor)) throw new InvalidResponseError('Repeated cursor')
      cursors.add(nextCursor)
      query.set('cursor', nextCursor)
    }
  }
}
