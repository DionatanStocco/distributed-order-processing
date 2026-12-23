import { Link, useSearchParams } from 'react-router-dom'
import { PagedTable } from '../components/paged-table'
import { listPayments, listReservations, listStock } from '../lib/api'

const date = (value: string) => new Date(value).toLocaleString()
const orderLink = (id: string) => <Link className="record-link mono" to={`/orders/${id}`}>{id}</Link>

export function InventoryPage() {
  const [params] = useSearchParams()
  const reservations = params.get('view') === 'reservations'
  return <><div className="page-heading"><div className="eyebrow">WORKSPACE / INVENTORY</div>
    <h1>Inventory</h1><p>Inspect persisted stock and reservations.</p></div>
    <div className="view-tabs" aria-label="Inventory views">
      <Link className={!reservations ? 'selected' : ''} to="/inventory">Stock</Link>
      <Link className={reservations ? 'selected' : ''} to="/inventory?view=reservations">Reservations</Link>
    </div>
    {reservations ?
      <PagedTable key="reservations" title="Reservations" queryKey={['inventory', 'reservations']} fetchPage={listReservations}
        rowKey={r => r.orderId} columns={[
          { label: 'Order', render: r => orderLink(r.orderId) }, { label: 'Status', render: r => r.status },
          { label: 'Updated', render: r => date(r.updatedAt) },
        ]} /> :
      <PagedTable key="stock" title="Stock availability" queryKey={['inventory', 'stock']} fetchPage={listStock}
        rowKey={r => r.sku} columns={[
          { label: 'SKU', render: r => r.sku }, { label: 'Available units', render: r => r.available },
        ]} />}
  </>
}

export function PaymentsPage() {
  return <><div className="page-heading"><div className="eyebrow">WORKSPACE / PAYMENTS</div>
    <h1>Payments</h1><p>Inspect simulated payment operations. No card details are collected.</p></div>
    <PagedTable title="Payment operations" queryKey={['payments', 'list']} fetchPage={listPayments}
      rowKey={p => p.operationId} columns={[
        { label: 'Order', render: p => orderLink(p.orderId) },
        { label: 'Status', render: p => p.status.replaceAll('_', ' ') },
        { label: 'Amount', render: p => `${p.currency} ${p.amount.toFixed(2)}` },
        { label: 'Attempts', render: p => p.attempts }, { label: 'Updated', render: p => date(p.updatedAt) },
      ]} />
  </>
}
