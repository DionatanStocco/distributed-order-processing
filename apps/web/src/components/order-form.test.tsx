import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { describe, expect, it, vi } from 'vitest'
import { OrderForm } from './order-form'

const id = '3584824e-aa73-4939-9bf0-db21498f652b'

function renderForm(fetcher: ReturnType<typeof vi.fn>) {
  vi.stubGlobal('fetch', fetcher)
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(<QueryClientProvider client={client}><MemoryRouter initialEntries={['/orders']}>
    <Routes><Route path="/orders" element={<OrderForm />} /><Route path="/orders/:id" element={<p>Order details</p>} /></Routes>
  </MemoryRouter></QueryClientProvider>)
}

const response = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status })

describe('OrderForm', () => {
  it('announces invalid prices without submitting an order', async () => {
    const fetcher = vi.fn().mockResolvedValue(response({ paymentScenarios: [] }))
    renderForm(fetcher)
    const user = userEvent.setup()
    await user.clear(screen.getByLabelText('Unit price'))
    await user.type(screen.getByLabelText('Unit price'), '0')
    await user.click(screen.getByRole('button', { name: 'Submit order' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('positive price')
    expect(fetcher.mock.calls.some(([path]) => path === '/api/orders')).toBe(false)
  })

  it('submits the selected demo scenario and navigates to the order', async () => {
    const fetcher = vi.fn().mockImplementation((path: string) => Promise.resolve(path.endsWith('/capabilities')
      ? response({ paymentScenarios: ['DECLINE'] }) : response({ id }, 202)))
    renderForm(fetcher)
    const user = userEvent.setup()
    await user.selectOptions(await screen.findByLabelText('Demo payment scenario'), 'DECLINE')
    await user.click(screen.getByRole('button', { name: 'Submit order' }))
    expect(await screen.findByText('Order details')).toBeInTheDocument()
    const [, request] = fetcher.mock.calls.find(([path]) => path === '/api/orders')!
    expect(request.headers['X-Demo-Payment-Scenario']).toBe('DECLINE')
    expect(request.headers['Idempotency-Key']).toMatch(/^[0-9a-f-]{36}$/)
  })

  it('reuses the same key and body after an uncertain response', async () => {
    let posts = 0
    const fetcher = vi.fn().mockImplementation((path: string) => {
      if (path.endsWith('/capabilities')) return Promise.resolve(response({ paymentScenarios: [] }))
      return ++posts === 1 ? Promise.reject(new Error('Connection lost')) : Promise.resolve(response({ id }, 202))
    })
    renderForm(fetcher)
    const user = userEvent.setup()
    await user.click(screen.getByRole('button', { name: 'Submit order' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Retry uses the same request key')
    await user.click(screen.getByRole('button', { name: 'Retry same request' }))
    await screen.findByText('Order details')
    const requests = fetcher.mock.calls.filter(([path]) => path === '/api/orders').map(([, init]) => init)
    expect(requests).toHaveLength(2)
    expect(requests[1]).toEqual(requests[0])
  })

  it('hides demo controls when the backend disables them', async () => {
    const fetcher = vi.fn().mockResolvedValue(response({ paymentScenarios: [] }))
    renderForm(fetcher)
    await waitFor(() => expect(fetcher).toHaveBeenCalled())
    expect(screen.queryByLabelText('Demo payment scenario')).not.toBeInTheDocument()
  })
})
