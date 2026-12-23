import { useState, type FormEvent } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { ArrowLeft, Search } from 'lucide-react'
import { Button } from '../components/ui/button'
import { EmptyState, ErrorState, LoadingState } from '../components/ui/states'
import { getOrder, listOrders, orderKey } from '../lib/api'
import { OrderForm } from '../components/order-form'
import { PagedTable } from '../components/paged-table'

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
    <h1>Orders</h1><p>Create orders and inspect their processing status.</p></div>
    <OrderForm />
    <section className="surface"><form className="lookup-form" onSubmit={submit}>
      <label htmlFor="order-id">Order ID</label><div className="input-row">
        <input id="order-id" value={id} onChange={event => { setId(event.target.value); setError('') }}
          placeholder="xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx" aria-invalid={!!error}
          aria-describedby={error ? 'order-id-error' : undefined} />
        <Button type="submit"><Search size={16} /> Find order</Button></div>
      {error && <p id="order-id-error" className="field-error" role="alert">{error}</p>}
    </form></section>
    <PagedTable title="Recent orders" queryKey={['orders', 'list']} fetchPage={listOrders} rowKey={o => o.id}
      columns={[
        { label: 'Order', render: o => <Link className="record-link mono" to={`/orders/${o.id}`}>{o.id}</Link> },
        { label: 'Status', render: o => o.status.replaceAll('_', ' ') },
        { label: 'Total', render: o => `${o.currency} ${o.total.toFixed(2)}` },
        { label: 'Created', render: o => new Date(o.createdAt).toLocaleString() },
      ]} />
  </>
}

export function OrderPage() {
  const { id = '' } = useParams()
  const valid = uuid.test(id)
  const query = useQuery({ queryKey: orderKey(id), queryFn: ({ signal }) => getOrder(id, signal), enabled: valid,
    refetchInterval: q => q.state.data && ['CONFIRMED', 'REJECTED', 'CANCELLED'].includes(q.state.data.status) ? false : 3000 })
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
