import { z } from 'zod'
import { request } from './client'
import { collection, id, read, timestamp, timezone } from './schema'

export const summary = z.object({
  id, title: z.string(), createdAt: timestamp, timezone,
  scheduleId: id.nullable(), scheduleTitle: z.string().nullable(),
})
const detail = summary.extend({ content: z.string() })
export type Digest = z.infer<typeof summary>

export const listDigests = collection('/digests', summary)

export function getDigest(digestId: string, signal: AbortSignal) {
  return read(detail.extend({ id: z.literal(digestId) }), request(`/digests/${id.parse(digestId)}`, { signal }))
}
