import { useSearchParams } from 'react-router-dom'

export function usePage() {
  const [params, setParams] = useSearchParams()
  const raw = Number(params.get('page') ?? 0)
  const page = Number.isInteger(raw) && raw >= 0 && raw <= 1_000_000 ? raw : 0
  function setPage(next: number) {
    const updated = new URLSearchParams(params)
    updated.set('page', String(next))
    setParams(updated)
  }
  return { page, setPage }
}
