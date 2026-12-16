import { act, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { FirebaseWebConfig } from '../../runtimeConfig';
import { mockMatchMedia } from '../../test/helpers';
import { renderWithPrefs } from '../../test/render';
import { PushControl } from './PushControl';

const push = vi.hoisted(() => ({
  state: vi.fn(), enable: vi.fn(), listener: undefined as undefined | ((m: object) => void),
}));
vi.mock('../../push', () => ({
  pushState: push.state,
  enablePush: push.enable,
  listenForeground: (listener: (m: object) => void) => {
    push.listener = listener;
    return () => undefined;
  },
}));

const firebase = { projectId: 'p' } as FirebaseWebConfig;
const mount = (config: FirebaseWebConfig | null = firebase) =>
  renderWithPrefs(<PushControl firebase={config} accessToken="access" />);

beforeEach(() => {
  mockMatchMedia(false);
  push.state.mockReset().mockReturnValue('available');
  push.enable.mockReset().mockResolvedValue('enabled');
  vi.stubGlobal('Notification', { permission: 'default' });
});

describe('PushControl', () => {
  it('asks only after a click and then shows the enabled chip', async () => {
    mount();
    expect(push.enable).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole('button'));
    expect(push.enable).toHaveBeenCalledWith(firebase, 'access');
    expect(screen.queryByRole('button')).toBeNull();
  });

  it('shows only the error code when enabling fails', async () => {
    push.enable.mockRejectedValue({ code: 'messaging/token-subscribe-failed', message: 'secret detail' });
    mount();
    await userEvent.click(screen.getByRole('button'));
    expect(screen.getByRole('alert')).toHaveTextContent('messaging/token-subscribe-failed');
    expect(screen.getByRole('alert')).not.toHaveTextContent('secret detail');
  });

  it('registers again without a click once permission was granted', async () => {
    vi.stubGlobal('Notification', { permission: 'granted' });
    await act(async () => { mount(); });
    expect(push.enable).toHaveBeenCalledTimes(1);
  });

  it('explains a blocked permission and renders nothing when disabled', () => {
    push.state.mockReturnValue('blocked');
    const blocked = mount();
    expect(blocked.container.textContent).not.toBe('');
    blocked.unmount();
    push.state.mockReturnValue('disabled');
    expect(mount(null).container.textContent).toBe('');
  });

  it('shows a foreground message for eight seconds', async () => {
    vi.useFakeTimers();
    mount();
    act(() => push.listener?.({ title: 'Aviso', body: 'Nueva regla' }));
    expect(screen.getByText('Nueva regla')).toBeInTheDocument();
    await act(async () => { await vi.advanceTimersByTimeAsync(8000); });
    expect(screen.queryByText('Nueva regla')).toBeNull();
    vi.useRealTimers();
  });
});
