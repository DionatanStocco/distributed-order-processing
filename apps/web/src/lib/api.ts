export const services = [
  { id: 'orders', name: 'Order service', description: 'Order intake and saga orchestration' },
  { id: 'inventory', name: 'Inventory service', description: 'Stock and reservation management' },
  { id: 'payments', name: 'Payment service', description: 'Simulated payment processing' },
] as const

export type ServiceId = (typeof services)[number]['id']
export type HealthStatus = 'UP' | 'DOWN' | 'OUT_OF_SERVICE' | 'UNKNOWN'
export type Health = { status: HealthStatus }

export type OrderStatus =
  | 'PENDING' | 'INVENTORY_RESERVED' | 'PAYMENT_PENDING' | 'CONFIRMED'
  | 'REJECTED' | 'COMPENSATING' | 'CANCELLED'
export type Order = {
  id: string
  status: OrderStatus
  currency: string
  total: number
  items: { sku: string; quantity: number; unitPrice: number }[]
  createdAt: string
}

async function getJson<T>(path: string, signal?: AbortSignal): Promise<T> {
  const response = await fetch(path, { signal, headers: { Accept: 'application/json' } })
  if (!response.ok) throw new Error(`Request failed (${response.status})`)
  return response.json() as Promise<T>
}

export async function getHealth(id: ServiceId, signal?: AbortSignal): Promise<Health> {
  // Actuator returns 503 for an unhealthy service and still supplies a status body.
  const response = await fetch(`/api/health/${id}`, { signal, headers: { Accept: 'application/json' } })
  if (!response.ok && response.status !== 503) throw new Error(`Health request failed (${response.status})`)
  const body: unknown = await response.json()
  if (!body || typeof body !== 'object' || !('status' in body) ||
    !['UP', 'DOWN', 'OUT_OF_SERVICE', 'UNKNOWN'].includes(String(body.status))) {
    throw new Error('Invalid health response')
  }
  return { status: body.status as HealthStatus }
}

export const getOrder = (id: string, signal?: AbortSignal) =>
  getJson<Order>(`/api/orders/${encodeURIComponent(id)}`, signal)

export const healthKey = (id: ServiceId) => ['health', id] as const
export const orderKey = (id: string) => ['orders', id] as const
