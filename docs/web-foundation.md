# Web workspace

## Local development

Use Node.js 22.13 or newer within the Node 22 release line. Start the backend with Docker Compose from the project root. The web proxy defaults to order-service host port 18080. Set `ORDER_HOST_PORT` to match the Compose port when it differs.

```powershell
$env:ORDER_HOST_PORT = '18080'
docker compose up -d --build
Set-Location apps/web
npm.cmd ci
npm.cmd run dev
```

Open the URL printed by Vite. Run `npm.cmd run lint`, `npm.cmd run typecheck` and `npm.cmd run build` from `apps/web` to validate the workspace. The lockfile pins the dependency tree. The frontend CI job runs these checks on pushes and pull requests.

## Contracts

| Browser endpoint | Owner | Response and errors | Pagination |
| --- | --- | --- | --- |
| `GET /api/health/orders` | Order service Actuator | JSON `{status}`, 200 or 503. Network and invalid responses show unavailable. | None |
| `GET /api/health/inventory` | Inventory service Actuator | Same health contract. | None |
| `GET /api/health/payments` | Payment service Actuator | Same health contract. | None |
| `GET /api/orders/{id}` | Order service | Order with `id`, `status`, `currency`, `total`, `items`, `createdAt`. Unknown orders return 404. | None |

Vite proxies these paths to the local services. Inventory and payment default to host ports 8083 and 8084. The order lookup accepts a UUID. List views, mutations, and persisted saga timelines are planned for later stages. The navigation includes explicit unavailable states until those contracts exist.

## Boundaries

React Router owns navigation. TanStack Query owns fetched server state and refreshes health every 15 seconds. Health query keys include the service identifier. Order keys include the order identifier. A future mutation should invalidate the corresponding order queries after success.

The UI uses Tailwind and locally owned shadcn/ui-style primitives. Recharts is available for future views backed by real aggregated data. The workspace binds the development server to loopback. The proxy is intended for local development and preview. Production requires a separately configured same-origin reverse proxy, authentication and authorization, and appropriate transport security.

Future live timelines should start with a persisted snapshot, use order-scoped SSE for updates, and recover with polling and a fresh snapshot after reconnecting. Browsers should never receive database, broker, or administrative credentials.
