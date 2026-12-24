import type { FullConfig } from '@playwright/test'

export default async function waitForServices(config: FullConfig) {
  const base = config.projects[0].use.baseURL
  if (!base) throw new Error('E2E base URL is required')
  const timeout = Number(process.env.E2E_STARTUP_TIMEOUT_MS || 180_000)
  const deadline = Date.now() + timeout
  const paths = ['/healthz', '/api/health/orders', '/api/health/inventory', '/api/health/payments', '/api/orders/capabilities']
  let lastError = ''
  while (Date.now() < deadline) {
    try {
      for (const path of paths) {
        const response = await fetch(`${base}${path}`, { signal: AbortSignal.timeout(5000) })
        if (!response.ok) throw new Error(`${path} returned ${response.status}`)
        if (path.startsWith('/api/health/') && (await response.json()).status !== 'UP') {
          throw new Error(`${path} is not UP`)
        }
        if (path.endsWith('/capabilities') && !(await response.json()).paymentScenarios.includes('DECLINE')) {
          throw new Error('Enable compose.demo.yml for browser tests')
        }
      }
      return
    } catch (error) { lastError = String(error) }
    await new Promise(resolve => setTimeout(resolve, 2000))
  }
  throw new Error(`Services did not become ready: ${lastError}`)
}
