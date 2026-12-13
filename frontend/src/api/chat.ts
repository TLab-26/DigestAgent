import { z } from 'zod'
import { request } from './client'
import { summary } from './digests'
import { collection, id, read, timestamp } from './schema'

const session = z.object({ id, title: z.string() })
const operation = z.object({
  requestId: z.string(), sessionId: id,
  status: z.enum(['queued', 'running', 'succeeded', 'failed']),
  error: z.object({ message: z.string(), code: z.string() }).nullable(),
})
const item = z.object({
  id, sequence: id, createdAt: timestamp,
  kind: z.enum(['message', 'digest', 'digestUpdate']),
  role: z.enum(['user', 'assistant', 'tool']),
  content: z.string().nullable(), digest: summary.nullable(),
  toolCallId: z.string().nullable(),
  toolCalls: z.array(z.object({
    id: z.string().nullable(), name: z.string().nullable(), arguments: z.unknown(),
  })),
}).refine(row => row.kind === 'message' || row.digest !== null)

const history = z.object({
  items: z.array(item), nextBeforeSequence: id.nullable(),
  nextAfterSequence: z.union([id, z.literal('0')]).nullable(),
  hasMore: z.boolean(), latestRequest: operation.nullable(),
})

export type ChatItem = z.infer<typeof item>
export type Operation = z.infer<typeof operation>
export const listSessions = collection('/sessions', session)

export function createSession(title: string) {
  return read(session, request('/sessions', { method: 'POST', body: { title } }))
}

export function sendMessage(sessionId: string, content: string) {
  return read(operation, request(`/sessions/${id.parse(sessionId)}/requests`, {
    method: 'POST', body: { content },
  }))
}

export function getHistory(sessionId: string, signal: AbortSignal, cursor: Record<string, string>) {
  return read(history, request(`/sessions/${id.parse(sessionId)}/messages`, {
    signal, query: new URLSearchParams(cursor),
  }))
}
