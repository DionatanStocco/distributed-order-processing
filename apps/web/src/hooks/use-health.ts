import { useQueries } from '@tanstack/react-query'
import { getHealth, healthKey, services } from '../lib/api'

export function useHealthQueries() {
  return useQueries({ queries: services.map(service => ({
    queryKey: healthKey(service.id),
    queryFn: ({ signal }: { signal: AbortSignal }) => getHealth(service.id, signal),
    refetchInterval: 15000,
    retry: 1,
  })) })
}
