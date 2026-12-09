// Synthetic read workload through api-gateway -> bff-admin -> gRPC -> PostgreSQL.
// A runner-local smoke load; it says nothing about institutional capacity.
import http from 'k6/http';
import { check, fail, sleep } from 'k6';
import exec from 'k6/execution';

export const options = {
  vus: Number(__ENV.VUS),
  duration: __ENV.DURATION,
  // A GraphQL error is HTTP 200, so every check must hold.
  thresholds: { checks: ['rate==1.0'] },
};

const QUERIES = [
  ['myAdminIdentity', '{ myAdminIdentity { accountRef roles { role scope } version } }'],
  ['ageThresholds', '{ ageThresholds { registrationAge voteAge incidentAge ruleVersion } }'],
];

function graphql(token, query, variables) {
  return http.post(`${__ENV.TARGET}/graphql`, JSON.stringify({ query, variables }), {
    headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` },
  });
}

export function setup() {
  const response = http.post(`${__ENV.TARGET}/realms/sumak-dev/protocol/openid-connect/token`, {
    grant_type: 'password',
    client_id: 'sumak-dev-cli',
    username: 'demo-superadmin',
    password: __ENV.SUMAK_DEMO_PASSWORD_DEV,
  });
  if (response.status !== 200) {
    fail(`login failed with HTTP ${response.status}`);
  }
  const token = response.json('access_token');
  // A fresh stack has no thresholds; publish the synthetic first version.
  if (!graphql(token, QUERIES[1][1]).json('data.ageThresholds')) {
    graphql(
      token,
      'mutation($input: UpdateAgeThresholdsInput!) { updateAgeThresholds(input: $input) { version } }',
      {
        input: {
          registrationAge: 16,
          voteAge: 18,
          incidentAge: 14,
          expectedVersion: 0,
          effectiveFrom: new Date(Date.now() + 3000).toISOString(),
          commandId: '22222222-2222-4222-8222-222222222222',
        },
      },
    );
    sleep(4);
    if (!graphql(token, QUERIES[1][1]).json('data.ageThresholds')) {
      fail('synthetic age thresholds are not available');
    }
  }
  return { token };
}

export default function (data) {
  const [field, query] = QUERIES[exec.scenario.iterationInTest % QUERIES.length];
  const response = graphql(data.token, query);
  check(response, {
    'HTTP 200': (r) => r.status === 200,
    'GraphQL data without errors': (r) =>
      r.status === 200 && !r.json('errors') && Boolean(r.json(`data.${field}`)),
  });
  sleep(0.1);
}
