import http from 'k6/http';
import { check, sleep } from 'k6';
import execution from 'k6/execution';
import { Counter, Trend } from 'k6/metrics';

const baseUrl = __ENV.BASE_URL || 'http://localhost:8080';
const mode = __ENV.MODE || 'completion';
const runId = __ENV.RUN_ID;
if (!runId || !/^[A-Za-z0-9_-]{1,70}$/.test(runId)) throw new Error('Provide a valid RUN_ID');
if (!['submission', 'completion', 'replay'].includes(mode)) throw new Error('Invalid MODE');
const completion = new Trend('order_completion_ms', true);
const failures = new Counter('order_failures');
const completed = new Counter('orders_completed');
const pollErrors = new Counter('status_poll_errors');
const invalidTimings = new Counter('invalid_timing_samples');

export const options = {
  setupTimeout: '200s',
  scenarios: {
    orders: {
      executor: 'shared-iterations',
      vus: Number(__ENV.VUS || 10),
      iterations: Number(__ENV.ORDERS || 100),
      maxDuration: __ENV.MAX_DURATION || '10m',
    },
  },
  summaryTrendStats: ['avg', 'min', 'med', 'p(95)', 'p(99)', 'max'],
  thresholds: {
    order_failures: ['count==0'], invalid_timing_samples: ['count==0'], checks: ['rate==1'],
    'http_req_duration{name:submit}': ['max>=0'],
    'http_req_failed{name:submit}': ['rate==0'],
  },
};

const body = JSON.stringify({ currency: 'BRL', items: [{ sku: 'PERF_BOOK', quantity: 1, unitPrice: 19.90 }] });
const demoScenario = __ENV.DEMO_SCENARIO || '';
if (!['', 'TRANSIENT_ONCE'].includes(demoScenario)) throw new Error('Invalid DEMO_SCENARIO');
const headers = (key) => ({
  'Content-Type': 'application/json', 'Idempotency-Key': key,
  ...(demoScenario ? { 'X-Demo-Payment-Scenario': demoScenario } : {}),
});

export function setup() {
  const deadline = Date.now() + 180000;
  while (Date.now() < deadline) {
    const health = http.get(`${baseUrl}/actuator/health`, {
      tags: { name: 'readiness' }, timeout: '3s', responseCallback: http.expectedStatuses(0, 200),
    });
    if (health.status === 200) {
      try { if (health.json('status') === 'UP') return; } catch (_) { /* Retry invalid response. */ }
    }
    sleep(2);
  }
  throw new Error('Order service did not become ready');
}

export default function () {
  invalidTimings.add(0);
  const key = `${runId}-${execution.scenario.iterationInTest}`;
  const start = execution.instance.currentTestRunDuration;
  const response = http.post(`${baseUrl}/orders`, body, { headers: headers(key), tags: { name: 'submit' } });
  let id;
  try { id = response.json('id'); } catch (_) { /* Invalid response is counted below. */ }
  if (!check(response, { 'submission accepted': (r) => r.status === 202 && !!id })) {
    failures.add(1);
    return;
  }
  if (mode === 'replay') {
    const retry = http.post(`${baseUrl}/orders`, body, { headers: headers(key), tags: { name: 'replay' } });
    let sameId = false;
    try { sameId = retry.json('id') === id; } catch (_) { /* Invalid response is counted below. */ }
    if (!check(retry, { 'replay returns original order': (r) => r.status === 202 && sameId })) {
      failures.add(1);
      return;
    }
  }
  if (mode === 'submission') return;
  const deadline = start + Number(__ENV.TIMEOUT_MS || 120000);
  while (execution.instance.currentTestRunDuration < deadline) {
    const current = http.get(`${baseUrl}/orders/${id}`, { tags: { name: 'status' } });
    let status;
    try { status = current.json('status'); } catch (_) { /* Invalid response is counted below. */ }
    if (current.status !== 200 || !status) {
      pollErrors.add(1);
      sleep(0.5);
      continue;
    }
    if (['CONFIRMED', 'REJECTED', 'CANCELLED'].includes(status)) {
      const elapsed = execution.instance.currentTestRunDuration - start;
      if (elapsed < 0) invalidTimings.add(1);
      else completion.add(elapsed);
      completed.add(1);
      if (!check(status, { 'order confirmed': (s) => s === 'CONFIRMED' })) failures.add(1);
      return;
    }
    sleep(0.5);
  }
  failures.add(1);
}
