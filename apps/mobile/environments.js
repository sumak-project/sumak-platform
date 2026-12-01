// Per-environment settings of the Android builds, selected by APP_ENV. No secrets belong here.
const ENVIRONMENTS = {
  dev: {
    name: 'SUMAK DEV',
    androidPackage: 'ec.edu.uce.sumak.dev',
    apiBaseUrl: 'https://sumak-dev-1117037935.us-east-1.elb.amazonaws.com',
    realm: 'sumak-dev',
    // DEV serves a self-signed certificate: trusted for this host only, in this variant only.
    selfSignedCaVariable: 'SUMAK_DEV_CA',
  },
  qa: {
    name: 'SUMAK QA',
    androidPackage: 'ec.edu.uce.sumak.qa',
    apiBaseUrl: 'https://alomotolenninqa1.distribuidauce.org',
    realm: 'sumak-qa',
  },
  prod: {
    name: 'SUMAK',
    androidPackage: 'ec.edu.uce.sumak',
    // No domain granted yet. While empty, the app reports the environment as unavailable.
    apiBaseUrl: process.env.SUMAK_PROD_API_URL || '',
    realm: 'sumak-prod',
  },
};

function environment(appEnv) {
  if (!Object.prototype.hasOwnProperty.call(ENVIRONMENTS, appEnv)) {
    throw new Error(`APP_ENV must be one of ${Object.keys(ENVIRONMENTS).join(', ')}`);
  }
  const selected = ENVIRONMENTS[appEnv];
  const apiBaseUrl = selected.apiBaseUrl.trim().replace(/\/+$/, '');
  if (apiBaseUrl && !/^https:\/\/[a-z0-9.-]+(:\d+)?$/i.test(apiBaseUrl)) {
    throw new Error(`The ${appEnv} API URL must be https://host[:port]`);
  }
  return { ...selected, apiBaseUrl };
}

module.exports = { environment };
