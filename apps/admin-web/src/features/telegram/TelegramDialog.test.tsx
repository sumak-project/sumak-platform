import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { fakeToken, mockMatchMedia } from '../../test/helpers';
import { renderWithPrefs } from '../../test/render';
import { TelegramDialog } from './TelegramDialog';

const link = vi.hoisted(() => ({ create: vi.fn() }));
vi.mock('../../session', async (original) => ({
  ...(await original<typeof import('../../session')>()),
  createTelegramLink: link.create,
}));

const token = fakeToken({ given_name: 'Maria Jose' });

function mount() {
  const onClose = vi.fn();
  const onLinked = vi.fn();
  renderWithPrefs(<TelegramDialog accessToken={token} onClose={onClose} onLinked={onLinked} />);
  return { onClose, onLinked };
}

describe('TelegramDialog', () => {
  let open: ReturnType<typeof vi.fn>;
  beforeEach(() => {
    mockMatchMedia(false);
    open = vi.fn();
    vi.stubGlobal('open', open);
    link.create.mockReset();
  });

  it('greets by first name and can be postponed', async () => {
    const user = userEvent.setup();
    const { onClose } = mount();
    expect(screen.getByText(/Hola, Maria\./)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Ahora no' }));
    expect(onClose).toHaveBeenCalled();
  });

  it('opens a t.me link with noopener and reports linked', async () => {
    const user = userEvent.setup();
    link.create.mockResolvedValue({ deepLink: 'https://t.me/sumak_bot?start=abc', expiresAt: 'x' });
    const { onLinked } = mount();
    await user.click(screen.getByRole('button', { name: 'Conectar con Telegram' }));
    await waitFor(() => expect(onLinked).toHaveBeenCalled());
    expect(open).toHaveBeenCalledWith('https://t.me/sumak_bot?start=abc', '_blank', 'noopener,noreferrer');
    expect(screen.getByText(/Abre Telegram/)).toBeInTheDocument();
    // once opened the dialog is no longer dismissible with Esc
    await user.keyboard('{Escape}');
    expect(screen.getByRole('dialog')).toBeInTheDocument();
  });

  it('opens a tg:// deep link', async () => {
    const user = userEvent.setup();
    link.create.mockResolvedValue({ deepLink: 'tg://resolve?domain=sumak_bot', expiresAt: 'x' });
    mount();
    await user.click(screen.getByRole('button', { name: 'Conectar con Telegram' }));
    await waitFor(() => expect(open).toHaveBeenCalledTimes(1));
  });

  it.each(['https://evil.example/t.me/', 'http://t.me/x', 'javascript:alert(1)', 'https://t.me.evil.com/x'])(
    'does not open a non-Telegram link: %s',
    async (deepLink) => {
      const user = userEvent.setup();
      link.create.mockResolvedValue({ deepLink, expiresAt: 'x' });
      const { onLinked } = mount();
      await user.click(screen.getByRole('button', { name: 'Conectar con Telegram' }));
      await waitFor(() => expect(onLinked).toHaveBeenCalled());
      expect(open).not.toHaveBeenCalled();
    },
  );

  it('shows an error and stays open when the link cannot be created', async () => {
    const user = userEvent.setup();
    link.create.mockRejectedValue(new Error('boom'));
    const { onLinked, onClose } = mount();
    await user.click(screen.getByRole('button', { name: 'Conectar con Telegram' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('No se pudo crear el enlace');
    expect(onLinked).not.toHaveBeenCalled();
    expect(open).not.toHaveBeenCalled();
    await user.keyboard('{Escape}');
    expect(onClose).toHaveBeenCalled();
  });
});
