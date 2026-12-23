import { useState, type FormEvent } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { ArrowLeft, Search } from 'lucide-react'
import { Button } from '../components/ui/button'
import { EmptyState, ErrorState, LoadingState } from '../components/ui/states'
import { getOrder, orderKey } from '../lib/api'

const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

export function OrdersPage() {
  const [id, setId] = useState('')
  const [error, setError] = useState('')
  const navigate = useNavigate()
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!uuid.test(id.trim())) { setError('Enter a valid order UUID.'); return }
    navigate(`/orders/${id.trim()}`)
  }
  return <><div className="page-heading"><div className="eyebrow">WORKSPACE / ORDERS</div>
    <h1>Orders</h1><p>Find an existing order by its identifier.</p></div>
    <section className="surface"><form className="lookup-form" onSubmit={submit}>
      <label htmlFor="order-id">Order ID</label><div className="input-row">
        <input id="order-id" value={id} onChange={event => { setId(event.target.value); setError('') }}
          placeholder="xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx" aria-invalid={!!error}
          aria-describedby={error ? 'order-id-error' : undefined} />
        <Button type="submit"><Search size={16} /> Find order</Button></div>
      {error && <p id="order-id-error" className="field-error" role="alert">{error}</p>}
    </form></section>
    <div className="surface spaced"><EmptyState title="Order list unavailable">
      A paginated order list will appear when the corresponding API is available.
    </EmptyState></div>
  </>
}

export function OrderPage() {
  const { id = '' } = useParams()
  const valid = uuid.test(id)
  const query = useQuery({ queryKey: orderKey(id), queryFn: ({ signal }) => getOrder(id, signal), enabled: valid })
  return <><Button asChild variant="ghost" size="sm"><Link to="/orders"><ArrowLeft size={16} /> Orders</Link></Button>
    <div className="page-heading"><div className="eyebrow">WORKSPACE / ORDER DETAILS</div>
      <h1>Order details</h1><p className="mono">{id}</p></div>
    <section className="surface">
      {!valid ? <ErrorState message="The order identifier is invalid." /> :
        query.isPending ? <LoadingState /> :
          query.isError ? <ErrorState message={query.error.message} retry={() => void query.refetch()} /> :
            <><div className="order-summary"><div><div className="eyebrow">STATUS</div>
              <strong>{query.data.status.replaceAll('_', ' ')}</strong></div>
              <div><div className="eyebrow">TOTAL</div><strong>{query.data.currency} {query.data.total.toFixed(2)}</strong></div>
              <div><div className="eyebrow">CREATED</div><strong>{new Date(query.data.createdAt).toLocaleString()}</strong></div>
            </div>
              <div className="table-wrap"><table><caption>Order items</caption>
                <thead><tr><th>SKU</th><th>Quantity</th><th>Unit price</th></tr></thead>
                <tbody>{query.data.items.map(item => <tr key={item.sku}><td>{item.sku}</td>
                  <td>{item.quantity}</td><td>{query.data.currency} {item.unitPrice.toFixed(2)}</td></tr>)}</tbody>
              </table></div></>}
    </section>
  </>
}

const descriptions = {
  inventory: ['Inventory', 'Inspect stock levels and reservations.', 'Inventory read APIs are planned for a later stage.'],
  payments: ['Payments', 'Inspect simulated payment operations.', 'A payment list API is planned for a later stage.'],
  sagas: ['Saga monitor', 'Follow order workflow transitions.', 'Persisted transition views are planned for a later stage.'],
} as const

export function UnavailablePage({ area }: { area: keyof typeof descriptions }) {
  const [title, description, message] = descriptions[area]
  return <><div className="page-heading"><div className="eyebrow">WORKSPACE / {title.toUpperCase()}</div>
    <h1>{title}</h1><p>{description}</p></div>
    <section className="surface"><EmptyState title="Data view unavailable">{message}</EmptyState></section>
  </>
}

export function NotFoundPage() {
  return <section className="surface"><EmptyState title="Page not found">This workspace route does not exist.</EmptyState>
    <div className="center-action"><Button asChild><Link to="/">Return to overview</Link></Button></div></section>
}
