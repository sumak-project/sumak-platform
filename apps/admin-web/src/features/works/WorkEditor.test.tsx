import { fireEvent, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';
import { mockGraphql, mockMatchMedia } from '../../test/helpers';
import { renderWithPrefs } from '../../test/render';
import { ProgressEditor } from './ProgressEditor';
import { WorkEditor } from './WorkEditor';
import type { WorkCard } from './worksApi';

const UUID = 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa';
const work: WorkCard = {
  workId: UUID, title: 'Puente', titleKi: null, description: 'Puente vehicular', descriptionKi: null, parishRef: UUID, programRef: UUID,
  budgetLineRef: UUID, publicationVersion: 1, publishedAt: '2027-01-01T00:00:00Z', incidentRef: null, version: 4, status: 'IN_PROGRESS',
  cup: '123', sectorName: 'Tabacundo', sectorNameKi: null, categoryName: 'Vialidad', categoryNameKi: null, workType: 'Puente',
  fiscalYear: 2027, plannedStart: '2027-01-10', plannedEnd: '2027-06-10', termMonths: 5, plannedAmount: '22000.00', remainingAmount: '8800.00',
  physicalProgress: 45, financialProgress: 60, supervisorName: 'Ing. Ana', phase: 1, carryover: false,
};

const calls = (fetchMock: ReturnType<typeof mockGraphql>, name: string) =>
  fetchMock.mock.calls.map((call) => JSON.parse(String(call[1]!.body))).filter((body) => body.query.includes(name));

const conflict = () => new Response(JSON.stringify({ errors: [{ message: 'x', extensions: { code: 'CONFLICT' } }] }), { status: 200 });

describe('WorkEditor', () => {
  beforeEach(() => {
    mockMatchMedia(false);
  });

  it('updates a published work with the loaded version and a command id', async () => {
    const user = userEvent.setup();
    const fetchMock = mockGraphql(() => ({ updateWork: { workId: UUID, version: 5 } }));
    renderWithPrefs(<WorkEditor accessToken="t" work={work} onPublished={() => undefined} />);
    fireEvent.change(screen.getByLabelText(/^Título \(Español\)/), { target: { value: 'Puente nuevo' } });
    await user.click(screen.getByRole('button', { name: 'Guardar cambios' }));
    expect(await screen.findByText('Cambios guardados.')).toBeInTheDocument();
    const [call] = calls(fetchMock, 'updateWork');
    expect(call.variables.input).toMatchObject({ workId: UUID, expectedVersion: 4, work: { title: 'Puente nuevo', titleKi: null, plannedAmount: '22000.00' } });
    expect(call.variables.input.commandId).toMatch(/^[0-9a-f-]{36}$/);
  });

  it('tells the user when someone else changed the work', async () => {
    const user = userEvent.setup();
    mockGraphql(() => conflict());
    renderWithPrefs(<WorkEditor accessToken="t" work={work} onPublished={() => undefined} />);
    fireEvent.change(screen.getByLabelText(/^Título \(Español\)/), { target: { value: 'Otro' } });
    await user.click(screen.getByRole('button', { name: 'Guardar cambios' }));
    expect(await screen.findByText(/Otra persona modificó esta obra/)).toBeInTheDocument();
  });

  it('shows inline errors and does not call the backend for an invalid new work', async () => {
    const user = userEvent.setup();
    const fetchMock = mockGraphql(() => ({}));
    renderWithPrefs(<WorkEditor accessToken="t" work={null} onPublished={() => undefined} />);
    fireEvent.change(screen.getByLabelText(/^Código CUP/), { target: { value: '9' } });
    await user.click(screen.getByRole('button', { name: 'Guardar borrador' }));
    expect(await screen.findByText('Corrija 12 campo(s) antes de guardar')).toBeInTheDocument();
    expect(calls(fetchMock, 'createWork')).toHaveLength(0);
  });

  it('creates a draft, then publishes it only after confirmation', async () => {
    const user = userEvent.setup();
    const fetchMock = mockGraphql((body) =>
      body.query.includes('createWork') ? { createWork: { workId: UUID, version: 1 } } : { publishWork: { workId: UUID, version: 2 } });
    let published = 0;
    renderWithPrefs(<WorkEditor accessToken="t" work={null} onPublished={() => (published += 1)} />);
    const fill = (label: RegExp, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } });
    fill(/^Título \(Español\)/, 'Puente');
    fill(/^Descripción general \(Español\)/, 'Puente vehicular');
    fill(/^Categoría \(Español\)/, 'Vialidad');
    fill(/^Sector \(Español\)/, 'Tabacundo');
    fill(/^Tipo de obra/, 'Puente');
    fill(/^Fiscalizador/, 'Ing. Ana');
    fill(/^Código CUP/, '123');
    fill(/^Monto asignado/, '22000.00');
    fill(/^Inicio/, '2027-01-10');
    fill(/^Fin estimado/, '2027-06-10');
    fill(/^Parroquia/, UUID);
    fill(/^Programa/, UUID);
    fill(/^Línea presupuestaria/, UUID);
    await user.click(screen.getByRole('button', { name: 'Guardar borrador' }));
    expect(await screen.findByText(/Borrador guardado/)).toBeInTheDocument();
    expect(calls(fetchMock, 'createWork')[0].variables.input.work).toMatchObject({ title: 'Puente', sectorRef: null, phase: 0, carryover: false });
    await user.click(screen.getByRole('button', { name: 'Publicar' }));
    expect(calls(fetchMock, 'publishWork')).toHaveLength(0);
    await user.click(screen.getByRole('button', { name: 'Sí, publicar' }));
    expect(await screen.findByText(/Obra publicada/)).toBeInTheDocument();
    expect(calls(fetchMock, 'publishWork')[0].variables.input).toMatchObject({ workId: UUID, expectedVersion: 1 });
    expect(published).toBe(1);
  });
});

describe('ProgressEditor', () => {
  beforeEach(() => {
    mockMatchMedia(false);
  });

  it('sends the progress with the loaded version', async () => {
    const user = userEvent.setup();
    const fetchMock = mockGraphql(() => ({ updateWorkProgress: { workId: UUID, version: 5 } }));
    renderWithPrefs(<ProgressEditor accessToken="t" work={work} onSaved={() => undefined} />);
    fireEvent.change(screen.getByLabelText(/^Avance físico/), { target: { value: '70' } });
    await user.click(screen.getByRole('button', { name: 'Guardar avance' }));
    expect(await screen.findByText('Avance guardado.')).toBeInTheDocument();
    const [call] = calls(fetchMock, 'updateWorkProgress');
    expect(call.variables.input).toMatchObject({ workId: UUID, expectedVersion: 4, physicalProgress: 70, financialProgress: 60, phase: 1 });
  });

  it('rejects values outside 0..100 without calling the backend', async () => {
    const user = userEvent.setup();
    const fetchMock = mockGraphql(() => ({}));
    renderWithPrefs(<ProgressEditor accessToken="t" work={work} onSaved={() => undefined} />);
    fireEvent.change(screen.getByLabelText(/^Avance financiero/), { target: { value: '120' } });
    await user.click(screen.getByRole('button', { name: 'Guardar avance' }));
    expect(await screen.findByText('Ingrese un valor entre 0 y 100.')).toBeInTheDocument();
    expect(calls(fetchMock, 'updateWorkProgress')).toHaveLength(0);
  });

  it('reports a version conflict', async () => {
    const user = userEvent.setup();
    mockGraphql(() => conflict());
    renderWithPrefs(<ProgressEditor accessToken="t" work={work} onSaved={() => undefined} />);
    await user.click(screen.getByRole('button', { name: 'Guardar avance' }));
    expect(await screen.findByText(/Otra persona modificó esta obra/)).toBeInTheDocument();
  });
});
