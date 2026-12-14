// SUMAK DEV load/stress: real Identity and Config gRPC reads, synthetic demo user.
// SERVICE=identity|config, PROFILE=load|stress. Thresholds: repository harness
// defaults (scripts/ci/run_load_stress_gate.py: p95 2000 ms, error rate 0).
import grpc from 'k6/net/grpc';
import http from 'k6/http';
import { check, sleep } from 'k6';

const service = __ENV.SERVICE;
const target = service === 'identity' ? '127.0.0.1:19090' : '127.0.0.1:19091';
const calls = service === 'identity'
  ? [['sumak.auth.v1.IdentityService/MyAdminIdentity', {}],
     ['sumak.auth.v1.IdentityService/InstitutionalUsers', { first: 10 }]]
  : [['sumak.config.v1.ConfigService/AgeThresholds', {}],
     ['sumak.config.v1.ConfigService/Configuration', {}]];
const stress = __ENV.PROFILE === 'stress';

export const options = {
  scenarios: {
    main: stress
      ? { executor: 'ramping-vus', startVUs: 1, stages: [
          { duration: '20s', target: 10 }, { duration: '20s', target: 20 },
          { duration: '20s', target: 20 }, { duration: '10s', target: 0 }] }
      : { executor: 'constant-vus', vus: 5, duration: '60s' },
  },
  thresholds: { grpc_req_duration: ['p(95)<2000'], checks: ['rate==1'] },
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
};

const client = new grpc.Client();
client.load(['/protos'], 'identity/v1/identity_service.proto', 'config/v1/config_service.proto');

export function setup() {
  const reply = http.post('http://127.0.0.1:18082/realms/sumak-dev/protocol/openid-connect/token', {
    grant_type: 'password', client_id: 'sumak-dev-cli',
    username: 'demo-superadmin', password: __ENV.DEMO_PASSWORD,
  });
  check(reply, { 'token issued': (r) => r.status === 200 });
  return { token: reply.json('access_token') };
}

let connected = false;
export default function (data) {
  if (!connected) { client.connect(target, { plaintext: true }); connected = true; }
  const params = { metadata: { authorization: `Bearer ${data.token}` } };
  for (const [method, body] of calls) {
    const request = Object.assign({ context: { requestId: `load-${__VU}-${__ITER}` } }, body);
    const reply = client.invoke(method, request, params);
    check(reply, { [`${method} OK`]: (r) => r && r.status === grpc.StatusOK });
  }
  if (__ITER % 50 === 0) {
    const denied = client.invoke(calls[0][0], { context: { requestId: 'load-negative' } }, {});
    check(denied, { 'no token is UNAUTHENTICATED': (r) => r && r.status === grpc.StatusUnauthenticated });
  }
  sleep(0.1);
}
