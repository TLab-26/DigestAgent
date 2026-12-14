import { expect, test } from '@playwright/test'

const createdAt = '2026-12-10T08:30:00Z'
const timezone = 'Europe/Samara'
const issue = {
  id: '9007199254740993', title: 'Выпуск', createdAt, timezone,
  scheduleId: '4', scheduleTitle: 'Новости',
}
const text = '## Итоги\n\n**Релиз** состоялся.\n\n- Вышла версия 2'
const sessions = [{ id: '1', title: 'Первый' }, { id: '2', title: 'Второй' }]
const list = items => ({ items, nextCursor: null })
const operation = { requestId: 'r', status: 'running', sessionId: '1', error: null }
const row = (sequence, content, fields = {}) => ({
  id: String(sequence), sequence: String(sequence), createdAt, content,
  kind: 'message', role: 'assistant', toolCalls: [], toolCallId: null, digest: null, ...fields,
})
const history = (items, extra = {}) => ({
  items, nextBeforeSequence: null, nextAfterSequence: items.at(-1)?.sequence ?? '0',
  hasMore: false, latestRequest: null, ...extra,
})

test.beforeEach(async ({ page }) => {
  await page.route('**/api/**', route => {
    const path = new URL(route.request().url()).pathname
    if (path === '/api/sessions') return route.fulfill({ json: list(sessions) })
    if (path === '/api/digests') return route.fulfill({ json: list([issue]) })
    return route.fulfill({ status: 404, json: { error: {
      code: 'DIGEST_NOT_FOUND', message: 'Сводка не найдена.', details: [], retryable: false,
    } } })
  })
})

test('create once, send on Enter, restore pending request and show failed operation', async ({ page }) => {
  let posts = 0
  let failed = false
  await page.route('**/api/sessions', route => {
    expect(route.request().postDataJSON().title).toBe('Привет')
    return route.fulfill({ status: 201, json: sessions[0] })
  })
  await page.route('**/api/sessions/1/requests', route => {
    posts++
    expect(route.request().postDataJSON()).toEqual({ content: 'Привет' })
    return route.fulfill({ status: 202, json: operation })
  })
  await page.route('**/api/sessions/1/messages*', route => route.fulfill({ json: history([
    row(1, 'Привет', { role: 'user' }),
  ], { latestRequest: failed ? { ...operation, status: 'failed',
    error: { code: 'AGENT_FAILED', message: 'Не удалось ответить.' } } : operation }) }))
  await page.goto('/')
  const field = page.getByRole('textbox')
  await field.fill('Привет')
  await field.press('Enter')
  await expect(page).toHaveURL(/\/chat\/1$/)
  await page.reload()
  await expect(page.getByText('Агент готовит ответ…')).toBeVisible()
  await field.fill('Ещё')
  await field.press('Enter')
  await expect(page.getByRole('button', { name: 'Отправить' })).toBeDisabled()
  failed = true
  await expect(page.getByRole('alert')).toHaveText('Не удалось ответить.')
  expect(posts).toBe(1)
})

test('poll across failure, drain pages, deduplicate, update and open the same digest', async ({ page }) => {
  const digest = row('9007199254740994', text, { kind: 'digest', digest: issue })
  let interrupted = false
  await page.route('**/api/digests/' + issue.id, route => route.fulfill({ json: { ...issue, content: text + ' обновлена' } }))
  await page.route('**/api/sessions/1/messages*', route => {
    const after = new URL(route.request().url()).searchParams.get('afterSequence')
    if (!after) return route.fulfill({ json: history([row(1, 'Начало')], { latestRequest: operation }) })
    if (!interrupted) {
      interrupted = true
      return route.abort()
    }
    if (after === '1') return route.fulfill({ json: history([digest], { hasMore: true }) })
    if (after === digest.sequence) return route.fulfill({ json: history([
      digest, row('9007199254740995', 'Ответ агента'),
      row('9007199254740996', null, { kind: 'digestUpdate', digest: issue }),
    ]) })
    return route.fulfill({ json: history([], { nextAfterSequence: after }) })
  })
  await page.goto('/chat/1')
  await expect(page.getByRole('alert')).toBeVisible()
  await expect(page.getByText('Начало')).toBeVisible()
  await expect(page.getByText('Ответ агента')).toBeVisible()
  await expect(page.locator('.digest-card')).toHaveCount(1)
  await expect(page.locator('.digest-card + div')).toContainText('Ответ агента')
  const open = page.getByText('Читать полностью')
  await open.click()
  const modal = page.getByRole('dialog')
  const heading = modal.getByRole('heading', { name: 'Выпуск' })
  await expect(heading).toBeFocused()
  await expect(heading).toHaveCSS('outline-style', 'none')
  const close = modal.getByRole('button', { name: 'Закрыть' })
  const background = await close.evaluate(node => getComputedStyle(node).backgroundColor)
  await page.keyboard.press('Tab')
  await expect(close).toBeFocused()
  await expect(close).toHaveCSS('outline-style', 'none')
  await expect(close).not.toHaveCSS('background-color', background)
  await expect(modal).toContainText('версия 2 обновлена')
  await page.keyboard.press('Escape')
  await expect(open).toBeFocused()
  await page.getByText('Открыть выпуск').click()
  await expect(page).toHaveURL(new RegExp('/digests/' + issue.id + '$'))
  await expect(page.locator('article.page')).toContainText('версия 2 обновлена')
})

test('session switch ignores a late response and older messages preserve order', async ({ page }) => {
  let release
  const gate = new Promise(resolve => { release = resolve })
  await page.route('**/api/sessions/1/messages*', async route => {
    await gate
    await route.fulfill({ json: history([row(1, 'Другой диалог')]) })
  })
  await page.route('**/api/sessions/2/messages*', route => route.fulfill({
    json: route.request().url().includes('beforeSequence=2')
      ? history([row(1, 'Ранее')], { nextAfterSequence: null })
      : history([row(2, 'Позже')], { nextBeforeSequence: '2' }),
  }))
  const started = page.waitForRequest('**/api/sessions/1/messages')
  await page.goto('/chat/1')
  await started
  await page.getByText('Второй').click()
  await expect(page.getByText('Позже')).toBeVisible()
  release()
  await page.getByText('Показать предыдущие сообщения').click()
  await expect(page.locator('.messages')).toHaveText('РанееПозже')
})

test('markdown, tool data and safe links', async ({ page }) => {
  await page.route('**/api/sessions/1/messages*', route => route.fulfill({ json: history([
    row(1, null, { toolCalls: [{ id: 'a', name: 'search', arguments: { query: 'Релиз' } }] }),
    row(2, 'Результат', { role: 'tool', toolCallId: 'a' }),
    row(3, text + '\n\n[Подробнее](/digests/42) [опасно](javascript:alert(1)) <button>HTML</button>'),
  ]) }))
  await page.goto('/chat/1')
  await expect(page.getByText('Вызов инструмента · search')).toBeHidden()
  await page.getByText('Служебная информация').click()
  await expect(page.getByText('Вызов инструмента · search')).toBeVisible()
  await expect(page.getByText('Результат', { exact: true })).toBeVisible()
  await expect(page.locator('pre').first()).toContainText('Релиз')
  await expect(page.locator('.markdown li')).toHaveText('Вышла версия 2')
  await expect(page.locator('.markdown button, .markdown [href^="javascript:"]')).toHaveCount(0)
  await page.getByText('Подробнее').click()
  await expect(page.getByRole('alert')).toContainText('Сводка не найдена.')
})

test('copy only the answer, excluding schedule metadata and tool results', async ({ page, context }) => {
  await context.grantPermissions(['clipboard-write', 'clipboard-read'])
  const line = '- [id=1] «События за неделю» — cron `0 42 11 2 12 *`, источник CI'
  await page.route('**/api/sessions/1/messages*', route => route.fulfill({ json: history([
    row(1, 'Мои подписки', { role: 'user' }),
    row(2, 'Проверяю', { toolCalls: [{ id: 'a', name: 'list', arguments: {} }] }),
    row(3, 'Сырые данные\n'.repeat(100), { role: 'tool', toolCallId: 'a' }),
    row(4, 'Подписки\n\n' + line),
  ]) }))
  await page.goto('/chat/1')
  const copy = page.getByRole('button', { name: 'Скопировать ответ' })
  await expect(copy).toHaveCount(1)
  await expect(page.locator('.markdown li')).toHaveText('«События за неделю», источник CI')
  await expect(page.getByText(/id=1/)).toBeHidden()
  await page.getByText('Служебная информация').click()
  await expect(page.getByText(/id=1/)).toBeVisible()
  await expect(page.getByText('Служебная информация')).toBeInViewport()
  await copy.click()
  await expect(page.getByText('Скопировано')).toBeVisible()
  expect(await page.evaluate(() => navigator.clipboard.readText())).toBe('Подписки\n\n- «События за неделю», источник CI')
})

test('clipboard unavailable leaves the answer readable', async ({ page }) => {
  await page.addInitScript(() => Object.defineProperty(navigator, 'clipboard', { value: undefined }))
  await page.route('**/api/sessions/1/messages*', route => route.fulfill({ json: history([row(1, text)]) }))
  await page.goto('/chat/1')
  await expect(page.getByText('Служебная информация')).toHaveCount(0)
  await page.getByRole('button', { name: 'Скопировать ответ' }).click()
  await expect(page.getByText('Не удалось скопировать')).toBeVisible()
  await expect(page.locator('.markdown li')).toHaveText('Вышла версия 2')
})

test('digest pagination, grouping and refreshing', async ({ page }) => {
  const items = Array.from({ length: 11 }, (_, i) => ({ ...issue, id: String(i + 1), title: 'Выпуск ' + (i + 1) }))
  const extra = { ...issue, title: 'Разовая', scheduleId: null, scheduleTitle: null }
  await page.route('**/api/digests?*', route => {
    const cursor = new URL(route.request().url()).searchParams.get('cursor')
    return route.fulfill({ json: cursor === 'a+b' ? list([items[10], extra]) : { items: items.slice(0, 10), nextCursor: 'a+b' } })
  })
  await page.goto('/digests')
  await expect(page.locator('.issue-row')).toHaveCount(10)
  await page.getByText('Далее').click()
  await expect(page.locator('main')).toContainText('Разовая')
  await page.getByText('Назад').click()
  await expect(page.locator('.group').first().locator('a')).toHaveCount(6)
  await page.getByText('Показать больше').click()
  await expect(page.locator('.group').first().locator('a')).toHaveCount(11)
  await page.getByText('Без расписания', { exact: true }).first().click()
  await expect(page.locator('.issue-row')).toHaveCount(1)
  extra.title = 'Новая'
  await page.getByText('Обновить').click()
  await expect(page.locator('main')).toContainText('Новая')
})

test('schedules refresh on return, reflect timezone, state, source and origin', async ({ page }) => {
  let state = 'active'
  await page.route('**/api/schedules?*', route => route.fulfill({ json: list([{
    id: '3', state, title: 'Обзор', timezone, cronExpression: '0 0 9 * * *',
    lastRunAt: createdAt, nextRunAt: state === 'active' ? createdAt : null, lastError: null,
    originSessionId: '2', promptTemplate: 'Подготовь обзор.',
    sources: [{ id: '1', name: 'Пресса', status: 'ACTIVE', url: 'https://example.org' }],
  }]) }))
  await page.goto('/schedules')
  await expect(page.locator('.schedule')).toContainText('12:30')
  await expect(page.locator('.schedule')).toContainText('Пресса')
  await page.getByText('Параметры генерации').click()
  await expect(page.getByText('Подготовь обзор.')).toBeVisible()
  await page.getByText('Перейти в диалог').click()
  await expect(page).toHaveURL(/\/chat\/2$/)
  state = 'paused'
  await page.getByRole('link', { name: 'Расписания' }).click()
  await expect(page.getByText('Приостановлено')).toBeVisible()
  await expect(page.getByText('Следующий запуск')).toHaveCount(0)
})

for (const [path, empty] of [['digests', 'Сводок пока нет.'], ['schedules', 'Расписаний пока нет.']]) {
  test(path + ' loading, error and empty response on a narrow screen', async ({ page }) => {
    await page.setViewportSize({ width: 320, height: 640 })
    await page.emulateMedia({ colorScheme: 'dark', reducedMotion: 'reduce' })
    let fail = true
    let release
    const gate = new Promise(resolve => { release = resolve })
    await page.route('**/api/' + path + '?*', async route => {
      await gate
      if (fail) return route.fulfill({ status: 500, body: 'internal' })
      await route.fulfill({ json: list([]) })
    })
    await page.goto('/' + path)
    await expect(page.locator('main .loading')).toBeVisible()
    await expect(page.locator('aside button').first()).toHaveAttribute('aria-expanded', 'false')
    release()
    await expect(page.locator('main [role="alert"]')).toHaveText('Не удалось выполнить запрос.')
    await expect(page.getByText(empty)).toHaveCount(0)
    fail = false
    await page.getByText('Обновить').click()
    await expect(page.getByText(empty)).toBeVisible()
    expect(await page.evaluate(() => document.querySelector('main').scrollWidth <= document.querySelector('main').clientWidth)).toBe(true)
  })
}

test('do not resubmit a conflicting message, preserve draft and wait for accepted work', async ({ page }) => {
  let posts = 0
  let release
  const gate = new Promise(resolve => { release = resolve })
  await page.route('**/api/sessions/1/messages*', async route => {
    if (posts) await gate
    await route.fulfill({ json: history([], { latestRequest: posts ? operation : null }) })
  })
  await page.route('**/api/sessions/1/requests', route => {
    posts++
    return route.fulfill({ status: 409, json: { error: {
      code: 'REQUEST_IN_PROGRESS', message: 'Запрос уже принят.', retryable: true, details: [],
    } } })
  })
  await page.goto('/chat/1')
  await expect(page.getByText('В диалоге пока нет сообщений.')).toBeVisible()
  await page.getByRole('textbox').fill('Отправить один раз')
  const refresh = page.waitForRequest('**/messages?afterSequence=0')
  await page.getByRole('button', { name: 'Отправить' }).click()
  await refresh
  await page.getByRole('textbox').press('Enter')
  await expect(page.getByRole('button', { name: 'Отправить' })).toBeDisabled()
  release()
  await expect(page.getByText('Агент готовит ответ…')).toBeVisible()
  await expect(page.getByRole('textbox')).toHaveValue('Отправить один раз')
  await expect(page.getByRole('alert')).toContainText('Запрос уже принят.')
  await page.getByRole('textbox').press('Enter')
  expect(posts).toBe(1)
})

test('older history never renders a digestUpdate as a second digest', async ({ page }) => {
  await page.route('**/api/sessions/1/messages*', route => {
    const url = new URL(route.request().url())
    const json = url.searchParams.has('beforeSequence')
      ? history([row(1, text, { kind: 'digest', digest: issue }),
          row(2, null, { kind: 'digestUpdate', digest: issue })], { nextAfterSequence: null })
      : history([row(3, 'Новый ответ')], { nextBeforeSequence: '3' })
    return route.fulfill({ json })
  })
  await page.goto('/chat/1')
  await page.getByText('Показать предыдущие сообщения').click()
  await expect(page.getByText('Читать полностью').first()).toBeVisible()
  await expect(page.getByText('Читать полностью')).toHaveCount(1)
  await expect(page.locator('.digest-card')).toContainText('Релиз')
})

test('two full digest pages start at the top even on a phone', async ({ page }) => {
  await page.setViewportSize({ width: 375, height: 720 })
  const rows = Array.from({ length: 25 }, (_, i) => ({ ...issue, id: String(i + 1), title: 'Выпуск ' + (i + 1) }))
  await page.route('**/api/digests?*', route => route.fulfill({ json: list(rows) }))
  await page.goto('/digests')
  await page.getByText('Далее').click()
  await expect(page.getByText('Выпуск 11', { exact: true })).toBeInViewport()
  await page.getByText('Назад').click()
  await expect(page.getByText('Выпуск 1', { exact: true })).toBeInViewport()
})

test('lost creation response refreshes session list without repeating POST', async ({ page }) => {
  let posts = 0
  await page.route('**/api/sessions*', route => {
    if (route.request().method() === 'POST') {
      posts++
      return route.abort()
    }
    return route.fulfill({ json: list(posts ? sessions : []) })
  })
  await page.goto('/chat')
  await expect(page.getByText('Здесь появятся ваши диалоги.')).toBeVisible()
  await page.getByRole('textbox').fill('Первый')
  await page.getByRole('textbox').press('Enter')
  await expect(page.getByRole('alert')).toContainText('Проверьте список диалогов')
  await expect(page.getByRole('link', { name: 'Первый' })).toBeVisible()
  expect(posts).toBe(1)
})
