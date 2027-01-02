import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';
import { mockGraphql, mockMatchMedia } from '../../test/helpers';
import { renderWithPrefs } from '../../test/render';
import { VotingPage } from './VotingPage';

const summary = (id: string, status: string, title: string) => ({
  processId: id, title, opensAt: '2027-01-01T00:00:00Z', closesAt: '2027-01-10T23:59:59Z', status, rowVersion: 2,
});

describe('VotingPage', () => {
  beforeEach(() => mockMatchMedia(false));

  it('lists drafts together with open and closed processes', async () => {
    mockGraphql((body) =>
      ({ votingProcesses: body.variables?.status === 'DRAFT' ? [summary('d', 'DRAFT', 'Borrador 2028')] : [summary('o', 'OPEN', 'Presupuesto 2027')] }));
    renderWithPrefs(<VotingPage accessToken="t" />);
    const table = await screen.findByRole('table');
    const rows = within(table).getAllByRole('row');
    expect(rows).toHaveLength(3);
    expect(within(rows[1]).getByText('Borrador 2028')).toBeInTheDocument();
    expect(within(rows[1]).getByText('Borrador')).toBeInTheDocument();
    expect(within(rows[2]).getByText('Abierta')).toBeInTheDocument();
    expect(within(rows[2]).getByRole('button', { name: 'Cerrar votación' })).toBeInTheDocument();
  });

  it('shows the empty and error states', async () => {
    mockGraphql(() => ({ votingProcesses: [] }));
    const { unmount } = renderWithPrefs(<VotingPage accessToken="t" />);
    expect(await screen.findByText(/Aún no hay votaciones/)).toBeInTheDocument();
    unmount();
    mockGraphql(() => new Response('x', { status: 500 }));
    renderWithPrefs(<VotingPage accessToken="t" />);
    expect(await screen.findByText(/No se pudo cargar las votaciones/)).toBeInTheDocument();
  });

  it('asks for confirmation before closing and sends the version', async () => {
    const user = userEvent.setup();
    const fetchMock = mockGraphql((body) => {
      if (body.query.includes('closeVotingProcess')) return { closeVotingProcess: { processId: 'o', status: 'CLOSED', rowVersion: 3 } };
      return { votingProcesses: body.variables?.status === 'DRAFT' ? [] : [summary('o', 'OPEN', 'Presupuesto 2027')] };
    });
    renderWithPrefs(<VotingPage accessToken="t" />);
    await user.click(await screen.findByRole('button', { name: 'Cerrar votación' }));
    expect(fetchMock.mock.calls.some(([, init]) => String(init?.body).includes('closeVotingProcess'))).toBe(false);
    await user.click(screen.getByRole('button', { name: 'Sí, cerrar votación' }));
    const call = fetchMock.mock.calls.map(([, init]) => JSON.parse(String(init?.body))).find((b) => b.query.includes('closeVotingProcess'));
    expect(call.variables.input).toMatchObject({ processId: 'o', expectedVersion: 2 });
  });

  it('blocks an incomplete new process and lists what to fix', async () => {
    const user = userEvent.setup();
    const fetchMock = mockGraphql(() => ({ votingProcesses: [] }));
    renderWithPrefs(<VotingPage accessToken="t" />);
    await user.click(await screen.findByRole('button', { name: 'Nueva votación' }));
    expect(screen.getByRole('button', { name: 'Guardar borrador' })).toBeDisabled();
    await user.type(screen.getByLabelText(/^Descripción \(Español\)/), 'x');
    await user.click(screen.getByRole('button', { name: 'Guardar borrador' }));
    expect((await screen.findAllByText('Escriba el título de la votación en español.')).length).toBeGreaterThan(0);
    expect(fetchMock.mock.calls.some(([, init]) => String(init?.body).includes('createVotingProcess'))).toBe(false);
  });
});
