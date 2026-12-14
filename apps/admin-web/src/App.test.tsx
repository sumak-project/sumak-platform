import { act, cleanup, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthFailure } from './auth';
import { SignInFailure } from './session';
import { fakeToken, mockMatchMedia } from './test/helpers';

const auth = vi.hoisted(() => ({
  beginLogin: vi.fn(), completeLogin: vi.fn(), refreshTokens: vi.fn(), takeCallback: vi.fn(),
  hasStoredSession: vi.fn(), logout: vi.fn(), clearStored: vi.fn(), recentRedirectAttempt: vi.fn(),
}));
const session = vi.hoisted(() => ({ loadIdentity: vi.fn() }));
vi.mock('./auth', async (original) => ({ ...(await original<typeof import('./auth')>()), ...auth }));
vi.mock('./session', async (original) => ({ ...(await original<typeof import('./session')>()), ...session }));
vi.mock('./push', () => ({ revokePush: vi.fn(async () => undefined) }));
vi.mock('./runtimeConfig', () => ({
  resolveConfig: async () => ({ firebase: null, realm: 'r', clientId: 'c', authUrl: 'https://id.invalid' }),
}));
vi.mock('./Shell', () => ({
  Shell: (props: { username: string; onLogout: () => void }) => (
    <button onClick={props.onLogout}>signed in as {props.username}</button>
  ),
}));

const tokens = (lifetime = 3_600_000) => ({
  accessToken: fakeToken({ preferred_username: 'demo' }), expiresAt: Date.now() + lifetime,
});

/* boot() memoises per module instance, so every test imports a fresh App. */
async function mount() {
  vi.resetModules();
  const { App } = await import('./App');
  const { PreferencesProvider } = await import('./preferences/PreferencesContext');
  await act(async () => {
    render(<PreferencesProvider><App /></PreferencesProvider>);
  });
}

beforeEach(() => {
  mockMatchMedia(false);
  vi.clearAllMocks();
  auth.takeCallback.mockReturnValue(null);
  auth.hasStoredSession.mockReturnValue(false);
  auth.recentRedirectAttempt.mockReturnValue(false);
  auth.beginLogin.mockResolvedValue(undefined);
  session.loadIdentity.mockResolvedValue({ accountRef: 'a', roles: [] });
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
});

describe('App session boot', () => {
  it('goes straight to the identity provider without a session', async () => {
    await mount();
    expect(auth.beginLogin).toHaveBeenCalledTimes(1);
    expect(screen.queryByRole('button', { name: 'Ingresar' })).toBeNull();
  });

  it('signs in from the callback and logs out', async () => {
    auth.takeCallback.mockReturnValue({ code: 'c', state: 's' });
    auth.completeLogin.mockResolvedValue(tokens());
    await mount();
    await userEvent.click(await screen.findByRole('button', { name: 'signed in as demo' }));
    expect(auth.completeLogin).toHaveBeenCalledWith(expect.anything(), 'c', 's');
    expect(auth.logout).toHaveBeenCalled();
    expect(auth.beginLogin).not.toHaveBeenCalled();
  });

  it.each([
    [() => auth.takeCallback.mockReturnValue({ error: true, cancelled: true })],
    [() => auth.takeCallback.mockReturnValue({ error: true, cancelled: false })],
    [() => auth.recentRedirectAttempt.mockReturnValue(true)],
    [() => {
      auth.hasStoredSession.mockReturnValue(true);
      auth.refreshTokens.mockRejectedValue(new AuthFailure('error_network'));
    }],
    [() => {
      auth.hasStoredSession.mockReturnValue(true);
      auth.refreshTokens.mockRejectedValue(new Error('boom'));
    }],
    [() => {
      auth.hasStoredSession.mockReturnValue(true);
      auth.refreshTokens.mockResolvedValue(tokens());
      session.loadIdentity.mockRejectedValue(new SignInFailure('error_forbidden'));
    }],
  ])('shows an alert and waits for a manual retry (case %#)', async (arrange) => {
    arrange();
    await mount();
    expect((await screen.findByRole('alert')).textContent).not.toBe('');
    expect(auth.beginLogin).not.toHaveBeenCalled();
    auth.beginLogin.mockRejectedValue(new Error('no crypto'));
    await userEvent.click(screen.getByRole('button', { name: 'Ingresar' }));
    expect(auth.beginLogin).toHaveBeenCalledTimes(1);
  });

  it('shows an alert when the redirect itself fails', async () => {
    auth.beginLogin.mockRejectedValue(new Error('no crypto'));
    await mount();
    expect(await screen.findByRole('alert')).toBeInTheDocument();
  });

  it.each([
    ['renews', () => auth.refreshTokens.mockResolvedValue(tokens()), 1],
    ['drops an ended', () => auth.refreshTokens.mockResolvedValue(null), 0],
    ['drops a failing', () => auth.refreshTokens.mockRejectedValue(new Error('down')), 0],
  ])('%s session before the token expires', async (_name, arrange, signedIn) => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    auth.takeCallback.mockReturnValue({ code: 'c', state: 's' });
    auth.completeLogin.mockResolvedValue(tokens(31_000));
    arrange();
    await mount();
    await act(async () => { await vi.advanceTimersByTimeAsync(6000); });
    expect(auth.refreshTokens).toHaveBeenCalled();
    expect(screen.queryAllByRole('button', { name: /signed in/ })).toHaveLength(signedIn);
    vi.useRealTimers();
  });
});
