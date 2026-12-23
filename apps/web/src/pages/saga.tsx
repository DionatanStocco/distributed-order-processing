import { useState, type FormEvent } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { Button } from '../components/ui/button'
import { ErrorState, LoadingState } from '../components/ui/states'
import { useSaga } from '../hooks/use-saga'

const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
const label = (value: string) => value.replaceAll('_', ' ')

export function SagaLookupPage() {
  const [id, setId] = useState('')
  const [error, setError] = useState(false)
  const navigate = useNavigate()
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!uuid.test(id.trim())) { setError(true); return }
    navigate(`/sagas/${id.trim().toLowerCase()}`)
  }
  return <><div className="page-heading"><div className="eyebrow">WORKSPACE / SAGA</div>
    <h1>Saga monitor</h1><p>Inspect the persisted transition history for an order.</p></div>
    <section className="surface"><form className="lookup-form" onSubmit={submit}>
      <label htmlFor="saga-id">Order ID</label><div className="input-row">
        <input id="saga-id" value={id} onChange={e => { setId(e.target.value); setError(false) }}
          placeholder="xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx" aria-invalid={error}
          aria-describedby={error ? 'saga-id-error' : undefined} />
        <Button type="submit">Open timeline</Button></div>
      {error && <p id="saga-id-error" className="field-error" role="alert">Enter a valid order UUID.</p>}
    </form></section>
    <p><Link className="record-link" to="/orders">Browse orders</Link></p>
  </>
}

export function SagaPage() {
  const { orderId = '' } = useParams()
  const valid = uuid.test(orderId)
  const query = useSaga(orderId.toLowerCase(), valid)
  return <><Button asChild variant="ghost" size="sm"><Link to="/sagas">Saga monitor</Link></Button>
    <div className="page-heading"><div className="eyebrow">WORKSPACE / SAGA</div>
      <h1>Order timeline</h1><p className="mono">{orderId}</p></div>
    <section className="surface">
      {!valid ? <ErrorState message="The order identifier is invalid." /> :
        query.isPending ? <LoadingState /> :
          query.isError ? <ErrorState message={query.error.message} retry={() => void query.refetch()} /> :
            <>
              <div className="section-heading"><div><h2 className="panel-title">{label(query.data.status)}</h2>
                <p className="panel-description" role="status">Updates · {query.connection}</p>
                {query.connection === 'paused' && <Button variant="outline" size="sm" onClick={query.resume}>Resume updates</Button>}</div>
                <Link className="record-link" to={`/orders/${orderId}`}>Order details</Link></div>
              <ol className="timeline" aria-label="Persisted saga history">
                <li><strong>Order created</strong><time dateTime={query.data.createdAt}>
                  {new Date(query.data.createdAt).toLocaleString()}</time></li>
                {query.data.transitions.map(t => <li key={t.sequence}>
                  <strong>{label(t.from)} → {label(t.to)}</strong>
                  {t.to === 'COMPENSATING' && <span>Inventory release requested</span>}
                  {t.to === 'CANCELLED' && <span>Compensation completed</span>}
                  <time dateTime={t.occurredAt}>{new Date(t.occurredAt).toLocaleString()}</time>
                </li>)}
              </ol>
            </>}
    </section>
  </>
}
