import assert from 'node:assert/strict'
import test from 'node:test'
import { HttpError, InvalidResponseError, NetworkError, request } from '../src/api/client.ts'

test('GET preserves string identifiers, query encoding and a failed operation with HTTP 200', async t => {
  const operation = { status: 'failed', error: { code: 'AGENT_FAILED' } }
  const fetch = t.mock.method(globalThis, 'fetch', async () => Response.json(operation))
  const query = new URLSearchParams({ afterSequence: '9007199254740993', cursor: 'a+b=' })
  assert.deepEqual(await request('/sessions/42/messages', { query }), operation)
  const [url, options] = fetch.mock.calls[0].arguments
  assert.equal(url, '/api/sessions/42/messages?afterSequence=9007199254740993&cursor=a%2Bb%3D')
  assert.equal(options.method, 'GET')
})

test('POST sends JSON and accepts 201', async t => {
  const fetch = t.mock.method(globalThis, 'fetch', async () => Response.json({ id: '42' }, { status: 201 }))
  const body = { title: 'Новости' }
  assert.deepEqual(await request('/sessions', { method: 'POST', body }), { id: '42' })
  const [url, options] = fetch.mock.calls[0].arguments
  assert.equal(url, '/api/sessions')
  assert.equal(options.method, 'POST')
  assert.equal(new Headers(options.headers).get('Content-Type'), 'application/json')
  assert.deepEqual(JSON.parse(options.body), body)
})

test('HTTP error retains status, API details and Retry-After without retrying', async t => {
  const error = {
    code: 'TOO_MANY_REQUESTS', message: 'Слишком много запросов.',
    retryable: true, details: [],
  }
  const fetch = t.mock.method(globalThis, 'fetch', async () =>
    Response.json({ error }, { status: 429, headers: { 'Retry-After': '12' } }))
  await assert.rejects(request('/digests'), err => {
    assert.ok(err instanceof HttpError)
    assert.equal(err.status, 429)
    assert.deepEqual(err.error, error)
    assert.equal(err.message, error.message)
    assert.equal(err.retryAfterSeconds, 12)
    return true
  })
  assert.equal(fetch.mock.callCount(), 1)
})

test('unexpected HTTP error bodies use a generic message', async t => {
  const invalid = { code: 'INVALID', message: 'internal', retryable: false, details: [null] }
  for (const body of ['<html>internal</html>', '', JSON.stringify({ error: invalid })]) {
    const fetch = t.mock.method(globalThis, 'fetch', async () => new Response(body, { status: 502 }))
    await assert.rejects(request('/sessions'), {
      name: 'HttpError', status: 502, error: null, message: 'Не удалось выполнить запрос.',
    })
    fetch.mock.restore()
  }
})

test('invalid JSON on success is neither a network failure nor an empty list', async t => {
  t.mock.method(globalThis, 'fetch', async () => new Response('<html></html>'))
  await assert.rejects(request('/digests'), InvalidResponseError)
})

test('a lost POST response is not retried', async t => {
  const fetch = t.mock.method(globalThis, 'fetch', async () => { throw new TypeError('offline') })
  await assert.rejects(request('/sessions', { method: 'POST', body: {} }), NetworkError)
  assert.equal(fetch.mock.callCount(), 1)
})

test('cancellation while reading the body preserves the abort reason', async t => {
  const controller = new AbortController()
  t.mock.method(globalThis, 'fetch', async (_, { signal }) => ({
    text() {
      controller.abort()
      signal.throwIfAborted()
    },
  }))
  await assert.rejects(request('/sessions', { signal: controller.signal }), { name: 'AbortError' })
})
