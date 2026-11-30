// k6 load test for POST /api/v1/transfers. Run via Docker (no local install needed):
//   docker run --rm -i --network host -e TOKEN=... -e FROM=1 -e TO=2 grafana/k6 run - < perf/transfer.js
// After the run, check money conservation:
//   curl -H "X-Internal-Token: $INTERNAL_TOKEN" http://localhost:8081/internal/v1/ledger/integrity
// No results are recorded in this repository yet.
import http from 'k6/http';
import { check } from 'k6';

export const options = {
  scenarios: {
    transfers: { executor: 'constant-vus', vus: Number(__ENV.VUS || 20), duration: __ENV.DURATION || '60s' },
  },
  thresholds: { http_req_failed: ['rate<0.01'] },
  summaryTrendStats: ['avg', 'p(95)', 'p(99)', 'max'],
};

const base = __ENV.TRANSFER_URL || 'http://localhost:8082';

export default function () {
  const body = JSON.stringify({
    fromAccountId: Number(__ENV.FROM),
    toAccountId: Number(__ENV.TO),
    amount: 0.01,
    requestId: `k6-${__VU}-${__ITER}-${Date.now()}`,
  });
  const res = http.post(`${base}/api/v1/transfers`, body, {
    headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${__ENV.TOKEN}` },
  });
  check(res, { accepted: (r) => r.status === 202 });
}
