import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';
import { mockGraphql, mockMatchMedia } from '../../test/helpers';
import { renderWithPrefs } from '../../test/render';
import { BudgetPage } from './BudgetPage';

const budget = {
  budgetVersionRef: 'aaaaaaaa-1111',
  year: 2027,
  publicationVersion: 1,
  publishedAt: '2027-01-02T00:00:00Z',
  totalCodified: '100.00',
  totalCommitted: '50.00',
  totalAccrued: '40.00',
  lineCount: 7,
};

describe('BudgetPage', () => {
  beforeEach(() => {
    mockMatchMedia(false);
  });

  it('lists published budgets with their totals and count', async () => {
    mockGraphql(() => ({ publishedBudgets: { items: [budget] } }));
    renderWithPrefs(<BudgetPage accessToken="t" />);
    const table = await screen.findByRole('table');
    const row = within(table).getAllByRole('row')[1];
    expect(within(row).getByText('2027')).toBeInTheDocument();
    expect(within(row).getByText('100.00')).toBeInTheDocument();
    expect(within(row).getByText('7')).toBeInTheDocument();
    expect(screen.getByText('1 presupuestos publicados')).toBeInTheDocument();
  });

  it('shows the empty state', async () => {
    mockGraphql(() => ({ publishedBudgets: { items: [] } }));
    renderWithPrefs(<BudgetPage accessToken="t" />);
    expect(await screen.findByText('Aún no hay presupuestos publicados.')).toBeInTheDocument();
  });

  it('shows the error state when the request fails', async () => {
    mockGraphql(() => new Response('nope', { status: 500 }));
    renderWithPrefs(<BudgetPage accessToken="t" />);
    expect(await screen.findByText('No se pudo cargar los presupuestos publicados.')).toBeInTheDocument();
  });

  it('rejects a year outside 2000..2100 without calling the backend', async () => {
    const user = userEvent.setup();
    const fetchMock = mockGraphql(() => ({ publishedBudgets: { items: [] } }));
    renderWithPrefs(<BudgetPage accessToken="t" />);
    await screen.findByText('Aún no hay presupuestos publicados.');
    await user.type(screen.getByLabelText('Año fiscal'), '1999');
    await user.click(screen.getByRole('button', { name: 'Abrir año fiscal' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Ingrese un año entre 2000 y 2100.');
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('opens a fiscal year with a fresh command id and reloads the list', async () => {
    const user = userEvent.setup();
    const fetchMock = mockGraphql((body) =>
      body.query.includes('createFiscalYear')
        ? { createFiscalYear: { resourceRef: 'bbbbbbbb-2222', version: 1 } }
        : { publishedBudgets: { items: [] } },
    );
    renderWithPrefs(<BudgetPage accessToken="t" />);
    await screen.findByText('Aún no hay presupuestos publicados.');
    await user.type(screen.getByLabelText('Año fiscal'), '2027');
    await user.click(screen.getByRole('button', { name: 'Abrir año fiscal' }));
    expect(await screen.findByText('Año fiscal abierto en borrador.')).toBeInTheDocument();
    const mutation = fetchMock.mock.calls
      .map((call) => JSON.parse(String(call[1]!.body)))
      .find((body) => body.query.includes('createFiscalYear'));
    expect(mutation.variables.input.year).toBe(2027);
    expect(mutation.variables.input.commandId).toMatch(/^[0-9a-f-]{36}$/);
    expect(fetchMock.mock.calls.length).toBeGreaterThanOrEqual(3);
  });

  it('shows the error notice when the mutation fails', async () => {
    const user = userEvent.setup();
    mockGraphql((body) =>
      body.query.includes('createFiscalYear')
        ? new Response(JSON.stringify({ errors: [{ message: 'FORBIDDEN' }] }), { status: 200 })
        : { publishedBudgets: { items: [] } },
    );
    renderWithPrefs(<BudgetPage accessToken="t" />);
    await screen.findByText('Aún no hay presupuestos publicados.');
    await user.type(screen.getByLabelText('Año fiscal'), '2027');
    await user.click(screen.getByRole('button', { name: 'Abrir año fiscal' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('No se pudo abrir el año fiscal');
  });
});
