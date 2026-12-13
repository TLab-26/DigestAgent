type RequestOptions = {
  signal?: AbortSignal
  query?: URLSearchParams
} & (
  | { method?: 'GET'; body?: never }
  | { method: 'POST'; body: unknown }
)

export type ApiError = {
  code: string
  message: string
  retryable: boolean
  details: { field: string; message: string }[]
}

function isObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function hasApiError(value: unknown): value is { error: ApiError } {
  if (!isObject(value) || !isObject(value.error)) return false
  const { code, message, retryable, details } = value.error
  return typeof code === 'string' && code.trim() !== ''
    && typeof message === 'string' && message.trim() !== ''
    && typeof retryable === 'boolean'
    && Array.isArray(details)
    && details.every((item: unknown) => isObject(item)
      && typeof item.field === 'string' && typeof item.message === 'string')
}

export class HttpError extends Error {
  readonly status: number
  readonly error: ApiError | null
  readonly retryAfterSeconds: number | null

  constructor(response: Response, data: unknown) {
    const error = hasApiError(data) ? data.error : null
    super(error?.message ?? 'Не удалось выполнить запрос.')
    this.name = 'HttpError'
    this.status = response.status
    this.error = error
    const delay = response.headers.get('Retry-After')
    this.retryAfterSeconds = delay && /^\d+$/.test(delay) && Number.isSafeInteger(Number(delay))
      ? Number(delay) : null
  }
}

export class NetworkError extends Error {
  constructor(cause: unknown) {
    super('Не удалось получить ответ от сервера.', { cause })
    this.name = 'NetworkError'
  }
}

export class InvalidResponseError extends Error {
  constructor(cause: unknown) {
    super('Сервер вернул некорректный ответ.', { cause })
    this.name = 'InvalidResponseError'
  }
}

export async function request(path: `/${string}`, options: RequestOptions = {}): Promise<unknown> {
  const { method = 'GET', query, signal } = options
  const url = '/api' + path + (query?.size ? '?' + query.toString() : '')
  const body = method === 'POST' ? JSON.stringify(options.body) : undefined

  let response: Response
  let text: string
  try {
    response = await fetch(url, {
      method,
      signal,
      body,
      headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
    })
    text = await response.text()
  } catch (cause) {
    signal?.throwIfAborted()
    throw new NetworkError(cause)
  }

  let data: unknown
  try {
    data = JSON.parse(text)
  } catch (cause) {
    if (!response.ok) throw new HttpError(response, null)
    throw new InvalidResponseError(cause)
  }
  if (!response.ok) throw new HttpError(response, data)
  return data
}
