# Web integration testing

The operations workspace runs as a static SPA behind Nginx in Compose. Nginx serves the application and proxies `/api/` requests to the order, inventory and payment services. The order proxy disables buffering for server-sent events. Browser requests remain on the same origin. Direct links fall back to `index.html` for client-side routing.

## Component checks

From `apps/web`, install Node 22 and run:

```powershell
npm.cmd ci
npm.cmd run lint
npm.cmd run typecheck
npm.cmd run test
npm.cmd run build
```

Vitest and Testing Library exercise form validation, safe retries, demo controls and keyboard interaction in a simulated DOM. These checks do not verify service integration.

## Browser checks

Use a dedicated Compose project with fresh synthetic data. From the project root in PowerShell:

```powershell
$env:WEB_HOST_PORT = '18300'
$env:E2E_BASE_URL = 'http://127.0.0.1:18300'
docker compose -p dop-local-e2e -f compose.yml -f compose.demo.yml -f compose.e2e.yml up -d --build web
Set-Location apps/web
npm.cmd ci
npx.cmd playwright install chromium
npm.cmd run test:e2e
Set-Location ../..
docker compose -p dop-local-e2e -f compose.yml -f compose.demo.yml -f compose.e2e.yml down --volumes --remove-orphans
```

The final command removes the dedicated test project and its synthetic data. Use a different project name if `dop-local-e2e` already contains data you need. Linux CI installs Chromium system dependencies with `npx playwright install --with-deps chromium`.

The tests wait for service health, submit real orders, verify duplicate request handling, check stock after approval and compensation, and reload persisted timelines. A browser route intentionally interrupts the stream or an API request to exercise recovery. Keyboard navigation and automated accessibility rules are checked on the Saga lookup page. Automated checks cover only part of accessibility testing.

The test project removes backend host port mappings and exposes the web proxy on `WEB_HOST_PORT`. It enables the demo profile and increases the outbox polling interval to make stream interruption observable. Run the suite serially because stock assertions share a dedicated database. Do not run other clients against this test stack.

For failures, inspect `apps/web/playwright-report`, `apps/web/test-results` and `docker compose -p dop-local-e2e -f compose.yml -f compose.demo.yml -f compose.e2e.yml logs`. CI uploads the report, traces and service logs for seven days. Artifacts may include synthetic request data.
