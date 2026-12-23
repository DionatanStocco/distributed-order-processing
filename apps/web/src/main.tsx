import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { BrowserRouter, Route, Routes } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { ErrorBoundary } from './components/error-boundary'
import { Workspace } from './components/workspace'
import { HealthPage, OverviewPage } from './pages/overview'
import { NotFoundPage, OrderPage, OrdersPage } from './pages/operations'
import { SagaLookupPage, SagaPage } from './pages/saga'
import { InventoryPage, PaymentsPage } from './pages/resources'
import './styles.css'

const client = new QueryClient({ defaultOptions: { queries: { staleTime: 10000, refetchOnWindowFocus: true } } })

createRoot(document.getElementById('root')!).render(
  <StrictMode><ErrorBoundary><QueryClientProvider client={client}><BrowserRouter>
    <Routes><Route element={<Workspace />}>
      <Route index element={<OverviewPage />} />
      <Route path="orders" element={<OrdersPage />} />
      <Route path="orders/:id" element={<OrderPage />} />
      <Route path="inventory" element={<InventoryPage />} />
      <Route path="payments" element={<PaymentsPage />} />
      <Route path="sagas" element={<SagaLookupPage />} />
      <Route path="sagas/:orderId" element={<SagaPage />} />
      <Route path="health" element={<HealthPage />} />
      <Route path="*" element={<NotFoundPage />} />
    </Route></Routes>
  </BrowserRouter></QueryClientProvider></ErrorBoundary></StrictMode>,
)
