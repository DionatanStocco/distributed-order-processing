import { useQuery, useQueryClient } from '@tanstack/react-query'
import { Activity, ArrowRight, Boxes, ClipboardList, CreditCard, RefreshCw, Server, Workflow } from 'lucide-react'
import { Link } from 'react-router-dom'
import { Button } from '../components/ui/button'
import { inventoryCounts, orderCounts, paymentCounts, services, type ServiceId } from '../lib/api'
import { useHealthQueries } from '../hooks/use-health'

const serviceIcons = { orders: ClipboardList, inventory: Boxes, payments: CreditCard }

function HealthIllustration() {
  return <svg className="health-art" viewBox="0 0 220 130" fill="none" aria-hidden="true">
    <defs><pattern id="dots" width="12" height="12" patternUnits="userSpaceOnUse">
      <circle cx="2" cy="2" r="1" fill="#d38a50" opacity=".42" />
    </pattern></defs>
    <rect width="220" height="130" fill="url(#dots)" />
    <g stroke="#f3a35f" strokeWidth="1.5" strokeLinejoin="round">
      <path d="M36 73 106 40 177 73 106 108Z" fill="#442719" />
      <path d="M36 73v12l70 35 71-35V73M106 108v12" />
      <path d="m51 54 55-27 56 27-56 28Z" fill="#653719" />
      <path d="M51 54v11l55 28 56-28V54M106 82v11" />
      <path d="m68 35 38-19 39 19-39 20Z" fill="#a75019" />
      <path d="M68 35v10l38 20 39-20V35M106 55v10" />
      <path d="m96 35 10-5 11 5-11 6Z" fill="#ffb16b" stroke="#ffb16b" />
    </g>
  </svg>
}

export function HealthPanel({ detailed = false }: { detailed?: boolean }) {
  const queries = useHealthQueries()
  const client = useQueryClient()
  const up = queries.filter(query => !query.isError && query.data?.status === 'UP').length
  const pending = queries.some(query => query.isPending)
  const refreshing = queries.some(query => query.isFetching)
  const title = pending ? 'Checking services' : up === services.length ? 'All services operational' : 'Service attention needed'
  return <>
    {!detailed && <section className="health-banner" aria-label="System status summary">
      <div className="banner-copy"><div className="banner-label"><span className="live-dot" />SYSTEM STATUS</div>
        <h2>{title}</h2>
        <p>{pending ? 'Waiting for service health responses.' : `${up} of ${services.length} services reporting healthy.`}</p>
      </div>
      <HealthIllustration />
    </section>}
    <section className="section-block" aria-labelledby="health-heading">
      <div className="section-heading"><div><div className="eyebrow">MONITORING</div>
        <h2 id="health-heading">{detailed ? 'Service status' : 'Service health'}</h2></div>
        <Button variant="outline" size="sm" onClick={() => void client.invalidateQueries({ queryKey: ['health'] })}>
          <RefreshCw size={15} className={refreshing ? 'animate-spin' : ''} /> Refresh
        </Button>
      </div>
      <div className="service-grid">
        {services.map((service, index) => {
          const query = queries[index]
          const Icon = serviceIcons[service.id as ServiceId]
          const status = query.isPending ? 'Checking' : query.isError ? 'Unavailable' :
            query.data?.status === 'UP' ? 'Healthy' : query.data?.status ?? 'Unknown'
          const tone = status === 'Healthy' ? 'healthy' : status === 'Checking' ? 'neutral' : 'warning'
          return <article className="service-card" key={service.id}>
            <div className="card-top"><span className="service-icon"><Icon size={21} /></span>
              <span className={`status-pill ${tone}`}><i />{status}</span></div>
            <h3>{service.name}</h3><p>{service.description}</p>
            {detailed && <div className="card-detail"><Server size={14} />
              {query.isError ? 'Health endpoint could not be reached' : 'Spring Boot Actuator health'}</div>}
          </article>
        })}
      </div>
      <p className="refresh-note"><Activity size={14} /> Health checks refresh every 15 seconds.</p>
    </section>
  </>
}

const shortcuts = [
  { to: '/orders', title: 'Orders', description: 'Inspect order status and details.', icon: ClipboardList },
  { to: '/inventory', title: 'Inventory', description: 'Explore stock and reservations.', icon: Boxes },
  { to: '/sagas', title: 'Saga monitor', description: 'Follow distributed order workflows.', icon: Workflow },
]

export function OverviewPage() {
  const orders = useQuery({ queryKey: ['orders', 'summary'], queryFn: ({ signal }) => orderCounts(signal), refetchInterval: 15000 })
  const inventory = useQuery({ queryKey: ['inventory', 'summary'], queryFn: ({ signal }) => inventoryCounts(signal), refetchInterval: 15000 })
  const payments = useQuery({ queryKey: ['payments', 'summary'], queryFn: ({ signal }) => paymentCounts(signal), refetchInterval: 15000 })
  const sum = (counts: Record<string, number>) => Object.values(counts).reduce((a, b) => a + b, 0)
  const metrics = [
    { title: 'Orders', value: orders.data && sum(orders.data), error: orders.isError, loading: orders.isPending, retry: orders.refetch },
    { title: 'Available units', value: inventory.data?.availableUnits, error: inventory.isError, loading: inventory.isPending, retry: inventory.refetch },
    { title: 'Payment operations', value: payments.data && sum(payments.data), error: payments.isError, loading: payments.isPending, retry: payments.refetch },
  ]
  return <>
    <div className="page-heading"><div className="eyebrow">OPERATIONS / OVERVIEW</div>
      <h1>Operations overview</h1><p>Monitor service health and navigate your order processing workspace.</p></div>
    <HealthPanel />
    <section className="section-block" aria-labelledby="metrics-heading">
      <div className="section-heading"><div><div className="eyebrow">LIVE DATA</div><h2 id="metrics-heading">Processing totals</h2></div></div>
      <div className="service-grid">{metrics.map(metric => <article className="service-card metric-card" key={metric.title}>
        <h3>{metric.title}</h3>
        {metric.error ? <Button variant="outline" size="sm" onClick={() => void metric.retry()}>Retry</Button> :
          <strong>{metric.loading ? 'Loading…' : metric.value?.toLocaleString()}</strong>}
      </article>)}</div>
    </section>
    <section className="section-block" aria-labelledby="workspace-heading">
      <div className="section-heading"><div><div className="eyebrow">NAVIGATION</div>
        <h2 id="workspace-heading">Explore workspace</h2></div></div>
      <div className="shortcut-grid">{shortcuts.map(({ to, title, description, icon: Icon }) =>
        <Link className="shortcut-card" key={to} to={to}><span className="shortcut-icon"><Icon size={20} /></span>
          <span className="shortcut-copy"><strong>{title}</strong><small>{description}</small></span>
          <ArrowRight className="shortcut-arrow" size={18} /></Link>)}</div>
    </section>
  </>
}

export function HealthPage() {
  return <><div className="page-heading"><div className="eyebrow">OPERATIONS / HEALTH</div>
    <h1>Service health</h1><p>Live readiness information from the local services.</p></div>
    <HealthPanel detailed /></>
}
