import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import Module, { createRequire } from 'node:module';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

/* The shell is plain CommonJS: Electron is replaced at the module loader and main.js is required again per test. */
const require = createRequire(import.meta.url);
const MAIN = require.resolve('./main.js');
const realLoad = Module._load;
const flush = () => new Promise((resolve) => setImmediate(resolve));

function fakeElectron({ lock = true } = {}) {
  const appHandlers = {};
  const windows = [];
  class BrowserWindow {
    static getAllWindows = () => windows;
    constructor(options) {
      this.options = options;
      this.handlers = {};
      this.minimized = true;
      this.restore = vi.fn();
      this.focus = vi.fn();
      this.webContents = {
        setWindowOpenHandler: (handler) => { this.openHandler = handler; },
        on: (name, handler) => { this.handlers[name] = handler; },
        loadURL: vi.fn(async () => undefined),
      };
      windows.push(this);
    }
    isMinimized() { return this.minimized; }
  }
  const session = { defaultSession: {
    setPermissionRequestHandler: vi.fn(),
    setCertificateVerifyProc: vi.fn(),
  } };
  const app = {
    getVersion: () => '9.9.9',
    requestSingleInstanceLock: () => lock,
    quit: vi.fn(),
    on: (name, handler) => { appHandlers[name] = handler; },
    whenReady: () => Promise.resolve(),
  };
  const shell = { openExternal: vi.fn(async () => undefined) };
  return { app, BrowserWindow, Menu: { setApplicationMenu: vi.fn() }, session, shell, windows, appHandlers };
}

let lines;
let directory;

async function start(env = {}, options = {}) {
  for (const [name, value] of Object.entries({ SUMAK_ENV: 'qa', ...env })) vi.stubEnv(name, value);
  const electron = fakeElectron(options);
  Module._load = function load(request, ...rest) {
    return request === 'electron' ? electron : realLoad.call(this, request, ...rest);
  };
  delete require.cache[MAIN];
  require(MAIN);
  await flush();
  return { electron, window: electron.windows[0] };
}

const logged = () => lines.map((line) => JSON.parse(line));
const operations = () => logged().map((entry) => entry.operation);

beforeEach(() => {
  lines = [];
  directory = mkdtempSync(join(tmpdir(), 'sumak-shell-'));
  vi.spyOn(process.stderr, 'write').mockImplementation((line) => { lines.push(String(line)); return true; });
});

afterEach(() => {
  Module._load = realLoad;
  delete require.cache[MAIN];
  delete process.resourcesPath;
  rmSync(directory, { recursive: true, force: true });
  vi.unstubAllEnvs();
  vi.restoreAllMocks();
});

describe('desktop shell startup', () => {
  it('loads the environment in a sandboxed window without menu', async () => {
    const { electron, window } = await start();
    expect(window.options.webPreferences).toEqual({
      contextIsolation: true, nodeIntegration: false, sandbox: true, webSecurity: true,
    });
    expect(window.webContents.loadURL).toHaveBeenCalledWith('https://alomotolenninqa1.distribuidauce.org/');
    expect(electron.Menu.setApplicationMenu).toHaveBeenCalledWith(null);
    expect(logged().at(-1)).toMatchObject({ operation: 'startup', version: '9.9.9', environment: 'qa' });
  });

  it('uses the environment baked in at build time', async () => {
    writeFileSync(join(directory, 'environment.json'), JSON.stringify({ environment: 'prod' }));
    process.resourcesPath = directory;
    const { window } = await start({ SUMAK_ENV: '' });
    expect(window.options.title).toBe('SUMAK');
  });

  it('ignores an unreadable baked environment file', async () => {
    writeFileSync(join(directory, 'environment.json'), 'not json');
    process.resourcesPath = directory;
    const { window } = await start({ SUMAK_ENV: '' });
    expect(window.options.title).toBe('SUMAK QA');
  });

  it('quits when another instance holds the lock', async () => {
    const { electron } = await start({}, { lock: false });
    expect(electron.app.quit).toHaveBeenCalled();
    expect(electron.windows).toHaveLength(0);
  });

  it('focuses the running window, reopens on activate and quits when all close', async () => {
    const { electron, window } = await start();
    electron.appHandlers['second-instance']();
    expect(window.restore).toHaveBeenCalled();
    expect(window.focus).toHaveBeenCalled();
    electron.appHandlers.activate();
    expect(electron.windows).toHaveLength(1);
    electron.windows.length = 0;
    electron.appHandlers['second-instance']();
    electron.appHandlers.activate();
    expect(electron.windows).toHaveLength(1);
    electron.appHandlers['window-all-closed']();
    expect(electron.app.quit).toHaveBeenCalledTimes(process.platform === 'darwin' ? 0 : 1);
  });
});

describe('navigation rules', () => {
  it('opens only https links outside and denies every new window', async () => {
    const { electron, window } = await start();
    expect(window.openHandler({ url: 'https://docs.invalid/page' })).toEqual({ action: 'deny' });
    expect(window.openHandler({ url: 'file:///opt/sumak/notes' })).toEqual({ action: 'deny' });
    expect(electron.shell.openExternal.mock.calls).toEqual([['https://docs.invalid/page']]);
    expect(operations()).toContain('link.blocked');
  });

  it('keeps navigation inside the environment', async () => {
    const { electron, window } = await start();
    const inside = { preventDefault: vi.fn() };
    window.handlers['will-navigate'](inside, 'https://alomotolenninqa1.distribuidauce.org/users');
    expect(inside.preventDefault).not.toHaveBeenCalled();
    const outside = { preventDefault: vi.fn() };
    window.handlers['will-navigate'](outside, 'https://elsewhere.invalid/');
    window.handlers['will-navigate'](outside, 'mailto:team@elsewhere.invalid');
    expect(outside.preventDefault).toHaveBeenCalledTimes(2);
    expect(electron.shell.openExternal).toHaveBeenCalledTimes(1);
  });

  it('falls back on network errors and otherwise shows the unavailable page', async () => {
    const { window } = await start({ SUMAK_FALLBACK_URL: 'https://fallback.invalid' });
    const { loadURL } = window.webContents;
    const fail = window.handlers['did-fail-load'];
    loadURL.mockClear();
    fail({}, -105, '', 'https://alomotolenninqa1.distribuidauce.org/', false);
    expect(loadURL).not.toHaveBeenCalled();
    fail({}, -105, '', 'https://alomotolenninqa1.distribuidauce.org/', true);
    expect(loadURL).toHaveBeenLastCalledWith('https://fallback.invalid/');
    fail({}, -105, '', 'https://fallback.invalid/', true);
    expect(decodeURIComponent(loadURL.mock.lastCall[0])).toContain('No se pudo conectar');
    expect(logged().at(-1)).toMatchObject({ level: 'ERROR', error_code: '-105' });
  });

  it('shows that an environment without address is not available', async () => {
    const policy = require('./policy.js');
    const resolve = policy.resolveEnvironment;
    vi.spyOn(policy, 'resolveEnvironment').mockImplementation((...args) => ({ ...resolve(...args), url: '' }));
    const { window } = await start();
    expect(decodeURIComponent(window.webContents.loadURL.mock.lastCall[0])).toContain('no está disponible');
    expect(operations()).toContain('load');
  });
});

describe('device permissions and certificates', () => {
  const CERTIFICATE = '-----BEGIN CERTIFICATE-----\nQUJD\n-----END CERTIFICATE-----\n';

  function verify(electron, request) {
    const callback = vi.fn();
    electron.session.defaultSession.setCertificateVerifyProc.mock.calls[0][0](request, callback);
    return callback.mock.calls[0][0];
  }

  it('denies every permission request', async () => {
    const { electron } = await start({ SUMAK_LOG_DEBUG: '1' });
    const callback = vi.fn();
    electron.session.defaultSession.setPermissionRequestHandler.mock.calls[0][0]({}, 'geolocation', callback);
    expect(callback).toHaveBeenCalledWith(false);
    expect(logged().at(-1)).toMatchObject({ level: 'DEBUG', permission: 'geolocation' });
  });

  it('trusts only the pinned DEV certificate on the DEV host', async () => {
    const file = join(directory, 'dev.pem');
    writeFileSync(file, CERTIFICATE);
    const { electron } = await start({ SUMAK_ENV: 'dev', SUMAK_DEV_CA: file });
    const hostname = 'sumak-dev-1117037935.us-east-1.elb.amazonaws.com';
    const request = { verificationResult: 'net::ERR_CERT_AUTHORITY_INVALID', hostname, certificate: { data: CERTIFICATE } };
    expect(verify(electron, request)).toBe(0);
    expect(verify(electron, { ...request, hostname: 'other.invalid' })).toBe(-3);
    expect(verify(electron, { ...request, verificationResult: 'OK' })).toBe(-3);
    expect(operations().filter((name) => name === 'tls.verify')).toHaveLength(1);
  });

  it('reports an unreadable DEV certificate and trusts nothing extra', async () => {
    const { electron } = await start({ SUMAK_ENV: 'dev', SUMAK_DEV_CA: join(directory, 'absent.pem') });
    expect(operations()).toContain('tls.trust');
    const request = { verificationResult: 'bad', hostname: 'x.invalid', certificate: { data: CERTIFICATE } };
    expect(verify(electron, request)).toBe(-3);
  });
});
