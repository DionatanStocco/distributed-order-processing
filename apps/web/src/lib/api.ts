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

export class ApiError extends Error {
  constructor(public status: number) {
    super(status === 409 ? 'This request key was already used with different order details.' :
      status === 404 ? 'The requested record was not found.' : `Request failed (${status}).`)
  }
}

async function getJson<T>(path: string, signal?: AbortSignal, init?: RequestInit): Promise<T> {
  const response = await fetch(path, { ...init, signal, headers: { Accept: 'application/json', ...init?.headers } })
  if (!response.ok) throw new ApiError(response.status)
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

export type Page<T> = { items: T[]; page: number; size: number; total: number }
export type OrderSummary = Omit<Order, 'items'>
export type CreateOrder = { currency: string; items: { sku: string; quantity: number; unitPrice: number }[] }
export type Stock = { sku: string; available: number }
export type Reservation = { orderId: string; status: string; updatedAt: string }
export type Payment = {
  operationId: string; orderId: string; amount: number; currency: string
  status: 'APPROVED' | 'DECLINED' | 'RETRY_PENDING'; attempts: number; updatedAt: string
}
export type InventorySummary = { skuCount: number; availableUnits: number; reservationCount: number }
export type StatusCounts = Record<string, number>
const paging = (page: number, size: number) => `?page=${page}&size=${size}`

export const listOrders = (page: number, size: number, signal?: AbortSignal) =>
  getJson<Page<OrderSummary>>(`/api/orders${paging(page, size)}`, signal)
export type DemoScenario = 'DECLINE' | 'TRANSIENT_ONCE'
export const createOrder = (body: CreateOrder, key: string, scenario?: DemoScenario) =>
  getJson<Order>('/api/orders', undefined, {
    method: 'POST', headers: { 'Content-Type': 'application/json', 'Idempotency-Key': key,
      ...(scenario ? { 'X-Demo-Payment-Scenario': scenario } : {}) },
    body: JSON.stringify(body),
  })
export const demoCapabilities = (signal?: AbortSignal) =>
  getJson<{ paymentScenarios: DemoScenario[] }>('/api/orders/capabilities', signal)
export type SagaTransition = { sequence: string; from: OrderStatus; to: OrderStatus; occurredAt: string }
export type SagaSnapshot = { orderId: string; status: OrderStatus; createdAt: string; transitions: SagaTransition[] }
export const getSaga = (id: string, signal?: AbortSignal) =>
  getJson<SagaSnapshot>(`/api/orders/${encodeURIComponent(id)}/saga`, signal)
export const listStock = (page: number, size: number, signal?: AbortSignal) =>
  getJson<Page<Stock>>(`/api/inventory/stock${paging(page, size)}`, signal)
export const listReservations = (page: number, size: number, signal?: AbortSignal) =>
  getJson<Page<Reservation>>(`/api/inventory/reservations${paging(page, size)}`, signal)
export const listPayments = (page: number, size: number, signal?: AbortSignal) =>
  getJson<Page<Payment>>(`/api/payments${paging(page, size)}`, signal)
export const orderCounts = (signal?: AbortSignal) => getJson<StatusCounts>('/api/orders/summary', signal)
export const inventoryCounts = (signal?: AbortSignal) => getJson<InventorySummary>('/api/inventory/summary', signal)
export const paymentCounts = (signal?: AbortSignal) => getJson<StatusCounts>('/api/payments/summary', signal)
export const pageSize = 20
