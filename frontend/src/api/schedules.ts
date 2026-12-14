import { z } from 'zod'
import { collection, id, timestamp, timezone } from './schema'

const schedule = z.object({
  id, title: z.string(), state: z.enum(['active', 'paused', 'deleted']),
  cronExpression: z.string(), timezone, promptTemplate: z.string(),
  sources: z.array(z.object({
    id, name: z.string(), url: z.string(), status: z.enum(['ACTIVE', 'ERROR', 'UNAVAILABLE']),
  })),
  lastRunAt: timestamp.nullable(), nextRunAt: timestamp.nullable(),
  lastError: z.object({ code: z.string(), message: z.string(), occurredAt: timestamp }).nullable(),
  originSessionId: id.nullable(),
})
export const listSchedules = collection('/schedules', schedule)
