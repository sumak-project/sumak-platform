import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';
import { mockGraphql, mockMatchMedia } from '../../test/helpers';
import { renderWithPrefs } from '../../test/render';
import { UsersPage } from './UsersPage';

const node = (accountRef: string, status: string, roles: string[]) => ({
  node: { accountRef, status, roles: roles.map((role) => ({ role, scope: 'GLOBAL' })), version: 1 },
});

describe('UsersPage', () => {
  beforeEach(() => {
    mockMatchMedia(false);
  });

  it('renders translated statuses and roles, truncated account ids and count', async () => {
    mockGraphql(() => ({
      institutionalUsers: {
        edges: [
          node('aaaaaaaa-1111', 'ACTIVE', ['SUPER_ADMINISTRATOR']),
          node('bbbbbbbb-2222', 'PRE_REGISTERED', []),
          node('cccccccc-3333', 'SUSPENDED', ['UNKNOWN_ROLE']),
        ],
      },
    }));
    renderWithPrefs(<UsersPage accessToken="t" />);
    const table = await screen.findByRole('table');
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows).toHaveLength(3);
    expect(within(rows[0]).getByText('aaaaaaaa')).toBeInTheDocument();
    expect(within(rows[0]).getByText('Activo')).toBeInTheDocument();
    expect(within(rows[0]).getByText('Superadministrador')).toBeInTheDocument();
    expect(within(rows[1]).getByText('Preinscrito')).toBeInTheDocument();
    expect(within(rows[1]).getByText('Ninguno')).toBeInTheDocument();
    expect(within(rows[2]).getByText('Suspendido')).toBeInTheDocument();
    // unknown server codes fall back to the raw value
    expect(within(rows[2]).getByText('UNKNOWN_ROLE')).toBeInTheDocument();
    expect(screen.getByText('3 usuarios')).toBeInTheDocument();
  });

  it('shows the empty state', async () => {
    mockGraphql(() => ({ institutionalUsers: { edges: [] } }));
    renderWithPrefs(<UsersPage accessToken="t" />);
    expect(await screen.findByText('No hay usuarios con ese estado.')).toBeInTheDocument();
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
  });

  it('shows the error state when the request fails', async () => {
    mockGraphql(() => new Response('nope', { status: 500 }));
    renderWithPrefs(<UsersPage accessToken="t" />);
    expect(await screen.findByRole('alert')).toHaveTextContent('No se pudo cargar la lista de usuarios.');
  });

  it('shows the error state on GraphQL errors', async () => {
    mockGraphql(() => new Response(JSON.stringify({ errors: [{ message: 'x' }] }), { status: 200 }));
    renderWithPrefs(<UsersPage accessToken="t" />);
    expect(await screen.findByRole('alert')).toBeInTheDocument();
  });

  it('filters by status through the query variable and offers translated options', async () => {
    const user = userEvent.setup();
    const fetchMock = mockGraphql(() => ({ institutionalUsers: { edges: [] } }));
    renderWithPrefs(<UsersPage accessToken="t" />);
    await screen.findByText('No hay usuarios con ese estado.');
    const select = screen.getByLabelText('Estado');
    expect(within(select).getAllByRole('option').map((o) => o.textContent)).toEqual(['Todos', 'Preinscrito', 'Activo', 'Suspendido']);
    await user.selectOptions(select, 'SUSPENDED');
    await screen.findByText('No hay usuarios con ese estado.');
    const last = JSON.parse(String(fetchMock.mock.calls.at(-1)![1]!.body));
    expect(last.variables).toEqual({ status: 'SUSPENDED' });
  });

  it('translates statuses to Kichwa', async () => {
    localStorage.setItem('sumak.preferences', JSON.stringify({ language: 'ki' }));
    mockGraphql(() => ({ institutionalUsers: { edges: [node('aaaaaaaa-1', 'ACTIVE', [])] } }));
    renderWithPrefs(<UsersPage accessToken="t" />);
    expect(await screen.findByText('Kawsakun')).toBeInTheDocument();
  });
});
