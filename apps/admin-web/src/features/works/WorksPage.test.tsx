import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';
import { mockGraphql, mockMatchMedia } from '../../test/helpers';
import { renderWithPrefs } from '../../test/render';
import { WorksPage } from './WorksPage';

const UUID = 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa';
const work = {
  workId: UUID,
  title: 'Puente sintético',
  parishRef: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
  publicationVersion: 2,
  publishedAt: '2027-01-02T00:00:00Z',
  incidentRef: null,
  version: 3,
  status: 'IN_PROGRESS',
  physicalProgress: 45,
  financialProgress: 60,
  phase: 1,
};

async function fillVoucher(user: ReturnType<typeof userEvent.setup>, amount: string) {
  await user.type(screen.getByLabelText('Certificado'), UUID);
  await user.type(screen.getByLabelText('Obra'), UUID);
  await user.type(screen.getByLabelText('Línea presupuestaria'), UUID);
  await user.type(screen.getByLabelText('Monto (USD)'), amount);
  await user.click(screen.getByRole('button', { name: 'Registrar comprobante' }));
}

const voucherCalls = (fetchMock: ReturnType<typeof mockGraphql>) =>
  fetchMock.mock.calls
    .map((call) => JSON.parse(String(call[1]!.body)))
    .filter((body) => body.query.includes('registerPaymentVoucher'));

describe('WorksPage', () => {
  beforeEach(() => {
    mockMatchMedia(false);
  });

  it('lists published works with their count', async () => {
    mockGraphql(() => ({ works: { items: [work] } }));
    renderWithPrefs(<WorksPage accessToken="t" />);
    const table = await screen.findByRole('table');
    const row = within(table).getAllByRole('row')[1];
    expect(within(row).getByText('Puente sintético')).toBeInTheDocument();
    expect(within(row).getByText('2')).toBeInTheDocument();
    expect(screen.getByText('1 obras publicadas')).toBeInTheDocument();
  });

  it('shows the empty state', async () => {
    mockGraphql(() => ({ works: { items: [] } }));
    renderWithPrefs(<WorksPage accessToken="t" />);
    expect(await screen.findByText('Aún no hay obras publicadas.')).toBeInTheDocument();
  });

  it('shows the error state when the request fails', async () => {
    mockGraphql(() => new Response('nope', { status: 500 }));
    renderWithPrefs(<WorksPage accessToken="t" />);
    expect(await screen.findByText('No se pudo cargar las obras publicadas.')).toBeInTheDocument();
  });

  it('rejects malformed references and amounts without calling the backend', async () => {
    const user = userEvent.setup();
    const fetchMock = mockGraphql(() => ({ works: { items: [] } }));
    renderWithPrefs(<WorksPage accessToken="t" />);
    await screen.findByText('Aún no hay obras publicadas.');
    await user.type(screen.getByLabelText('Certificado'), 'nope');
    await user.click(screen.getByRole('button', { name: 'Registrar comprobante' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Revise los identificadores y un monto con hasta dos decimales.');
    await fillVoucher(user, '10.999');
    expect(voucherCalls(fetchMock)).toHaveLength(0);
  });

  it('registers a voucher with the exact amount and a fresh request reference', async () => {
    const user = userEvent.setup();
    const fetchMock = mockGraphql((body) =>
      body.query.includes('registerPaymentVoucher')
        ? { registerPaymentVoucher: { state: 'PENDING_FUNDS', version: 1 } }
        : { works: { items: [] } },
    );
    renderWithPrefs(<WorksPage accessToken="t" />);
    await screen.findByText('Aún no hay obras publicadas.');
    await fillVoucher(user, '125.50');
    expect(await screen.findByText('Comprobante registrado; fondos pendientes de reserva.')).toBeInTheDocument();
    const [call] = voucherCalls(fetchMock);
    expect(call.variables.input).toMatchObject({ certificateRef: UUID, workId: UUID, lineRef: UUID, claimedAmount: '125.50' });
    expect(call.variables.input.requestRef).toMatch(/^[0-9a-f-]{36}$/);
  });

  it('reuses the request reference when the same claim is retried after a failure', async () => {
    const user = userEvent.setup();
    let fail = true;
    const fetchMock = mockGraphql((body) => {
      if (!body.query.includes('registerPaymentVoucher')) return { works: { items: [] } };
      if (fail) {
        fail = false;
        return new Response(JSON.stringify({ errors: [{ message: 'UNAVAILABLE' }] }), { status: 200 });
      }
      return { registerPaymentVoucher: { state: 'PENDING_FUNDS', version: 1 } };
    });
    renderWithPrefs(<WorksPage accessToken="t" />);
    await screen.findByText('Aún no hay obras publicadas.');
    await fillVoucher(user, '10.00');
    expect(await screen.findByRole('alert')).toHaveTextContent('No se pudo registrar el comprobante');
    await user.click(screen.getByRole('button', { name: 'Registrar comprobante' }));
    await screen.findByText('Comprobante registrado; fondos pendientes de reserva.');
    const [first, second] = voucherCalls(fetchMock);
    expect(second.variables.input.requestRef).toBe(first.variables.input.requestRef);
  });
});
