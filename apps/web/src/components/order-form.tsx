import { useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router-dom'
import { Button } from './ui/button'
import { createOrder, demoCapabilities, type CreateOrder, type DemoScenario } from '../lib/api'

type Attempt = { key: string; body: CreateOrder; scenario?: DemoScenario }
const storageKey = 'order-operations.pending-request'

function restoreAttempt(): Attempt | null {
  try {
    const value = sessionStorage.getItem(storageKey)
    if (!value) return null
    const parsed = JSON.parse(value) as Attempt
    return typeof parsed.key === 'string' && Array.isArray(parsed.body?.items) && parsed.body.items.length === 1 ? parsed : null
  } catch { return null }
}

export function OrderForm() {
  const [attempt, setAttempt] = useState<Attempt | null>(restoreAttempt)
  const [sku, setSku] = useState(attempt?.body.items[0].sku ?? 'BOOK_1')
  const [quantity, setQuantity] = useState(String(attempt?.body.items[0].quantity ?? 1))
  const [price, setPrice] = useState(String(attempt?.body.items[0].unitPrice ?? '19.90'))
  const [currency, setCurrency] = useState(attempt?.body.currency ?? 'BRL')
  const [scenario, setScenario] = useState<DemoScenario | ''>(attempt?.scenario ?? '')
  const capabilities = useQuery({ queryKey: ['demo-capabilities'], queryFn: ({ signal }) => demoCapabilities(signal), retry: false })
  const [validation, setValidation] = useState('')
  const client = useQueryClient()
  const navigate = useNavigate()
  const mutation = useMutation({
    mutationFn: (request: Attempt) => createOrder(request.body, request.key, request.scenario),
    retry: false,
    onSuccess: order => {
      sessionStorage.removeItem(storageKey)
      void client.invalidateQueries({ queryKey: ['orders'] })
      navigate(`/orders/${order.id}`)
    },
  })
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (attempt) { mutation.mutate(attempt); return }
    const q = Number(quantity)
    const p = Number(price)
    if (!/^[A-Z0-9_-]{1,64}$/.test(sku) || !Number.isInteger(q) || q < 1 || q > 1000 ||
      !/^\d{1,12}(\.\d{1,2})?$/.test(price) || !Number.isFinite(p) || p <= 0) {
      setValidation('Use an uppercase SKU, quantity 1–1000 and a positive price with up to two decimals.')
      return
    }
    setValidation('')
    const next: Attempt = { key: crypto.randomUUID(), body: { currency, items: [{ sku, quantity: q, unitPrice: p }] },
      ...(scenario ? { scenario } : {}) }
    setAttempt(next)
    try { sessionStorage.setItem(storageKey, JSON.stringify(next)) } catch { /* The in-memory key remains usable. */ }
    mutation.mutate(next)
  }
  function reset() {
    sessionStorage.removeItem(storageKey)
    setAttempt(null)
    setValidation('')
    mutation.reset()
  }
  return <section className="surface">
    <h2 className="panel-title">Create order</h2>
    <p className="panel-description">Submit a synthetic order for processing.</p>
    <form className="order-form" onSubmit={submit}>
      <div className="form-grid">
        <label>SKU<input value={sku} disabled={!!attempt} onChange={e => setSku(e.target.value.toUpperCase())} /></label>
        <label>Quantity<input type="number" min="1" max="1000" value={quantity} disabled={!!attempt} onChange={e => setQuantity(e.target.value)} /></label>
        <label>Unit price<input inputMode="decimal" value={price} disabled={!!attempt} onChange={e => setPrice(e.target.value)} /></label>
        <label>Currency<select value={currency} disabled={!!attempt} onChange={e => setCurrency(e.target.value)}>
          {['BRL', 'USD', 'EUR'].map(c => <option key={c}>{c}</option>)}</select></label>
        {!!capabilities.data?.paymentScenarios.length && <label>Demo payment scenario
          <select value={scenario} disabled={!!attempt} onChange={e => setScenario(e.target.value as DemoScenario | '')}>
            <option value="">Default</option>
            {capabilities.data.paymentScenarios.map(s => <option key={s} value={s}>{s.replaceAll('_', ' ')}</option>)}
          </select></label>}
      </div>
      {validation && <p className="field-error" role="alert">{validation}</p>}
      {mutation.isError && <p className="field-error" role="alert">{mutation.error.message} Retry uses the same request key.</p>}
      {attempt && !mutation.isPending && <p className="panel-description">The submitted details are locked for safe retry. Starting a new request may create another order.</p>}
      <div className="form-actions"><Button type="submit" disabled={mutation.isPending}>
        {mutation.isPending ? 'Submitting…' : attempt ? 'Retry same request' : 'Submit order'}</Button>
        {attempt && !mutation.isPending && <Button type="button" variant="outline" onClick={reset}>Start new request</Button>}</div>
    </form>
  </section>
}
