import { useEffect, useState } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { getSaga, type SagaSnapshot, type SagaTransition } from '../lib/api'

const terminal = (status: string) => ['CONFIRMED', 'REJECTED', 'CANCELLED'].includes(status)
const keyFor = (id: string) => ['saga', id] as const
const sequence = (snapshot: SagaSnapshot) => BigInt(snapshot.transitions.at(-1)?.sequence ?? '0')

function reconcile(previous: SagaSnapshot | undefined, next: SagaSnapshot): SagaSnapshot {
  return previous && sequence(previous) > sequence(next) ? previous : next
}

export function useSaga(id: string, valid: boolean) {
  const client = useQueryClient()
  const [connection, setConnection] = useState<'connecting' | 'live' | 'polling' | 'complete' | 'paused'>('connecting')
  const [restart, setRestart] = useState(0)
  const query = useQuery({
    queryKey: keyFor(id), queryFn: ({ signal }) => getSaga(id, signal), enabled: valid,
    staleTime: Infinity, refetchOnWindowFocus: false,
  })
  const ready = query.isSuccess
  useEffect(() => {
    if (!valid || !ready) return
    let stopped = false
    let source: EventSource | undefined
    let timer: ReturnType<typeof setTimeout> | undefined
    let failures = 0
    const controller = new AbortController()
    const key = keyFor(id)
    function finish() {
      source?.close()
      if (timer) clearTimeout(timer)
      setConnection('complete')
    }
    function connect() {
      if (stopped) return
      if (terminal(client.getQueryData<SagaSnapshot>(key)?.status ?? '')) { finish(); return }
      setConnection('connecting')
      source = new EventSource(`/api/orders/${encodeURIComponent(id)}/saga/stream`)
      source.addEventListener('snapshot', event => {
        if (stopped) return
        const next = JSON.parse((event as MessageEvent<string>).data) as SagaSnapshot
        if (next.orderId !== id) return
        client.setQueryData<SagaSnapshot>(key, old => reconcile(old, next))
        failures = 0
        setConnection('live')
        if (terminal(next.status)) finish()
      })
      source.addEventListener('transition', event => {
        if (stopped) return
        const next = JSON.parse((event as MessageEvent<string>).data) as SagaTransition
        client.setQueryData<SagaSnapshot>(key, old => {
          if (!old || sequence(old) >= BigInt(next.sequence)) return old
          return { ...old, status: next.to, transitions: [...old.transitions, next] }
        })
        if (terminal(next.to)) finish()
      })
      source.onerror = () => {
        if (stopped) return
        source?.close()
        setConnection('polling')
        void poll()
      }
    }
    async function poll() {
      if (stopped) return
      try {
        const next = await getSaga(id, controller.signal)
        if (stopped) return
        client.setQueryData<SagaSnapshot>(key, old => reconcile(old, next))
        if (terminal(next.status)) { finish(); return }
      } catch { /* Keep the last snapshot while the service is unavailable. */ }
      if (stopped) return
      failures++
      if (failures >= 20) { setConnection('paused'); return }
      timer = setTimeout(failures % 3 === 0 ? connect : () => void poll(), Math.min(5000 * failures, 15000))
    }
    connect()
    return () => {
      stopped = true
      controller.abort()
      source?.close()
      if (timer) clearTimeout(timer)
    }
  }, [client, id, ready, valid, restart])
  return { ...query, connection, resume: () => setRestart(n => n + 1) }
}
