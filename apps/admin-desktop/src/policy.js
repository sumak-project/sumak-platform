'use strict';
/*
 * Pure decisions of the desktop shell (no Electron imports, unit-tested): which environment to load,
 * which navigations stay inside the window and which links leave to the system browser.
 * No secrets belong here.
 */

const ENVIRONMENTS = {
  dev: {
    name: 'SUMAK DEV',
    url: 'https://sumak-dev-1117037935.us-east-1.elb.amazonaws.com',
    // DEV serves a self-signed certificate: trusted for this host only, and only if it equals SUMAK_DEV_CA.
    selfSigned: true,
  },
  qa: { name: 'SUMAK QA', url: 'https://alomotolenninqa1.distribuidauce.org' },
  // No domain granted yet: SUMAK_PROD_URL supplies it when it exists; until then the shell says so.
  prod: { name: 'SUMAK', url: '' },
};

/** Extra origins an environment may navigate to (for example an external Keycloak host). */
const EXTRA_ORIGINS = { dev: [], qa: [], prod: [] };

const ORIGIN_PATTERN = /^https:\/\/[a-z0-9.-]+(:\d+)?$/i;

function resolveEnvironment(id, overrides = {}) {
  if (!Object.prototype.hasOwnProperty.call(ENVIRONMENTS, id)) {
    throw new Error(`SUMAK_ENV must be one of ${Object.keys(ENVIRONMENTS).join(', ')}`);
  }
  const selected = ENVIRONMENTS[id];
  const url = String((id === 'prod' && overrides.prodUrl) || selected.url).trim().replace(/\/+$/, '');
  if (url && !ORIGIN_PATTERN.test(url)) throw new Error(`The ${id} URL must be https://host[:port]`);
  return {
    id,
    name: selected.name,
    url,
    selfSigned: Boolean(selected.selfSigned),
    origins: [url, ...EXTRA_ORIGINS[id]].filter(Boolean).map((u) => new URL(u).origin),
  };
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
  if (hostname !== new URL(environment.url).hostname) return false;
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
  pickEnvironmentId,
  isAllowedNavigation,
  isExternalOpenable,
  isTrustedSelfSigned,
  unavailablePage,
};
