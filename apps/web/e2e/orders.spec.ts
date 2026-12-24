import { randomUUID } from 'node:crypto'
import { expect, test, type APIRequestContext, type Page } from '@playwright/test'
import AxeBuilder from '@axe-core/playwright'

const body = { currency: 'BRL', items: [{ sku: 'BOOK_1', quantity: 1, unitPrice: 19.9 }] }

async function stock(request: APIRequestContext) {
  const response = await request.get('/api/inventory/stock?size=100')
  expect(response.ok()).toBeTruthy()
  const data = await response.json() as { items: { sku: string; available: number }[] }
  const book = data.items.find(item => item.sku === 'BOOK_1')
  if (!book) throw new Error('Synthetic BOOK_1 stock is missing')
  return book.available
}

async function submitFromForm(page: Page, scenario?: string) {
  await page.goto('/orders')
  if (scenario) await page.getByLabel('Demo payment scenario').selectOption(scenario)
  const responsePromise = page.waitForResponse(r => r.url().endsWith('/api/orders') && r.request().method() === 'POST')
  await page.getByRole('button', { name: 'Submit order' }).click()
  const response = await responsePromise
  expect(response.status()).toBe(202)
  const order = await response.json() as { id: string }
  await expect(page).toHaveURL(new RegExp(`/orders/${order.id}$`))
  await page.getByRole('link', { name: 'View saga timeline' }).click()
  return order.id
}

test('successful order reaches a persisted confirmed timeline', async ({ page, request }) => {
  const before = await stock(request)
  const id = await submitFromForm(page)
  await expect(page.getByRole('heading', { name: 'CONFIRMED' })).toBeVisible()
  await page.reload()
  await expect(page.getByRole('heading', { name: 'CONFIRMED' })).toBeVisible()
  const snapshot = await (await request.get(`/api/orders/${id}/saga`)).json() as { transitions: { sequence: string }[] }
  expect(new Set(snapshot.transitions.map(t => t.sequence)).size).toBe(snapshot.transitions.length)
  await expect.poll(() => stock(request)).toBe(before - 1)
})

test('duplicate requests return the same order and reject changed payloads', async ({ request }) => {
  const key = randomUUID()
  const headers = { 'Idempotency-Key': key }
  const first = await request.post('/api/orders', { headers, data: body })
  expect(first.status()).toBe(202)
  const order = await first.json() as { id: string }
  const repeat = await request.post('/api/orders', { headers, data: body })
  expect(repeat.ok()).toBeTruthy()
  expect((await repeat.json()).id).toBe(order.id)
  const conflict = await request.post('/api/orders', { headers, data: { ...body, currency: 'USD' } })
  expect(conflict.status()).toBe(409)
  await expect.poll(async () => (await (await request.get(`/api/orders/${order.id}`)).json()).status).toBe('CONFIRMED')
})

test('declined payment compensates the reservation and restores stock', async ({ page, request }) => {
  const before = await stock(request)
  const id = await submitFromForm(page, 'DECLINE')
  await expect(page.getByRole('heading', { name: 'CANCELLED' })).toBeVisible()
  await expect(page.getByText('Compensation completed')).toBeVisible()
  await expect.poll(() => stock(request)).toBe(before)
  const payment = await request.get(`/api/payments/${id}`)
  expect(payment.ok()).toBeTruthy()
  expect((await payment.json()).status).toBe('DECLINED')
})

test('stream interruption falls back to polling and reload reconciles history', async ({ page }) => {
  await page.route('**/saga/stream', route => route.abort())
  await submitFromForm(page)
  await expect(page.getByText(/Updates · polling/)).toBeVisible()
  await page.unroute('**/saga/stream')
  await page.reload()
  await expect(page.getByRole('heading', { name: 'CONFIRMED' })).toBeVisible()
  const transitions = page.getByRole('list', { name: 'Persisted saga history' }).getByRole('listitem')
  await expect(transitions).toHaveCount(4)
})

test('unavailable API shows a retry that can recover', async ({ page, request }) => {
  const response = await request.post('/api/orders', { headers: { 'Idempotency-Key': randomUUID() }, data: body })
  const { id } = await response.json() as { id: string }
  const path = `**/api/orders/${id}`
  await page.route(path, route => route.fulfill({ status: 503, body: 'Unavailable' }))
  await page.goto(`/orders/${id}`)
  await expect(page.getByRole('alert')).toContainText('Request failed (503)')
  await page.unroute(path)
  await page.getByRole('button', { name: 'Try again' }).click()
  await expect(page.getByRole('link', { name: 'View saga timeline' })).toBeVisible()
})

test('workspace supports keyboard navigation and automated accessibility checks', async ({ page }) => {
  await page.goto('/sagas')
  await page.keyboard.press('Tab')
  await expect(page.getByRole('link', { name: 'Skip to content' })).toBeFocused()
  await page.keyboard.press('Enter')
  await expect(page.getByRole('main')).toBeFocused()
  await page.getByLabel('Order ID').focus()
  await page.keyboard.type('invalid')
  await page.keyboard.press('Enter')
  await expect(page.getByRole('alert')).toContainText('Enter a valid order UUID')
  const results = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa']).analyze()
  expect(results.violations).toEqual([])
})
