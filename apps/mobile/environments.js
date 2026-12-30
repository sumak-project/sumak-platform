// Per-environment settings of the Android builds, selected by APP_ENV. No secrets belong here.
const ENVIRONMENTS = {
  dev: {
    name: 'SUMAK DEV',
    androidPackage: 'ec.edu.uce.sumak.dev',
    apiBaseUrls: ['https://sumak-dev-1117037935.us-east-1.elb.amazonaws.com'],
    realm: 'sumak-dev',
    // DEV serves a self-signed certificate: trusted for this host only, in this variant only.
    selfSignedCaVariable: 'SUMAK_DEV_CA',
  },
  qa: {
    name: 'SUMAK QA',
    androidPackage: 'ec.edu.uce.sumak.qa',
    // DNS name first; the optional fallback (SUMAK_QA_FALLBACK_URL) is used only while the name is unreachable.
    apiBaseUrls: [process.env.SUMAK_QA_API_URL?.trim() || 'https://qa.100-29-99-200.sslip.io', process.env.SUMAK_QA_FALLBACK_URL],
    realm: 'sumak-qa',
    // QA may serve a self-signed certificate: trusted for the primary host only, and only when SUMAK_QA_CA is set.
    selfSignedCaVariable: 'SUMAK_QA_CA',
    selfSignedCaOptional: true,
  },
  prod: {
    name: 'SUMAK',
    androidPackage: 'ec.edu.uce.sumak',
    // Override with SUMAK_PROD_API_URL once the real name is known.
    apiBaseUrls: [
      process.env.SUMAK_PROD_API_URL || 'https://alomotolenninprod1.distribuidauce.org',
      process.env.SUMAK_PROD_FALLBACK_URL,
    ],
    realm: 'sumak-prod',
  },
};

const URL_PATTERN = /^https:\/\/[a-z0-9.-]+(:\d+)?$/i;

/** Linear-time removal of trailing slashes. */
function trimTrailingSlashes(value) {
  let end = value.length;
  while (end > 0 && value[end - 1] === '/') end -= 1;
  return value.slice(0, end);
}

/** Ordered, cleaned, de-duplicated base URLs: the DNS name first, then the fallback. */
function cleanUrls(appEnv, urls) {
  const cleaned = [];
  for (const raw of urls) {
    const url = trimTrailingSlashes((raw || '').trim());
    if (!url) continue;
    if (!URL_PATTERN.test(url)) throw new Error(`The ${appEnv} API URL must be https://host[:port]`);
    if (!cleaned.includes(url)) cleaned.push(url);
  }
  return cleaned;
}

function environment(appEnv) {
  if (!Object.prototype.hasOwnProperty.call(ENVIRONMENTS, appEnv)) {
    throw new Error(`APP_ENV must be one of ${Object.keys(ENVIRONMENTS).join(', ')}`);
  }
  const selected = ENVIRONMENTS[appEnv];
  return { ...selected, apiBaseUrls: cleanUrls(appEnv, selected.apiBaseUrls) };
}

module.exports = { environment, cleanUrls };
