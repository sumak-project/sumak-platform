import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { Shell } from './Shell';
import type { AdminIdentity } from './session';
import { fakeToken, mockGraphql, mockMatchMedia } from './test/helpers';
import { renderWithPrefs } from './test/render';

vi.mock('./push', () => ({
  pushState: () => 'disabled',
  listenForeground: () => () => undefined,
  enablePush: vi.fn(),
  disablePush: vi.fn(),
}));

const token = fakeToken({ preferred_username: 'jperez', given_name: 'Juan' });
const superAdmin: AdminIdentity = {
  accountRef: 'acc-0001',
  roles: [{ role: 'SUPER_ADMINISTRATOR', scope: 'GLOBAL' }],
  effectiveActions: ['identity.users.read'],
  scopes: ['GLOBAL'],
  version: 4,
};

function mount(identity: AdminIdentity, onLogout = vi.fn()) {
  renderWithPrefs(<Shell username="jperez" identity={identity} accessToken={token} firebase={null} onLogout={onLogout} />);
  return onLogout;
}

describe('Shell', () => {
  beforeEach(() => {
    mockMatchMedia(false);
    mockGraphql((body) => {
      if (body.query.includes('myTelegramLink')) return { myTelegramLink: { state: 'LINKED' } };
      if (body.query.includes('institutionalUsers')) return { institutionalUsers: { edges: [] } };
      return {};
    });
  });

  it('renders the navigation for a super admin and the home page', async () => {
    mount(superAdmin);
    const nav = screen.getByRole('navigation', { name: 'Secciones' });
    expect(within(nav).getAllByRole('button').map((b) => b.textContent)).toEqual([
      'Inicio',
      'Usuarios',
      'Obras y finanzas',
      'Presupuesto',
      'Votaciones',
      'Noticias',
      'Incidentes y quejas',
      'Comunicación y participación',
    ]);
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('Inicio');
    expect(screen.getByText('Hola, jperez')).toBeInTheDocument();
    expect(within(nav).getByRole('button', { name: 'Inicio' })).toHaveAttribute('aria-current', 'page');
    await waitFor(() => expect(screen.getByText('Telegram conectado')).toBeInTheDocument());
  });

  it('shows only home and users for a user with identity.users.read', () => {
    mount({ ...superAdmin, roles: [], effectiveActions: ['identity.users.read'] });
    const nav = screen.getByRole('navigation', { name: 'Secciones' });
    expect(within(nav).getAllByRole('button').map((b) => b.textContent)).toEqual(['Inicio', 'Usuarios']);
  });

  it('shows works for the WORKS role', () => {
    mount({ ...superAdmin, roles: [{ role: 'WORKS_AND_FINANCE_ADMINISTRATOR', scope: 'GLOBAL' }], effectiveActions: [] });
    const nav = screen.getByRole('navigation', { name: 'Secciones' });
    expect(within(nav).getAllByRole('button').map((b) => b.textContent)).toEqual(['Inicio', 'Obras y finanzas', 'Presupuesto']);
  });

  it('switches to a placeholder section and back', async () => {
    const user = userEvent.setup();
    mount(superAdmin);
    await user.click(screen.getByRole('button', { name: 'Incidentes y quejas' }));
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('Incidentes y quejas');
    expect(screen.getByRole('status')).toHaveTextContent('Esta sección está en construcción.');
    expect(screen.queryByText('Hola, jperez')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Inicio' }));
    expect(screen.getByText('Hola, jperez')).toBeInTheDocument();
  });

  it('opens the users page and calls logout', async () => {
    const user = userEvent.setup();
    const onLogout = mount(superAdmin);
    await user.click(screen.getByRole('button', { name: 'Usuarios' }));
    expect(await screen.findByText('No hay usuarios con ese estado.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Cerrar sesión' }));
    expect(onLogout).toHaveBeenCalledTimes(1);
  });
});
