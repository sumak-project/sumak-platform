'use strict';
/*
 * Pure decisions of the desktop shell (no Electron imports, unit-tested): which environment to load,
 * which navigations stay inside the window and which links leave to the system browser.
 * No secrets belong here.
 */

const ENVIRONMENTS = {
  dev: {
    name: 'SUMAK DEV',
    urls: ['https://sumak-dev-1117037935.us-east-1.elb.amazonaws.com'],
    // DEV serves a self-signed certificate: trusted for this host only, and only if it equals SUMAK_DEV_CA.
    selfSigned: true,
  },
  // The DNS name comes first; the optional fallback (SUMAK_FALLBACK_URL) is tried only while it is unreachable.
  qa: { name: 'SUMAK QA', urls: ['https://alomotolenninqa1.distribuidauce.org'] },
  // The QA name with qa replaced by prod; SUMAK_PROD_URL overrides it once the real name is known.
  prod: { name: 'SUMAK', urls: ['https://alomotolenninprod1.distribuidauce.org'] },
};

/** Extra origins an environment may navigate to (for example an external Keycloak host). */
const EXTRA_ORIGINS = { dev: [], qa: [], prod: [] };

const ORIGIN_PATTERN = /^https:\/\/[a-z0-9.-]+(:\d+)?$/i;

/** Linear-time removal of trailing slashes. */
function trimTrailingSlashes(value) {
  let end = value.length;
  while (end > 0 && value[end - 1] === '/') end -= 1;
  return value.slice(0, end);
}

/** Ordered, cleaned, de-duplicated https origins: the DNS name first, then the fallback. */
function cleanUrls(id, urls) {
  const cleaned = [];
  for (const raw of urls) {
    const url = trimTrailingSlashes(String(raw || '').trim());
    if (!url) continue;
    if (!ORIGIN_PATTERN.test(url)) throw new Error(`The ${id} URL must be https://host[:port]`);
    if (!cleaned.includes(url)) cleaned.push(url);
  }
  return cleaned;
}

function resolveEnvironment(id, overrides = {}) {
  if (!Object.prototype.hasOwnProperty.call(ENVIRONMENTS, id)) {
    throw new Error(`SUMAK_ENV must be one of ${Object.keys(ENVIRONMENTS).join(', ')}`);
  }
  const selected = ENVIRONMENTS[id];
  const primary = id === 'prod' && overrides.prodUrl ? [overrides.prodUrl] : selected.urls;
  const urls = cleanUrls(id, [...primary, overrides.fallbackUrl]);
  return {
    id,
    name: selected.name,
    urls,
    url: urls[0] || '',
    selfSigned: Boolean(selected.selfSigned),
    origins: [...urls, ...EXTRA_ORIGINS[id]].map((u) => new URL(u).origin),
  };
}

/** Chromium load errors that mean "could not reach the server" (DNS, refused, reset, offline, timeout). */
const NETWORK_LOAD_ERRORS = new Set([-7, -21, -100, -101, -102, -105, -106, -109, -118, -130]);
const isNetworkLoadError = (code) => NETWORK_LOAD_ERRORS.has(Number(code));

/** The address after `currentUrl`, or null when it was the last one: failover happens on network errors only. */
function nextUrl(environment, currentUrl) {
  const index = environment.urls.findIndex((u) => new URL(u).origin === new URL(currentUrl).origin);
  return index >= 0 && index + 1 < environment.urls.length ? environment.urls[index + 1] : null;
}

/** Which environment a run uses: explicit value, then the one baked in at build time, then QA. */
function pickEnvironmentId({ envVar, argv = [], packaged } = {}) {
  const arg = argv.find((a) => a.startsWith('--env='));
  return (envVar || (arg && arg.slice(6)) || packaged || 'qa').trim().toLowerCase();
}

/** The window may navigate only inside the environment's origins. */
function isAllowedNavigation(rawUrl, environment) {
  try {
    return environment.origins.includes(new URL(rawUrl).origin);
  } catch {
    return false;
  }
}

/** Anything else that is a plain https link opens in the system browser; every other scheme is dropped. */
function isExternalOpenable(rawUrl) {
  try {
    const url = new URL(rawUrl);
    return url.protocol === 'https:' && !url.username && !url.password;
  } catch {
    return false;
  }
}

function normalizePem(pem) {
  return String(pem).replace(/-----(BEGIN|END) CERTIFICATE-----/g, '').replace(/\s+/g, '');
}

/** A self-signed certificate is trusted only for the DEV host and only if it is the configured one. */
function isTrustedSelfSigned({ hostname, certificatePem, environment, trustedPem }) {
  if (!environment.selfSigned || !trustedPem) return false;
  if (!environment.urls.some((u) => new URL(u).hostname === hostname)) return false;
  return normalizePem(certificatePem) === normalizePem(trustedPem);
}

/** Page shown when the environment cannot be loaded; plain text, no remote content. */
function unavailablePage(environment, reason) {
  const esc = (s) => String(s).replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);
  return `<!doctype html><meta charset="utf-8"><title>${esc(environment.name)}</title>
<body style="font-family:system-ui;margin:3rem;max-width:34rem">
<h1>${esc(environment.name)}</h1><p>${esc(reason)}</p></body>`;
}

module.exports = {
  ENVIRONMENTS,
  resolveEnvironment,
  isNetworkLoadError,
  nextUrl,
  pickEnvironmentId,
  isAllowedNavigation,
  isExternalOpenable,
  isTrustedSelfSigned,
  unavailablePage,
};
