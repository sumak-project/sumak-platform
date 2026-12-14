'use strict';
const { app, BrowserWindow, Menu, session, shell } = require('electron');
const { existsSync, readFileSync } = require('node:fs');
const { join } = require('node:path');
const { createLogger } = require('./logger');
const policy = require('./policy');

function bakedEnvironment() {
  try {
    const file = join(process.resourcesPath || '', 'environment.json');
    return existsSync(file) ? JSON.parse(readFileSync(file, 'utf8')).environment : undefined;
  } catch {
    return undefined;
  }
}

const environment = policy.resolveEnvironment(
  policy.pickEnvironmentId({ envVar: process.env.SUMAK_ENV, argv: process.argv, packaged: bakedEnvironment() }),
  { prodUrl: process.env.SUMAK_PROD_URL, fallbackUrl: process.env.SUMAK_FALLBACK_URL },
);
const log = createLogger({
  service: 'admin-desktop',
  version: app.getVersion(),
  environment: environment.id,
  debug: process.env.SUMAK_LOG_DEBUG === '1',
});

// Only the public DEV certificate is read, never a key; it is compared byte for byte.
function trustedDevCertificate() {
  const path = process.env.SUMAK_DEV_CA;
  try {
    return path ? readFileSync(path, 'utf8') : '';
  } catch {
    log.warn('DEV certificate file could not be read', { operation: 'tls.trust', error_code: 'dev_ca_unreadable' });
    return '';
  }
}

function createWindow() {
  const window = new BrowserWindow({
    width: 1280,
    height: 820,
    minWidth: 900,
    minHeight: 600,
    title: environment.name,
    autoHideMenuBar: true,
    webPreferences: { contextIsolation: true, nodeIntegration: false, sandbox: true, webSecurity: true },
  });
  const contents = window.webContents;

  contents.setWindowOpenHandler(({ url }) => {
    if (policy.isExternalOpenable(url)) {
      log.info('External link opened in the system browser', { operation: 'link.external' });
      void shell.openExternal(url);
    } else {
      log.warn('Window open blocked', { operation: 'link.blocked', error_code: 'scheme_not_allowed' });
    }
    return { action: 'deny' };
  });

  contents.on('will-navigate', (event, url) => {
    if (policy.isAllowedNavigation(url, environment)) return;
    event.preventDefault();
    if (policy.isExternalOpenable(url)) void shell.openExternal(url);
    log.warn('Navigation outside the environment blocked', { operation: 'navigate.blocked', error_code: 'origin_not_allowed' });
  });

  contents.on('did-fail-load', (_event, code, _description, failedUrl, isMainFrame) => {
    if (!isMainFrame) return;
    // The DNS name is always tried first; the fallback only when the server cannot be reached.
    const next = policy.isNetworkLoadError(code) && /^https:/.test(failedUrl) ? policy.nextUrl(environment, failedUrl) : null;
    if (next) {
      log.warn('Environment unreachable, trying the fallback address', { operation: 'load.failover', error_code: String(code) });
      void contents.loadURL(`${next}/`);
      return;
    }
    log.error('Environment failed to load', { operation: 'load', error_code: String(code) });
    void contents.loadURL(
      `data:text/html;charset=utf-8,${encodeURIComponent(
        policy.unavailablePage(environment, 'No se pudo conectar con el servidor. Compruebe la red e intente nuevamente (Ctrl+R).'),
      )}`,
    );
  });

  if (!environment.url) {
    log.warn('Environment has no URL', { operation: 'load', error_code: 'environment_unavailable' });
    void contents.loadURL(
      `data:text/html;charset=utf-8,${encodeURIComponent(
        policy.unavailablePage(environment, 'Este ambiente todavía no está disponible.'),
      )}`,
    );
  } else {
    log.info('Loading environment', { operation: 'load' });
    void contents.loadURL(`${environment.url}/`);
  }
}

if (!app.requestSingleInstanceLock()) {
  app.quit();
} else {
  app.on('second-instance', () => {
    const [window] = BrowserWindow.getAllWindows();
    if (window) {
      if (window.isMinimized()) window.restore();
      window.focus();
    }
  });

  app.whenReady().then(() => {
    Menu.setApplicationMenu(null);
    // The shell needs no device permission (notifications, camera, location...): deny all.
    session.defaultSession.setPermissionRequestHandler((_wc, permission, callback) => {
      log.debug('Permission denied', { operation: 'permission', permission });
      callback(false);
    });
    const trustedPem = trustedDevCertificate();
    session.defaultSession.setCertificateVerifyProc((request, callback) => {
      // -3 keeps Chromium's own verdict: everything but the pinned DEV certificate is verified as usual.
      if (request.verificationResult === 'OK') return callback(-3);
      const trusted = policy.isTrustedSelfSigned({
        hostname: request.hostname,
        certificatePem: request.certificate.data,
        environment,
        trustedPem,
      });
      if (!trusted) log.warn('Certificate not trusted', { operation: 'tls.verify', error_code: 'certificate_untrusted' });
      callback(trusted ? 0 : -3);
    });
    createWindow();
    log.info('Desktop shell started', { operation: 'startup' });
    app.on('activate', () => BrowserWindow.getAllWindows().length === 0 && createWindow());
  }).catch((error) => {
    // A half started shell has no window to show: log the cause and leave with a failure code.
    log.error('Desktop shell failed to start', { operation: 'startup', error_code: 'startup_failed', reason: error.name });
    app.exit(1);
  });

  app.on('window-all-closed', () => {
    log.info('All windows closed', { operation: 'shutdown' });
    if (process.platform !== 'darwin') app.quit();
  });
}
