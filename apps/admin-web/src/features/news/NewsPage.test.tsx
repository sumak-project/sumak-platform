import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';
import { mockGraphql, mockMatchMedia } from '../../test/helpers';
import { renderWithPrefs } from '../../test/render';
import { NewsPage } from './NewsPage';

const text = (es: string, ki: string | null = null) => ({ es, ki });
const article = (id: string, status: string, title: string, rowVersion = 2) => ({
  newsId: id, status, publishedAt: status === 'PUBLISHED' ? '2027-01-02T10:00:00Z' : null, updatedAt: '2027-01-02T10:00:00Z', rowVersion,
  content: {
    tag: text('SALUD'), icon: 'pulse', title: text(title), excerpt: text('Resumen'), author: text('Comunicación'),
    blocks: [{ kind: 'PARAGRAPH', text: text('Cuerpo') }],
  },
});
const page = (items: unknown[]) => ({ items, nextPageToken: '' });
const bodies = (fetchMock: ReturnType<typeof mockGraphql>) => fetchMock.mock.calls.map(([, init]) => JSON.parse(String(init?.body)));

describe('NewsPage', () => {
  beforeEach(() => mockMatchMedia(false));

  it('lists the articles with their status and the actions that fit it', async () => {
    mockGraphql(() => ({ managedNews: page([article('a', 'DRAFT', 'Borrador uno'), article('b', 'PUBLISHED', 'Publicada dos')]) }));
    renderWithPrefs(<NewsPage accessToken="t" />);
    const rows = within(await screen.findByRole('table')).getAllByRole('row');
    expect(rows).toHaveLength(3);
    expect(within(rows[1]).getByText('Borrador')).toBeInTheDocument();
    expect(within(rows[1]).getByRole('button', { name: 'Publicar' })).toBeInTheDocument();
    expect(within(rows[2]).getByText('Publicada')).toBeInTheDocument();
    expect(within(rows[2]).queryByRole('button', { name: 'Publicar' })).toBeNull();
    expect(within(rows[2]).getByRole('button', { name: 'Archivar' })).toBeInTheDocument();
  });

  it('shows the empty and error states', async () => {
    mockGraphql(() => ({ managedNews: page([]) }));
    const { unmount } = renderWithPrefs(<NewsPage accessToken="t" />);
    expect(await screen.findByText(/Aún no hay noticias/)).toBeInTheDocument();
    unmount();
    mockGraphql(() => new Response('x', { status: 500 }));
    renderWithPrefs(<NewsPage accessToken="t" />);
    expect(await screen.findByText(/No se pudo cargar las noticias/)).toBeInTheDocument();
  });

  it('asks for confirmation before publishing and sends the version', async () => {
    const user = userEvent.setup();
    const fetchMock = mockGraphql((body) => {
      if (body.query.includes('publishNews')) return { publishNews: { newsId: 'a', status: 'PUBLISHED', rowVersion: 3 } };
      return { managedNews: page([article('a', 'DRAFT', 'Borrador uno')]) };
    });
    renderWithPrefs(<NewsPage accessToken="t" />);
    await user.click(await screen.findByRole('button', { name: 'Publicar' }));
    expect(bodies(fetchMock).some((b) => b.query.includes('publishNews'))).toBe(false);
    await user.click(screen.getByRole('button', { name: 'Sí, publicar' }));
    const call = bodies(fetchMock).find((b) => b.query.includes('publishNews'));
    expect(call.variables.input).toMatchObject({ newsId: 'a', expectedVersion: 2 });
  });

  it('filters by status', async () => {
    const user = userEvent.setup();
    const fetchMock = mockGraphql(() => ({ managedNews: page([]) }));
    renderWithPrefs(<NewsPage accessToken="t" />);
    await user.click(await screen.findByLabelText('Archivadas'));
    await screen.findByText(/Aún no hay noticias/);
    expect(bodies(fetchMock).some((b) => b.variables?.status === 'ARCHIVED')).toBe(true);
  });

  it('blocks an incomplete new article and lists what to fix', async () => {
    const user = userEvent.setup();
    const fetchMock = mockGraphql(() => ({ managedNews: page([]) }));
    renderWithPrefs(<NewsPage accessToken="t" />);
    await user.click(await screen.findByRole('button', { name: 'Nueva noticia' }));
    await user.type(screen.getByLabelText(/^Autor \(Español\)/), 'Comunicación');
    await user.click(screen.getByRole('button', { name: 'Guardar borrador' }));
    expect((await screen.findAllByText('Escriba la categoría en español.')).length).toBeGreaterThan(0);
    expect(bodies(fetchMock).some((b) => b.query.includes('createNews'))).toBe(false);
  });

  it('creates a draft with ordered blocks and previews it', async () => {
    const user = userEvent.setup();
    const fetchMock = mockGraphql((body) => {
      if (body.query.includes('createNews')) return { createNews: { newsId: 'z', status: 'DRAFT', rowVersion: 1 } };
      if (body.query.includes('managedNewsArticle')) return { managedNewsArticle: article('z', 'DRAFT', 'Agua potable') };
      return { managedNews: page([]) };
    });
    renderWithPrefs(<NewsPage accessToken="t" />);
    await user.click(await screen.findByRole('button', { name: 'Nueva noticia' }));
    await user.type(screen.getByLabelText(/^Categoría \(Español\)/), 'OBRAS');
    await user.type(screen.getByLabelText(/^Título \(Español\)/), 'Agua potable');
    await user.type(screen.getByLabelText(/^Resumen \(Español\)/), 'Nueva red');
    await user.type(screen.getByLabelText(/^Autor \(Español\)/), 'Comunicación');
    await user.click(screen.getByRole('button', { name: 'Agregar bloque' }));
    await user.type(screen.getByLabelText(/^Texto del bloque \(Español\)/), 'Primer párrafo');
    expect(within(screen.getByRole('region', { name: 'Vista previa en la aplicación' })).getByText('Agua potable')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Guardar borrador' }));
    await screen.findByText('Todos los cambios están guardados');
    const call = bodies(fetchMock).find((b) => b.query.includes('createNews'));
    expect(call.variables.input.content.title).toEqual({ es: 'Agua potable', ki: null });
    expect(call.variables.input.content.blocks).toEqual([{ kind: 'PARAGRAPH', text: { es: 'Primer párrafo', ki: null } }]);
  });

  it('detects a version conflict and offers to load the latest version', async () => {
    const user = userEvent.setup();
    let reads = 0;
    mockGraphql((body) => {
      if (body.query.includes('updateNews')) return new Response('x', { status: 500 });
      if (body.query.includes('managedNewsArticle')) return { managedNewsArticle: article('a', 'DRAFT', 'Editado por otra persona', reads++ === 0 ? 2 : 5) };
      return { managedNews: page([article('a', 'DRAFT', 'Borrador uno')]) };
    });
    renderWithPrefs(<NewsPage accessToken="t" />);
    await user.click(await screen.findByRole('button', { name: 'Editar' }));
    await user.type(await screen.findByLabelText(/^Autor \(Kichwa\)/), 'x');
    await user.click(screen.getByRole('button', { name: 'Guardar borrador' }));
    expect((await screen.findAllByText(/Otra persona modificó esta noticia/)).length).toBeGreaterThan(0);
    await user.click(screen.getByRole('button', { name: 'Cargar la versión más reciente' }));
    expect(await screen.findByDisplayValue('Editado por otra persona')).toBeInTheDocument();
  });
});
