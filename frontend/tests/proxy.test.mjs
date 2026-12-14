import assert from 'node:assert/strict'
import { once } from 'node:events'
import { createServer } from 'node:http'
import test from 'node:test'
import { createServer as createViteServer } from 'vite'

test('Vite forwards API requests and leaves page routes to React Router', async t => {
  const received = []
  const backend = createServer(async (req, res) => {
    let body = ''
    for await (const chunk of req) body += chunk
    received.push([req.method, req.url, body])
    res.writeHead(503, { 'Content-Type': 'application/json', 'Retry-After': '30' })
    res.end('{"error":{"code":"SERVICE_UNAVAILABLE"}}')
  })
  backend.listen(0, '127.0.0.1')
  await once(backend, 'listening')
  t.after(() => backend.close())

  process.env.API_TARGET = 'http://127.0.0.1:' + backend.address().port
  const vite = await createViteServer({
    cacheDir: 'node_modules/.vite-proxy-test',
    server: { host: '127.0.0.1', port: 0, hmr: false, watch: null },
    optimizeDeps: { noDiscovery: true },
  })
  t.after(() => vite.close())
  await vite.listen()
  const origin = 'http://127.0.0.1:' + vite.httpServer.address().port
  const path = '/api/sessions?cursor=a%2Bb%3D'
  const response = await fetch(origin + path, { headers: { Accept: 'text/html' } })
  assert.equal(response.status, 503)
  assert.equal(response.headers.get('Retry-After'), '30')
  assert.equal(await response.text(), '{"error":{"code":"SERVICE_UNAVAILABLE"}}')

  const post = await fetch(origin + '/api/sessions', {
    method: 'POST', body: '{}', headers: { 'Content-Type': 'application/json' },
  })
  assert.equal(post.status, 503)
  await post.text()

  const page = await fetch(origin + '/chat/42', { headers: { Accept: 'text/html' } })
  assert.match(await page.text(), /id="root"/)
  assert.deepEqual(received, [['GET', path, ''], ['POST', '/api/sessions', '{}']])
})
