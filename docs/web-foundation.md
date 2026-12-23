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

If the Docker build cannot resolve Maven Central, build the JARs on the host and use the optional runtime-image override from the project root.

```powershell
$env:ORDER_HOST_PORT = '18080'
.\mvnw.cmd --batch-mode -DskipTests package
docker compose -f compose.yml -f compose.prebuilt.yml up -d --build
```

The host needs Java 21 or newer and Maven dependencies available locally or through its network. Docker still needs the `eclipse-temurin:21-jre` base image. Rebuild the JARs after Java changes. The default Compose build remains available for environments with Docker network access.

## Contracts

| Browser endpoint | Owner | Response and errors | Pagination |
| --- | --- | --- | --- |
| `GET /api/health/orders` | Order service Actuator | JSON `{status}`, 200 or 503. Network and invalid responses show unavailable. | None |
| `GET /api/health/inventory` | Inventory service Actuator | Same health contract. | None |
| `GET /api/health/payments` | Payment service Actuator | Same health contract. | None |
| `GET /api/orders/{id}` | Order service | Order details. Unknown orders return 404. | None |
| `GET /api/orders` | Order service | Order summaries, newest first. | `page`, `size` |
| `POST /api/orders` | Order service | 202 with order. Reuse `Idempotency-Key` for the same payload. A conflicting payload returns 409. | None |
| `GET /api/orders/summary` | Order service | Counts by status. | None |
| `GET /api/inventory/stock` | Inventory service | Stock by SKU. | `page`, `size` |
| `GET /api/inventory/reservations` | Inventory service | Reservations, most recently updated first. | `page`, `size` |
| `GET /api/inventory/summary` | Inventory service | SKU, available unit and reservation counts. | None |
| `GET /api/payments` | Payment service | Simulated operations, most recently updated first. | `page`, `size` |
| `GET /api/payments/summary` | Payment service | Counts by status. | None |

Vite proxies these paths to the local services. Inventory and payment default to host ports 8083 and 8084. The [OpenAPI contract](contracts/operations.openapi.yaml) describes the service endpoints. Pages start at zero, default to 20 items and accept sizes from 1 to 100. Offset pages can shift as records change.

The order form stores the pending request key and payload in the current browser tab's session storage. A retry reuses both. Starting a new request can create another order if the previous response was lost. Order details poll every three seconds until a terminal status is reached. The [Saga monitor](saga-monitor.md) uses persisted transitions and SSE with polling fallback.

## Boundaries

React Router owns navigation. TanStack Query owns fetched server state and refreshes health and dashboard totals every 15 seconds. Health query keys include the service identifier. Order keys include the order identifier. Successful creation invalidates order queries.

The UI uses Tailwind and locally owned shadcn/ui-style primitives. Recharts is available for future views backed by real aggregated data. The workspace binds the development server to loopback. The proxy is intended for local development and preview. Production requires a separately configured same-origin reverse proxy, authentication and authorization, and appropriate transport security.

Future live timelines should start with a persisted snapshot, use order-scoped SSE for updates, and recover with polling and a fresh snapshot after reconnecting. Browsers should never receive database, broker, or administrative credentials.
