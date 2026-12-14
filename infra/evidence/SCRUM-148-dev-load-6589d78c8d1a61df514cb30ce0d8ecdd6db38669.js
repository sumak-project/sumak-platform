import http from 'k6/http';
import { check } from 'k6';
export const options = { vus: 5, duration: '30s' };
export default function () {
  const response = http.get("http://127.0.0.1:18081/health/ready");
  check(response, { 'synthetic health response': (r) => r.status === 200 });
}
